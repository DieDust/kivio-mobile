package app.kivio.agent

import android.content.Context
import android.os.StatFs
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

internal const val OFFLINE = "device-qwen25"
internal const val LOCAL_NAME = "Qwen2.5 · 0.5B"
internal fun offlineProfile() = JSONObject().put("id", OFFLINE).put("model", LOCAL_NAME).put("endpoint", "device")

/** policy, examples and prefix are built-in constants. Only input may contain
 * a user's request or visible screen text. Never cache the latter. */
internal data class LocalQuestion @JvmOverloads constructor(
  val policy:String, val examples:List<Pair<String,String>>, val grammar:String,
  val input:String,val prefix:String="",val extraExamples:List<Pair<String,String>> = emptyList()
){
  fun common()=buildString {
    append(LocalConversation.message("system",policy))
    examples.forEach{(example,result)->
      append(LocalConversation.message("user",example))
      append(LocalConversation.message("assistant",prefix+result))
    }
  }
  fun suffix()=buildString {
    // Extra examples for a mid-turn edit follow the shared cache boundary.
    // Changing topics cannot evict the common intent policy or store a draft.
    extraExamples.forEach{(example,result)->
      append(LocalConversation.message("user",example))
      append(LocalConversation.message("assistant",prefix+result))
    }
    append(LocalConversation.message("user",input))
    append("<|im_start|>assistant\n").append(prefix)
  }
}

internal object LocalModel {
  init { System.loadLibrary("kivio_local") }
  private const val SHA = LocalAssets.MODEL
  private const val SIZE = LocalAssets.MODEL_BYTES
  private external fun reset()
  external fun cancel()
  private external fun stream(): ByteArray
  private external fun plan(path:ByteArray, prompt:ByteArray, grammar:ByteArray,commonBytes:Int,file:PlanFile?):ByteArray?
  private external fun generate(path: ByteArray, prompt: ByteArray): Int
  @Volatile private var stage = ""
  @Volatile private var calls = emptyList<String>()
  @Volatile private var interrupted = false

  fun prepare() {
    reset()
    interrupted = false
    stage = "准备本机模型"
    calls = emptyList()
  }

  fun stop() {
    interrupted = true
    cancel()
  }

  fun progress() = JSONObject().put("text", stream().decodeToString().trimEnd('\uFFFD'))
    .put("calls", JSONArray(calls)).put("stage", stage).toString()

  private fun weights(context: Context): File {
    val file = File(context.noBackupFilesDir, "$SHA.gguf")
    if (file.isFile && file.length() == SIZE) return file
    check(StatFs(file.parent!!).availableBytes > SIZE + 32L*1024*1024) { "SPACE" }
    val tmp = File(file.parentFile, "model.part")
    try {
      val digest = MessageDigest.getInstance("SHA-256")
      context.assets.open("kivio-qwen.gguf").use { input ->
        FileOutputStream(tmp).use { output ->
          val block = ByteArray(1024 * 512)
          var done = 0L
          while (true) {
            check(!interrupted)
            val n = input.read(block)
            if (n < 0) break
            output.write(block, 0, n)
            digest.update(block, 0, n)
            done += n
            stage = "首次准备离线模型  " + (done*100/SIZE) + "%"
          }
          output.fd.sync()
        }
      }
      check(digest.digest().joinToString("") { "%02x".format(it) } == SHA)
      Os.rename(tmp.path, file.path)
      return file
    } finally { tmp.delete() }
  }

  fun choose(context:Context,question:LocalQuestion):String {
    check(!interrupted)
    val path=weights(context).path.toByteArray()
    val reuse=!context.getSystemService(android.app.ActivityManager::class.java).isLowRamDevice
    with(question){
      val common=common().toByteArray()
      val suffix=suffix().toByteArray()
      check(!interrupted)
      // Only the compiled-in policies and synthetic examples can be cached.
      // The vocabulary/grammar, user input and ordinary conversation never are.
      val file=if(reuse) PlanFile.publicExamples(context,common) else null
      val result=checkNotNull(plan(path,common+suffix,grammar.toByteArray(),if(reuse)common.size else 0,file))
      check(!interrupted)
      return result.decodeToString(throwOnInvalidSequence=true).trim()
    }
  }

