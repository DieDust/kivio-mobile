#include "llama.h"
#include "planning.h"
#include <jni.h>
#include <atomic>
#include <cmath>
#include <algorithm>
#include <memory>
#include <mutex>
#include <sched.h>
#include <string>
#include <thread>
#include <vector>

namespace {
std::once_flag init;
std::atomic<bool> cancelled{false};
std::mutex output_lock;
std::string output;

jbyteArray bytes(JNIEnv* env, const std::string& s) {
    auto a = env->NewByteArray(static_cast<jsize>(s.size()));
    if (a) env->SetByteArrayRegion(a, 0, s.size(), reinterpret_cast<const jbyte*>(s.data()));
    return a;
}
std::string str(JNIEnv* env, jbyteArray a) {
    std::string s(env->GetArrayLength(a), '\0');
    env->GetByteArrayRegion(a, 0, s.size(), reinterpret_cast<jbyte*>(s.data()));
    return s;
}
// Try the highest-logit candidates first. Restricting the grammar to the most
// likely tokens is an optimization only: if they all fail, retry the full vocabulary.
static llama_token constrained(llama_context *ctx,const llama_vocab *vocab,llama_sampler *grammar,
                               std::vector<llama_token_data>& candidates) {
    const int count=llama_vocab_n_tokens(vocab);
    const float *logits=llama_get_logits_ith(ctx,-1);
    if(!logits || count==0)throw 1;
    candidates.resize(count);
    for(int i=0;i<count;++i)candidates[i]={i,logits[i],0.0f};
    auto higher=[](const auto& a,const auto& b){
        return a.logit>b.logit || (a.logit==b.logit && a.id<b.id);
    };
    const int k=std::min(count,64);
    if(k<count)std::partial_sort(candidates.begin(),candidates.begin()+k,candidates.end(),higher);
    for(int begin=0;begin<count;begin+=k){
        const int size=begin?count-begin:k;
        llama_token_data_array trial{candidates.data()+begin,static_cast<size_t>(size),-1,false};
        llama_sampler_apply(grammar,&trial);
        auto best=std::min_element(trial.data,trial.data+trial.size,higher);
        if(best!=trial.data+trial.size && std::isfinite(best->logit)){
            llama_sampler_accept(grammar,best->id);
            return best->id;
        }
        if(begin) break;
    }
    throw 1;
}

// A llama.cpp worker waits at each graph barrier. More workers than cores
// available to this thread can starve both decoding and Android's UI.
static int worker_count() {
    cpu_set_t allowed;
    if (sched_getaffinity(0, sizeof(allowed), &allowed) == 0)
        return std::clamp(static_cast<int>(CPU_COUNT(&allowed)), 1, 3);
    return static_cast<int>(std::clamp(std::thread::hardware_concurrency(), 1u, 3u));
}

// Synchronous callbacks on the inference thread, only for planGoal's public
// examples. A missing cache, full disk or JVM allocation failure is a miss.
class PlanFile final : public PrefixStore {
    JNIEnv* env;
    jobject file;
    bool failed() {
        if (!env->ExceptionCheck()) return false;
        env->ExceptionClear();
        return true;
    }
    jmethodID method(const char* name, const char* signature) {
        jclass cls=env->GetObjectClass(file);
        if (failed() || !cls) return nullptr;
        auto id=env->GetMethodID(cls,name,signature);
        env->DeleteLocalRef(cls);
        return failed() ? nullptr : id;
    }
public:
    PlanFile(JNIEnv* e,jobject obj):env(e),file(obj){}
    std::vector<uint8_t> restore(int count, size_t limit) override {
        auto load=method("load","(I)[B");
        if (!load) return {};
        auto bytes=static_cast<jbyteArray>(env->CallObjectMethod(file,load,count));
        if (failed() || !bytes) return {};
        const jsize n=env->GetArrayLength(bytes);
        if (n<1 || static_cast<size_t>(n)>limit) {
            env->DeleteLocalRef(bytes);
            return {};
        }
        std::vector<uint8_t> data(n);
        env->GetByteArrayRegion(bytes,0,n,reinterpret_cast<jbyte*>(data.data()));
        env->DeleteLocalRef(bytes);
        if (failed()) return {};
        return data;
    }
    void persist(int count, const std::vector<uint8_t>& data) override {
        if (cancelled.load())return;
        auto write=method("save","(I[B)V");
        if (!write) return;
        auto out=env->NewByteArray(static_cast<jsize>(data.size()));
        if (failed() || !out) return;
        env->SetByteArrayRegion(out,0,static_cast<jsize>(data.size()),
                                reinterpret_cast<const jbyte*>(data.data()));
        if (!failed()) {
            env->CallVoidMethod(file,write,count,out);
            failed();
        }
        env->DeleteLocalRef(out);
    }
};

void infer(const std::string& path, const std::string& prompt, const std::string& grammar = {},
           std::string* plan=nullptr, size_t common=0, PrefixStore* store=nullptr) {
    std::call_once(init, []{
        llama_log_set([](enum ggml_log_level, const char*, void*) {}, nullptr);
        llama_backend_init();
    });
    auto mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.progress_callback = [](float, void*) { return !cancelled.load(); };
    using Model = std::unique_ptr<llama_model, decltype(&llama_model_free)>;
    Model model(llama_model_load_from_file(path.c_str(), mp), llama_model_free);
    if (!model) throw 1;
    const auto* vocab = llama_model_get_vocab(model.get());
    const int count = -llama_tokenize(vocab, prompt.data(), prompt.size(), nullptr, 0, false, true);
    if (count <= 0 || count > 3456) throw 2;
    std::vector<llama_token> tokens(count);
    if (llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), count, false, true) != count) throw 1;
    auto cp = llama_context_default_params();
    // Plans have a strict token budget. Avoid reserving the full chat KV cache
    // for a short classification or an argument check on every turn.
    constexpr int plan_tokens = 128;
    cp.n_ctx = plan ? ((count + plan_tokens + 255) / 256) * 256 : 4096;
    cp.n_batch = 256;
    cp.n_ubatch = 256;
    cp.n_threads = worker_count();
    cp.n_threads_batch = cp.n_threads;
    cp.no_perf = true;
    using Context = std::unique_ptr<llama_context, decltype(&llama_free)>;
    Context ctx(llama_init_from_model(model.get(), cp), llama_free);
    if (!ctx) throw 1;
    llama_set_abort_callback(ctx.get(), [](void*) {return cancelled.load();}, nullptr);
    static PlanningPrefix prefixes;
    const int cached=common ? prefixes.prefill(ctx.get(),vocab,prompt,tokens,common,store) : 0;
    for (int i = cached; i < count; i += 256) {
        if (cancelled.load()) return;
        if (llama_decode(ctx.get(), llama_batch_get_one(tokens.data()+i, std::min(256, count-i)))) throw 1;
    }
    using Sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
    if (plan && !grammar.empty()) {
        Sampler rule(llama_sampler_init_grammar(vocab,grammar.c_str(),"root"),llama_sampler_free);
        if (!rule) throw 1;
        std::vector<llama_token_data> candidates;
        for(int i=0;i<plan_tokens && !cancelled.load();++i) {
            auto token=constrained(ctx.get(),vocab,rule.get(),candidates);
            if(llama_vocab_is_eog(vocab,token))return;
            char piece[1024];
            const int n=llama_token_to_piece(vocab,token,piece,sizeof(piece),0,false);
            if(n<0)throw 1;
            plan->append(piece,n);
            if(llama_decode(ctx.get(),llama_batch_get_one(&token,1)))throw 1;
        }
        // Never interpret a truncated structure as a complete tool request.
        if(!cancelled.load())throw 2;
        return;
    }
    Sampler sampler(llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(96, 1.10f, 0, 0));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(32));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(0.85, 1));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(0.45));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(42));
    for (int i = 0; i < 600 && !cancelled.load(); ++i) {
        auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[512];
        int n = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (n < 0) throw 1;
        {
            std::lock_guard<std::mutex> lock(output_lock);
            output.append(piece, n);
        }
        if (llama_decode(ctx.get(), llama_batch_get_one(&token, 1))) throw 1;
        if (i == 599) {
            std::lock_guard<std::mutex> lock(output_lock);
            output += "\n\n（本轮已到输出上限，可发送“继续”。）";
        }
    }
}
}
extern "C" JNIEXPORT void JNICALL Java_app_kivio_agent_LocalModel_reset(JNIEnv*, jobject) {
    cancelled.store(false);
    std::lock_guard<std::mutex> lock(output_lock);
    output.clear();
}
extern "C" JNIEXPORT void JNICALL Java_app_kivio_agent_LocalModel_cancel(JNIEnv*, jobject) {
    cancelled.store(true);
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_app_kivio_agent_LocalModel_stream(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(output_lock);
    return bytes(env, output);
}
// Planning must never append protocol tokens to the user's streamed answer.
extern "C" JNIEXPORT jbyteArray JNICALL Java_app_kivio_agent_LocalModel_plan(JNIEnv* env, jobject, jbyteArray path, jbyteArray prompt, jbyteArray grammar, jint common, jobject file) {
    try {
        if (!grammar || env->GetArrayLength(grammar) == 0 || env->GetArrayLength(grammar) > 32768) return nullptr;
        std::string result;
        PlanFile cache(env,file);
        infer(str(env,path), str(env,prompt), str(env,grammar),&result,common>0?common:0,
              file && common>0 ? &cache : nullptr);
        return cancelled.load() || result.empty() ? nullptr : bytes(env,result);
    } catch (...) { return nullptr; }
}
extern "C" JNIEXPORT jint JNICALL Java_app_kivio_agent_LocalModel_generate(JNIEnv* env, jobject, jbyteArray path, jbyteArray prompt) {
    try {
        infer(str(env,path), str(env,prompt));
        return cancelled.load() ? 3 : 0;
    } catch (int code) { return code; }
      catch (...) { return 1; }
}
