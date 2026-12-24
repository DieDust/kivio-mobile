#pragma once
#include "llama.h"
#include <algorithm>
#include <mutex>
#include <string>
#include <new>
#include <utility>
#include <vector>

struct PrefixStore {
    virtual ~PrefixStore() = default;
    virtual std::vector<uint8_t> restore(int count, size_t limit) = 0;
    virtual void persist(int count, const std::vector<uint8_t>& snapshot) = 0;
};

// Static examples for tool choice, foreground confirmation and clock arguments.
// Never serialize arbitrary chat tokens: the saved sequence is from a fresh
// context, before the first token of the current user's message is decoded.
// Only authenticated entries for this build, model and exact prefix may be restored.
class PlanningPrefix {
    std::mutex lock;
    struct Slot {
        std::vector<llama_token> key;
        std::vector<uint8_t> state;
    };
    static constexpr size_t count = 3;
    Slot slots[count];
    static constexpr size_t limit=11*1024*1024;
    // Longer bilingual policies can occupy more than 8 MiB. Bound the
    // combined footprint and keep the common first decision hot.
    void remember(Slot entry) {
        size_t room=24*1024*1024;
        for (auto &slot:slots) {
            std::swap(slot,entry);
            if (slot.state.size()<=room) room-=slot.state.size();
            else slot=Slot{};
        }
    }
public:
    int prefill(llama_context *ctx, const llama_vocab *vocab, const std::string& prompt,
                const std::vector<llama_token>& tokens, size_t bytes, PrefixStore* store=nullptr) {
        if (!bytes || bytes>=prompt.size())return 0;
        const int all=-llama_tokenize(vocab,prompt.data(),bytes,nullptr,0,false,true);
        if(all<=0 || static_cast<size_t>(all)>=tokens.size())return 0;
        // Extra context guidance can take the static examples over the cache
        // budget. Reuse the bounded leading part and evaluate the tail normally.
        const int n=std::min(all,896);
        std::vector<llama_token> key(all);
        if(llama_tokenize(vocab,prompt.data(),bytes,key.data(),all,false,true)!=all)return 0;
        key.resize(n);
        if(!std::equal(key.begin(),key.end(),tokens.begin()))return 0;
        {
            std::lock_guard<std::mutex> guard(lock);
            for(auto &slot:slots)if(slot.key==key && !slot.state.empty()){
                if(llama_state_seq_set_data(ctx,slot.state.data(),slot.state.size(),0)==slot.state.size()){
                    for(auto p=&slot;p!=slots;--p) std::swap(*p,*(p-1));
                    return n;
                }
                slot=Slot{};
                llama_memory_clear(llama_get_memory(ctx),true);
                break;
            }
        }
        if (store) {
            try {
                auto cache=store->restore(n,limit);
                if (!cache.empty() && cache.size()<=limit) {
                    if (llama_state_seq_set_data(ctx,cache.data(),cache.size(),0)==cache.size()) {
                        std::lock_guard<std::mutex> guard(lock);
                        remember({std::move(key),std::move(cache)});
                        return n;
                    }
                    llama_memory_clear(llama_get_memory(ctx),true);
                }
            } catch (const std::bad_alloc&) { /* No disk cache needed. */ }
        }
        for(int i=0;i<n;i+=256)
            if(llama_decode(ctx,llama_batch_get_one(key.data()+i,std::min(n-i,256))))throw 1;
        const size_t size=llama_state_seq_get_size(ctx,0);
        if(size && size<=limit) {
            try {
                std::vector<uint8_t> cache(size);
                if(llama_state_seq_get_data(ctx,cache.data(),size,0)==size) {
                    if (store) store->persist(n,cache);
                    std::lock_guard<std::mutex> guard(lock);
                    remember({std::move(key),std::move(cache)});
                }
            } catch(const std::bad_alloc&) {
                // Saving a cache must not be necessary to return this result.
            }
        }
        return n;
    }
};