  fun planGoal(context:Context,goal:String,afterCompletion:Boolean=false,steering:Boolean=false,followUp:Boolean=false,
               progress:(String,String)->Unit):String {
    check(LocalAssets.model(context) && !interrupted)
    return LocalPlanner.plan(goal,afterCompletion,{AssistantTasks.appLabels(context)},progress,steering,context.englishUi(),followUp){
      choose(context,it)
    }.encode()
  }

  // PhoneHost owns the same single-flight JNI session as ordinary chat.
  fun decide(context:Context,payload:JSONObject):JSONObject {
    check(LocalAssets.model(context) && !interrupted)
    val messages=payload.getJSONArray("messages")
    val prompt=buildString{
      for(i in 0 until messages.length()){
        val entry=messages.getJSONObject(i)
        append(message(entry.getString("role"),entry.getString("content")))
      }
      append("<|im_start|>assistant\n")
    }
    val file=weights(context)
    check(!interrupted && generate(file.path.toByteArray(),prompt.toByteArray())==0 && !interrupted)
    val response=JSONObject().put("content",stream().decodeToString().trim())
    return JSONObject().put("choices",JSONArray().put(JSONObject().put("message",response)))
  }

  private fun message(role: String, text: String) = LocalConversation.message(role,text)

  fun run(context: Context, prompt: String, document: String, history: JSONArray, hasFile:Boolean,
          instructions:String,manual:String,update:LocalConversation.Update?=null): JSONObject {
    fun failure(reason: String) = JSONObject().put("error",reason)
    fun success(text: String) = JSONObject().put("text",text).put("calls", JSONArray(calls))
    if (hasFile) {
      if (document.length > 2700) return failure("离线模型适合短材料。请截取需要处理的段落，或改用在线模型。")
      calls = listOf("read_document")
    }
    // A tool result is not a user file. Ask the model how to present an
    // attached document, without inspecting keywords or auto-writing anything.
    val wantsFile = hasFile && runCatching {
      check(!interrupted)
      val select=message("system","用户要制作、保存或导出一份文档时选择文件；普通问答和阅读材料选择回答。")+
        message("user",prompt)+"<|im_start|>assistant\n"
      val grammar="root ::= \"回答\" | \"文件\""
      plan(weights(context).path.toByteArray(),select.toByteArray(),grammar.toByteArray(),0,null)?.decodeToString()=="文件"
    }.getOrDefault(false)
    fun request(compact:Boolean)=LocalConversation.reply(prompt,document,wantsFile,history,instructions,manual,compact,update).toByteArray()
    val full=request(false)
    val path = try { weights(context).path } catch (e: Exception) {
      return failure(if (e.message=="SPACE") "首次运行需要至少 520 MB 可用空间。" else "请点顶部模型名，在离线资源里下载或导入本机模型。")
    }
    if (interrupted) return failure("已停止")
    stage = "正在本机推理"
    var code = generate(path.toByteArray(),full)
    // Code 2 is the native token bound checked before any text is emitted.
    // Only shrink optional context. Never replay a tool, send or attachment.
    if(code==2 && document.isEmpty() && !interrupted){
      val reduced=request(true)
      if(reduced.size<full.size && !interrupted)code=generate(path.toByteArray(),reduced)
    }
    if(interrupted)return failure("已停止")
    if (code == 2) return failure("已超出本机模型上下文。请缩短材料，或新建对话。")
    if (code != 0) return failure("本机模型未完成推理。请重试，若反复中断请检查离线资源和可用内存。")
    val text = stream().decodeToString().trim().trimEnd('\uFFFD')
    if (text.isEmpty()) return failure("本机模型没有返回内容，请换个问法。")
    if (wantsFile) {
      calls = calls + "draft_file"
      return success("内容已整理好，可以编辑后保存。").put("draft",
        JSONObject().put("name", "整理结果").put("text",text))
    }
    return success(text)
  }
}
