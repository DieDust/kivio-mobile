package app.kivio.agent

import android.app.Activity
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import org.json.JSONObject
import java.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keep independent opt-ins for audio and text. A linked service resolves its credentials only on use. */
internal object VoiceOptions {
  private const val alias="kivio-voice-v1"
  private fun store(c:Context)=c.getSharedPreferences("voice-profiles",0)
  private fun slot(out:Boolean)=if(out)"tts" else "asr"
  fun selected(c:Context,out:Boolean)=store(c).getString(slot(out),"").orEmpty()
  private fun ref(p:VoiceSpec)=p.id+if(p.service.isEmpty())"" else "@"+p.service
  private fun preset(c:Context,out:Boolean):VoiceSpec? {
    val id=selected(c,out)
    return VoiceSpec.presets(out).find{it.id==id.substringBefore('@')}?.copy(service=id.substringAfter('@',""))
  }
  fun name(c:Context,out:Boolean):String{
    if(selected(c,out).isBlank())return ""
    return runCatching{active(c,out).model}.getOrDefault(c.uiText("需重新关联服务","Relink provider"))
  }

  @Synchronized private fun key():SecretKey{
    val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    (ks.getKey(alias,null) as? SecretKey)?.let{return it}
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
      init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
      generateKey()
    }
  }

  private fun read(c:Context,p:VoiceSpec):VoiceSpec?{
    val id=slot(p.out)+"-"+ref(p)
    val bytes=Base64.getDecoder().decode(store(c).getString(id,null)?:return null)
    val cipher=Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
    cipher.updateAAD(id.toByteArray())
    val saved=JSONObject(String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8))
    return p.copy(base=saved.getString("url"),model=saved.getString("model"),voice=saved.getString("voice"),
      appId=saved.optString("app"),secret=saved.optString("key"),service=saved.optString("service"))
      .also{ require(it.service==p.service) }
  }

  fun active(c:Context,out:Boolean):VoiceSpec{
    val spec=checkNotNull(read(c,checkNotNull(preset(c,out))))
    val active=if(spec.service.isEmpty())spec else PhoneHost.get(c).speechSources().first{it.id==spec.service}.resolve(spec)
    return active.also{it.validate()}
  }
  private fun save(c:Context,p:VoiceSpec) {
    p.validate()
    if(p.service.isNotBlank())require(PhoneHost.get(c).speechSources().first{it.id==p.service}.resolve(p).secret==p.secret)
    val id=slot(p.out)+"-"+ref(p)
    val cipher=Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE,key())
    cipher.updateAAD(id.toByteArray())
    val data=JSONObject().put("url",p.base).put("model",p.model).put("voice",p.voice).put("app",p.appId).put("service",p.service).put("key",if(p.service.isEmpty())p.secret else "")
    val sealed=cipher.iv+cipher.doFinal(data.toString().toByteArray())
    check(store(c).edit().putString(id,Base64.getEncoder().encodeToString(sealed)).putString(slot(p.out),ref(p)).commit())
  }
  private fun SheetViews.voiceName(p:VoiceSpec)=when(p.id){
    "qwen"->t(p.name,"Qwen")
    "doubao"->t(p.name,"Doubao")
    "openai"->t(p.name,"OpenAI compatible")
    else->p.name
  }
  private fun SheetViews.protocol(p:VoiceSpec)=when{
    p.transcribeClip->t(p.transport,"After a pause")
    p.out && p.transport.startsWith("PCM")->t(p.transport,"PCM stream")
    else->p.transport
  }
  fun choose(a:Activity,out:Boolean,done:()->Unit) {
    val sheet=KivioSheet(a)
    val active=selected(a,out)
    sheet.dialog.setOnCancelListener{done()}
    with(sheet.ui){
      sheet.body.put(label(if(out)t("语音朗读","Read aloud") else t("语音识别","Dictation"),21,ink,true),44)
      val list=column()
      sheet.body.put(ScrollView(a).kivioBar(sheet.ui).apply{addView(list)},-2,-1,1f)
      fun option(name:String,tag:String,checked:Boolean,click:()->Unit){
        val item=list.put(row().apply{background=fill(if(checked)soft else bg,Corners.FIELD)},58,top=3)
        item.put(label(name,16,if(checked)blue else ink,true),46,0,1f,start=12)
        item.put(label(tag,13,faint).apply{maxWidth=px(128);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.MIDDLE},44,-2)
        item.put(label(if(checked)"✓" else "›",19,if(checked)blue else faint,true).apply{gravity=Gravity.CENTER},44,38)
        item.setKivioClickListener{sheet.dialog.dismiss();click()}
      }
      val prefs=a.getSharedPreferences("kivio-device",0)
      val system=prefs.getString("voiceSystem","0")=="1" && VoicePolicy.system(a)
      option(if(out)t("系统朗读","System voice") else t("本机识别","On device"),if(out)t("默认","Default") else if(VoicePolicy.local(a))t("离线","Offline") else t("需语音包","Pack needed"),
        active.isBlank() && (out||!system)){
        store(a).edit().remove(slot(out)).apply()
        if(!out)prefs.edit().putString("voiceSystem","0").apply()
        done()
      }
      if(!out && VoicePolicy.system(a))option(t("系统语音服务","System speech"),t("可能联网","May use data"),active.isBlank() && system){
        store(a).edit().remove(slot(out)).apply()
        prefs.edit().putString("voiceSystem","1").apply()
        done()
      }
      val sources=PhoneHost.get(a).speechSources()
      if(sources.isNotEmpty()){
        list.put(label(t("模型管理","My providers"),14,faint,true),36,top=8)
        for(source in sources){
          val p=source.transport(out)
          val previous=runCatching{read(a,p)}.getOrNull()
          val linked=speechModels(source.models,out,p.transcribeClip)
          val tag=previous?.takeIf{it.base==p.base}?.model ?: when(linked.size){
            0->t("选择模型","Select model")
            1->linked.first()
            else->linked.size.toString()+t(" 个模型"," models")
          }
          option(source.name,tag,active==ref(p)){
            edit(a,p,done,source)
          }
        }
      }
      if(active.contains('@') && sources.none{ref(it.transport(out))==active}){
        option(t("原服务已移除","Provider removed"),t("解除关联","Unlink"),false){
          store(a).edit().remove(slot(out)+"-"+active).remove(slot(out)).apply()
          done()
        }
      }
      list.put(label(t("独立服务","Other providers"),14,faint,true),36,top=8)
      VoiceSpec.presets(out).forEach{preset->
        val previous=runCatching{read(a,preset)}.getOrNull()
        option(voiceName(preset),previous?.model?:protocol(preset),active==ref(preset)){
          edit(a,preset,done)
        }
      }
    }
    sheet.show()
  }
  private fun edit(a:Activity,preset:VoiceSpec,done:()->Unit,source:SpeechSource?=null){
    val current=runCatching{read(a,preset)}.getOrNull()?.takeIf{source==null || it.base==preset.base}
    val initial=speechModels(source?.models.orEmpty(),preset.out,preset.transcribeClip)
    val p=current ?: initial.firstOrNull()?.let{preset.copy(model=it)} ?: preset
    val sheet=KivioSheet(a,full=true,secure=true)
    val request=java.util.concurrent.atomic.AtomicReference<javax.net.ssl.HttpsURLConnection?>()
    var revision=0
    fun cancelQuery(){
      revision++
      request.getAndSet(null)?.let{connection->kotlin.concurrent.thread{connection.disconnect()}}
    }
    sheet.dialog.setOnDismissListener{cancelQuery()}
    sheet.dialog.setOnCancelListener{choose(a,p.out,done)}
    with(sheet.ui){
      val bar=header(sheet.body,if(p.out)t("语音朗读","Read aloud") else t("语音识别","Dictation")){sheet.dialog.cancel()}
      val tabs=sheet.body.put(EditorTabs(sheet.ui,t("服务","Provider"),t("模型","Models")),top=6)
      val scroller=sheet.body.put(ScrollView(a).kivioBar(sheet.ui),0,-1,1f,top=6)
      val body=column()
      scroller.addView(body)
      val config=body.put(column())
      val list=body.put(column())
      val warning=sheet.body.put(label("",14,danger),top=6)
      val save=sheet.body.put(chip(t("选择模型","Select model"),true){},48,top=8)
      fun fieldRow(box:android.widget.LinearLayout,title:String,textValue:String,hint:String=""):android.widget.EditText{
        box.put(label(title,14,ink,true),top=15)
        return box.put(field(hint).apply{
          inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
          isSingleLine=true
          isSaveEnabled=false
          importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
          setText(textValue)
        },50,top=6)
      }
      config.put(label(source?.name?:voiceName(p),18,ink,true),top=16)
      val url=if(source==null)fieldRow(config,t("服务地址","Base URL"),p.base) else null
      val secret=if(source==null)fieldRow(config,if(p.id=="doubao")t("API Key 或 Access Key","API key or access key") else "API Key","",
        if(current==null)t("输入服务密钥","Enter key") else t("已保存，留空沿用","Keep saved key")).apply{
          inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else null
      if(source!=null){
        config.put(label(t("跟随对话服务的地址和密钥","Uses your chat provider’s URL and key."),14,faint),top=10)
        config.put(label(p.base,15,ink).apply{setTextIsSelectable(true)},top=6)
        config.put(label(voiceName(p)+" · "+protocol(p),14,blue,true),top=8)
      }
      val app=if(p.id=="doubao")fieldRow(config,"App ID",p.appId,t("使用新版 API Key 可留空","Optional with the new API key")) else null
      fun notice()=when{
        p.out->t("朗读时向此服务发送所选文字。","The selected text is sent to this service for playback.")
        (url?.text?.toString()?.trim()?.trimEnd('/')?:p.base)==routerBase->
          t("停顿后转写 · 说完后发送这段录音，最长 30 秒。","Sends your recording after a pause, up to 30 seconds.")
        else->t("实时听写 · 收音时向此服务传输音频。","Streams audio to this service while you speak.")
      }
      val sendHint=config.put(label(notice(),14,faint),top=18)
      if(current!=null)config.put(chip(if(source!=null)t("解除语音关联","Unlink voice") else t("移除此配置","Remove setup")){
        a.confirmSheet(t("移除这项语音配置？","Remove voice setup?"),t("不影响对话模型和其他语音设置。","Chat models and other voice settings are kept."),t("移除","Remove")){
          val op=store(a).edit().remove(slot(p.out)+"-"+ref(p))
          if(selected(a,p.out)==ref(p))op.remove(slot(p.out))
          op.apply()
          sheet.dialog.dismiss()
          done()
        }
      }.apply{setTextColor(danger)},46,top=18)
      val model=fieldRow(list,if(p.id=="doubao")t("资源 ID","Resource ID") else t("模型 ID","Model ID"),
        if(source!=null && current==null && initial.isEmpty() && p.id=="openai" && p.base!="https://api.openai.com/v1")"" else p.model,
        t("从下方选择或输入 ID","Select or type an ID"))
      val voice=if(p.out && p.id!="deepgram")fieldRow(list,t("音色 ID","Voice ID"),p.voice) else null
      val tone=if(voice!=null)list.put(chip(t("选择音色","Choose voice")){},44,top=6) else null
      var tones=emptyMap<String,List<String>>()
      fun options()=tones[model.text.toString().trim()].orEmpty()
      tone?.setKivioClickListener{
        val items=options()
        if(items.isEmpty())return@setKivioClickListener
        val chooser=KivioSheet(a,secure=true)
        with(chooser.ui){
          chooser.body.put(label(t("选择音色","Choose voice"),19,ink,true),48)
          val filter=chooser.body.put(field(t("搜索音色","Search voices")),46,top=4)
          val choices=column()
          chooser.body.put(ScrollView(a).kivioBar(chooser.ui).apply{addView(choices)},-2,-1,1f,top=6)
          fun showNames(term:String){
            choices.removeAllViews()
            val names=items.filter{it.contains(term.trim(),true)}
            for(name in names.take(60)){
              val current=voice?.text?.toString()==name
              val title=if(current)"✓  "+name else name
              choices.put(label(title,16,if(current)blue else ink,current),46).setKivioClickListener{
                voice?.setText(name)
                chooser.dialog.dismiss()
              }
            }
            if(names.isEmpty())choices.put(label(t("没有匹配的音色","No matching voices"),14,faint),42)
            if(names.size>60)choices.put(label(t("输入名称搜索其余音色","Search by name for more"),14,faint),42)
          }
          filter.onEdit{showNames(it)}
          showNames("")
        }
        chooser.show()
      }
      val header=list.put(row(),48,top=14)
      val title=header.put(label(t("服务端模型","Available models"),16,ink,true),48,0,1f)
      val fetch=header.put(chip(t("拉取模型","Fetch")){},40,100)
      val search=list.put(field(t("搜索模型 ID","Search model IDs")).apply{isSingleLine=true},46,top=5)
      val summary=list.put(label("",13,faint),top=8)
      val choices=list.put(column(),top=4)
      val modelHint=list.put(label(notice(),13,faint),top=12)
      var ids=initial
      var limit=4
      var touched=false
      var assigning=false
      var loaded=false
      fun render(){
        choices.removeAllViews()
        val term=search.text.toString().trim()
        val matches=ids.filter{it.contains(term,true)}
        val suggested=ids.firstOrNull()
        val visible=matches.take(limit).toMutableList()
        val selected=model.text.toString().trim()
        if(selected in matches && selected !in visible)visible.add(selected)
        tone?.visibility=if(options().isEmpty())View.GONE else View.VISIBLE
        tone?.text=t("选择音色 · ","Voices · ")+options().size
        title.text=if(loaded)t("模型 · ","Models · ")+ids.size else if(source!=null && p.base!=routerBase)t("已添加的模型","My models") else t("服务端模型","Available models")
        summary.text=when{
          matches.isEmpty() && ids.isNotEmpty()->t("没有匹配项，可手动输入 ID","No matches. Enter a model ID.")
          p.id=="doubao"->t("请使用语音控制台的资源 ID","Use the resource ID from the speech console.")
          (url?.text?.toString()?.trim()?.trimEnd('/')?:p.base)==routerBase->
            if(p.out)t("朗读模型 · PCM 流","Read aloud · PCM stream") else t("语音识别模型 · 停顿后转写","Dictation · After a pause")
          ids.isEmpty()->t("从服务端获取模型，或手动输入模型 ID","Fetch models or enter an ID.")
          else->if(p.out)t("语音朗读","Read aloud") else t("实时听写","Live dictation")
        }
        for(id in visible){
          val checked=id==model.text.toString().trim()
          val item=choices.put(row().apply{background=fill(if(checked)soft else bg,Corners.INSET)},50)
          item.put(label(id,15,if(checked)blue else ink,checked).apply{
            maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.MIDDLE
          },46,0,1f,start=8)
          if(id==suggested && VoiceCatalog.recommended(id,p.out,p.transcribeClip))item.put(label(t("推荐","Best fit"),12,blue,true),46,40)
          if(checked)item.put(label("✓",18,blue,true),46,32)
          item.setKivioClickListener{
            model.setText(id)
            model.setSelection(id.length)
            val choices=options()
            if(voice!=null && choices.isNotEmpty() && voice.text.toString() !in choices)voice.setText(choices.first())
            warning.text=""
          }
        }
        if(matches.size>visible.size)choices.put(chip(t("其他型号 · ","More · ")+(matches.size-visible.size)){limit+=30;render()},44)
      }
      fun base()=url?.text?.toString()?.trim()?.trimEnd('/')?:p.base
      fun token()=source?.key?:secret?.text?.toString()?.trim()?.ifBlank{
        if(base()==current?.base)current.secret else ""
      }.orEmpty()
      fun changed(){
        cancelQuery()
        ids=emptyList();tones=emptyMap();loaded=false;fetch.isEnabled=true;fetch.text=t("拉取模型","Fetch")
        sendHint.text=notice();modelHint.text=notice()
        render()
      }
      url?.onEdit{changed()}
      secret?.onEdit{changed()}
      search.onEdit{limit=if(it.isBlank())4 else 30;render()}
      val redraw=Runnable{render()}
      model.onEdit{
        if(!assigning)touched=true
        list.removeCallbacks(redraw)
        list.postDelayed(redraw,70)
      }
      fun query(){
        val endpoint=source?.endpoint?:completionEndpoint(
          if(p.id=="qwen")base()+"/compatible-mode/v1" else base())
        val key=token()
        if(endpoint==null || key.isBlank()){warning.text=t("请检查服务地址与密钥","Check the provider URL and key.");return}
        val stamp=++revision
        fetch.isEnabled=false;fetch.text=t("拉取中…","Loading…");warning.text=""
        kotlin.concurrent.thread(name="speech-catalog"){
          val result=runCatching{fetchModels(endpoint,key,{request.set(it)},p.id,p.out)}
          a.runOnUiThread{
            if(revision!=stamp || !sheet.dialog.isShowing)return@runOnUiThread
            request.set(null)
            fetch.isEnabled=true;fetch.text=t("刷新模型","Refresh")
            result.onSuccess{
              val router=endpoint.removeSuffix(completionPath)==routerBase
              val suitable=speechModels(it.ids,p.out,router && !p.out)
              // A dedicated speech endpoint can explicitly advertise a vendor-specific ID.
              val declared=if(router)it.ids.filterNot{id->VoiceCatalog.blocked(id,p.out,!p.out)} else emptyList()
              ids=(suitable+declared+initial).distinct()
              tones=it.voices
              if(current==null && !touched && ids.isNotEmpty() && model.text.toString() !in ids){
                assigning=true
                model.setText(ids.first())
                assigning=false
                val names=options()
                if(voice!=null && names.isNotEmpty() && voice.text.toString() !in names)voice.setText(names.first())
              }
              loaded=true;limit=4;render()
              if(ids.isEmpty())warning.text=t("服务未列出兼容的语音模型，可手动输入 ID","No compatible models listed. Enter an ID.")
            }.onFailure{warning.text=(it as? CatalogError)?.let{e->t(e.reason,e.english)}?:t("未能获取列表，可手动输入 ID","Can’t fetch models. Enter an ID.")}
          }
        }
      }
      if(p.id=="doubao"){fetch.visibility=View.GONE;search.visibility=View.GONE}
      fetch.setKivioClickListener{query()}
      fun formState()=listOf(url,app,model,voice).map{it?.text?.toString()}
      val baseline=formState()
      sheet.hasEdits={secret?.text?.isNotEmpty()==true || formState()!=baseline}
      var selecting=false
      fun page(choose:Boolean){
        selecting=choose
        warning.text=""
        tabs.show(choose,scroller,config,list)
        save.text=if(choose)t("保存并使用","Save and use") else t("选择模型","Select model")
        sheet.dialog.currentFocus?.clearFocus()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(bar.windowToken,0)
        if(choose)render()
      }
      tabs.change=::page
      save.setKivioClickListener{
        if(!selecting){page(true);return@setKivioClickListener}
        val next=p.copy(base=base(),secret=token(),model=model.text.toString().trim(),
          voice=voice?.text?.toString()?.trim().orEmpty(),appId=app?.text?.toString()?.trim().orEmpty())
        if(options().isNotEmpty() && next.voice !in options()){
          warning.text=t("请为当前模型选择支持的音色","Select a supported voice.");return@setKivioClickListener
        }
        if(VoiceCatalog.blocked(next.model,next.out,next.transcribeClip)){
          warning.text=if(ModelUse.of(next.model)==ModelUse.LIVE)t("实时对话模型需要双向语音接口，请选用独立的识别或朗读模型","This model needs two-way audio. Choose a dictation or read-aloud model.")
            else if(next.out)t("请选择语音朗读模型","Choose a read-aloud model.") else t("请选择此接口支持的听写模型","Choose a supported dictation model.")
          return@setKivioClickListener
        }
        if(runCatching{next.validate()}.isFailure){warning.text=t("请检查 HTTPS 地址、密钥、模型和音色","Check the HTTPS URL, key, model and voice.");return@setKivioClickListener}
        if(runCatching{save(a,next)}.isFailure){warning.text=t("无法保存，请检查关联服务","Couldn’t save. Check the linked provider.");return@setKivioClickListener}
        sheet.dialog.dismiss()
        done()
      }
      page(source!=null)
      if(source!=null && p.base==routerBase)bar.post{if(sheet.dialog.isShowing)query()}
    }
    sheet.show()
  }
}
