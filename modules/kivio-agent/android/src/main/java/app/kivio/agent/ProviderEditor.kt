package app.kivio.agent

import android.app.Activity
import android.os.Build
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ScrollView
import expo.modules.kotlin.Promise
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/** Keys never cross the JS bridge. A blank edit reuses the saved key only for the exact same endpoint. */
internal fun showSettings(activity:Activity, host:PhoneHost, promise:Promise, mode:String) {
  var editing=when {
    mode.startsWith("models/") -> mode.removePrefix("models/")
    mode=="edit" -> host.configuration().getString("id")
    mode.startsWith("edit/") -> mode.removePrefix("edit/")
    else -> null
  }
  val previous=editing?.let {host.providerGroup(it)}.orEmpty()
  require(editing==null || previous.isNotEmpty())
  val first=previous.firstOrNull()
  val preset=presets.find {it.id==mode}
  val initialUrl=first?.getString("endpoint")?.removeSuffix(completionPath) ?: preset?.url.orEmpty()
  val initialName=first?.optString("name")?.ifBlank { URI(initialUrl).host } ?:
    if(preset?.id=="qwen")activity.uiText(preset.name,"Alibaba Cloud · Qwen") else preset?.name.orEmpty()
  val sheet=KivioSheet(activity,full=true,secure=true)
  val dialog=sheet.dialog
  val choices=ModelChoices(previous.map {it.getString("model")}.filter{it.isNotBlank()})
  val selected=choices.selected
  var catalog:ModelCatalog?=null
  val activeId=host.configuration().optString("id")
  var origin=first
  var models=false
  var saved=false
  var revision=0
  var busy=false
  val connection=java.util.concurrent.atomic.AtomicReference<HttpsURLConnection>()
  with(sheet.ui) {
    val body=sheet.body
    fun link(text:String, color:Int=blue) = label(text,15,color,true).apply {
      gravity=Gravity.CENTER
      isFocusable=true
      minHeight=px(46)
    }
    fun input(hintText:String, value:String="",secret:Boolean=false) = field(hintText).apply {
      setSingleLine(true)
      inputType=InputType.TYPE_CLASS_TEXT or (if(secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
      imeOptions=EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
      if(Build.VERSION.SDK_INT>=26) importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
      isSaveEnabled=false
      setText(value)
      minHeight=px(52)
    }
    fun hideKeyboard(){
      activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(body.windowToken,0)
      dialog.currentFocus?.clearFocus()
    }
    val title=header(body,initialName.ifEmpty {t("自定义服务","Custom provider")}){dialog.cancel()}
    val tabs=body.put(EditorTabs(sheet.ui,t("分组","Group"),t("模型","Models")),top=6)
    val modelsTab=tabs.second
    val viewport=body.put(ScrollView(context).kivioBar(sheet.ui).apply {
      background=fill(bg,Corners.CARD)
      clipToOutline=true
    },0,weight=1f,top=12)
    val pages=column()
    viewport.addView(pages)
    val config=pages.put(column())
    val modelPage=pages.put(column())
    val status=body.put(label("",13,faint).apply { visibility=View.GONE;gravity=Gravity.CENTER },top=6)
    val next=body.put(chip(t("创建分组","Create group"),true){},50,top=10)
    fun report(value:String="",error:Boolean=false) {
      status.text=value
      status.visibility=if(value.isEmpty()) View.GONE else View.VISIBLE
      status.setTextColor(if(error) danger else faint)
    }
    fun section(text:String) {config.put(label(text,14,ink,true),top=16)}
    section(t("分组名称","Group name"))
    val name=config.put(input(t("例如 我的模型服务","e.g. My provider"), initialName),top=8)
    section(t("接口地址  ·  Base URL","Base URL"))
    val address=config.put(input("https://example.com/v1",initialUrl),top=8)
    section(t("API 密钥","API key"))
    val secretRow=config.put(row().apply {background=fill(soft,Corners.FIELD)},top=8)
    val secret=secretRow.put(input(if(first==null)t("粘贴 API Key","Paste API key") else t("地址不变可留空沿用","Keep saved key"),secret=true),-2,0,1f)
    secretRow.put(link(t("显示","Show")).apply {
      setKivioClickListener {
        val show=secret.transformationMethod!=null
        secret.transformationMethod=if(show) null else PasswordTransformationMethod.getInstance()
        secret.setSelection(secret.length())
        text=if(show) t("隐藏","Hide") else t("显示","Show")
      }
    },50,62)
    config.put(label(t("组内模型共用地址和密钥，密钥保存在本机。服务商会收到当前对话、已授权的附件及工具结果。","The key is stored on this device. This provider receives your chat, approved attachments and tool results."),13,faint),top=9)
    val test=config.put(chip(t("测试连接","Test connection")){},48,top=18)
    val remove=if(first!=null) config.put(link(t("移除分组","Remove group"),danger),48,top=12) else null

    val manual=input(t("输入模型 ID","Model ID"))
    val search=input(t("搜索模型或用途","Find a model or role"))
    val currentId=previous.firstOrNull { it.optString("id")==activeId }?.optString("model")
    val picker=ProviderChoices(sheet.ui,choices,currentId,modelPage,search,manual,{
      modelsTab.text=if(selected.isEmpty())t("模型","Models") else t("模型  ","Models  ")+selected.size
    },::report)
    fun formState()=listOf(name.text.toString(),address.text.toString(),selected.toList())
    var baseline=formState()
    sheet.hasEdits={secret.text.isNotEmpty() || manual.text.isNotBlank() || formState()!=baseline}
    fun page(toModels:Boolean) {
      hideKeyboard()
      models=toModels
      tabs.show(models,viewport,config,modelPage)
      next.text=if(models) t("保存模型","Save models") else if(editing==null)t("创建分组","Create group") else t("保存分组","Save group")
      report()
    }
    fun credentials():Pair<String,String>? {
      val url=completionEndpoint(address.text.toString())
      if(url==null){
        page(false)
        report(t("请填写有效的 HTTPS 地址，不能包含查询参数或密钥","Use an HTTPS URL without a key or query string."),true)
        return null
      }
      val key=apiKey(secret.text.toString(),url,origin)
      if(key==null) {
        page(false)
        report(if(origin!=null && origin?.optString("endpoint")!=url) t("地址已更改，请重新输入密钥","URL changed. Re-enter the API key.") else t("请填写有效的 API 密钥","Enter a valid API key."),true)
        return null
      }
      return url to key
    }
    fun cancelFetch() {
      revision++
      busy=false
      picker.loading(false)
      connection.getAndSet(null)?.let { thread(name="model-disconnect") {runCatching {it.disconnect()}} }
    }
    fun query() {
      if(busy) return
      hideKeyboard()
      val (url,token)=credentials() ?: return
      val version=++revision
      busy=true
      picker.loading(true)
      report(t("正在获取模型列表…","Fetching models…"))
      thread(name="model-catalog") {
        val response=runCatching {fetchModels(url,token){connection.set(it)}}
        activity.runOnUiThread {
          if(version!=revision || !dialog.isShowing) return@runOnUiThread
          connection.set(null)
          busy=false
          picker.loading(false)
          response.onSuccess { found ->
            catalog=found
            val ids=found.ids
            picker.catalog(ids)
            report(if(ids.isEmpty()) t("连接成功，列表为空，请手动添加 ID","Connected. No models listed. Enter an ID.") else t("连接成功，已获取 ${ids.size} 个模型","Connected · ${ids.size} found"))
          }.onFailure {
            report((it as? CatalogError)?.let{e->t(e.reason,e.english)} ?: t("未能获取列表，请检查网络与接口，或手动添加 ID","Check the network and URL, or enter an ID."),true)
          }
        }
      }
    }
    fun store(value:ServiceConfig?,openCatalog:Boolean=false) {
      if(!dialog.isShowing)return
      runCatching {host.configure(value,editing)}.onSuccess { service->
        saved=true
        if(openCatalog){
          editing=service
          origin=host.providerGroup(service).firstOrNull()
          secret.text.clear()
          secret.hint=t("地址不变可留空沿用","Keep saved key")
          baseline=formState()
          page(true)
          picker.render()
          report(t("分组已创建，可拉取模型或手动添加","Group created. Fetch or enter model IDs."))
        }else dialog.dismiss()
      }.onFailure {report(t("无法保存，请等当前任务结束并检查存储空间","Wait for the task to finish and check available storage."),true)}
    }
    tabs.change=::page
    test.setKivioClickListener { query() }
    picker.query=::query
    name.onEdit {title.text=it.trim().ifEmpty {t("自定义服务","Custom provider")}}
    listOf(address,secret).forEach {field->
      field.onEdit {
        cancelFetch()
        catalog=null
        search.text.clear()
        report()
        picker.catalog(emptyList())
      }
    }
    remove?.setKivioClickListener {
      activity.confirmSheet(t("移除分组？","Remove group?"),t("此服务的模型和密钥将从本机移除，原对话仍可查看。","Its models and key will be removed from this device. You can still read existing chats."),t("移除","Remove"),secure=true) {store(null)}
    }
    next.setKivioClickListener {
      if(models && manual.text.isNotBlank() && !picker.addManual()) return@setKivioClickListener
      val (url,key)=credentials() ?: return@setKivioClickListener
      val display=name.text.toString().trim().ifBlank {URI(url).host}
      if(display.length>80){page(false);report(t("服务名称请控制在 80 字以内","Use up to 80 characters."),true);return@setKivioClickListener}
      store(ServiceConfig(display,url,key,selected.toList(),catalog,activate=false),openCatalog=!models && editing==null)
    }
    dialog.setOnDismissListener {
      cancelFetch()
      secret.text.clear()
      promise.resolve(saved)
    }
    page(mode.startsWith("models/"))
    picker.render()
    sheet.show()
  }
}
