package app.kivio.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import java.text.Normalizer

/** Local discovery only. These intents are queried, never sent. Selecting an
 * app still requires a fresh launcher binding and a verified conversation. */
internal object CommunicationApps {
  internal data class Evidence(
    val messaging:Boolean=false,val social:Boolean=false,val text:Boolean=false,
    val contacts:Boolean=false,val smsHandler:Boolean=false,val smsPermission:Boolean=false,
    val otherHandler:Boolean=false
  ){
    fun supports(legacy:Boolean,named:Boolean):Boolean{
      // Only handling the SMS/MMS transport establishes that role. Some
      // older IM apps declare SEND_SMS or also expose a web/file viewer.
      if(smsHandler)return false
      if(legacy || messaging)return true
      if(smsPermission || otherHandler)return false
      return social && (text || contacts || named) || text && contacts
    }
  }

  private fun key(name:String)=Normalizer.normalize(name,Normalizer.Form.NFKC)
    .filterNot(Char::isWhitespace).lowercase()

  internal fun select(apps:List<TargetApp>,facts:Map<String,Evidence>,explicit:String=""):List<MessageChannel>{
    val names=apps.groupingBy{key(it.title)}.eachCount()
    val permitted=apps.filter{ClickService.permitted(it.packageId)}
    val requested=explicit.trim().takeIf{MessageChannel.validLabel(it)}
    val chosen=requested?.let{TaskRouter.bind(it,permitted,it)}
    return permitted.mapNotNull{app->
      val id=app.packageId
      val found=facts[id]?:return@mapNotNull null
      if(app.defaultCalculator ||
        listOf("browser","files","mail").any{TaskRouter.knownHandler(it,app)})return@mapNotNull null
      val alias=MessageChannel.aliases.singleOrNull{it.packageId==id}
      val channel=alias?:MessageChannel(app.title,id)
      val named=app==chosen && requested!=null && channel.accepts(requested)
      // A share target alone could be a note editor or cloud drive. An
      // explicitly named social app can keep its conversations private.
      if(!found.supports(alias!=null,named))return@mapNotNull null
      val title=key(app.title)
      if(!MessageChannel.validLabel(app.title) || !MessageChannel.validLabel(title) || names[title]!=1 ||
          MessageChannel.from(title)?.packageId?.let{it!=id}==true)return@mapNotNull null
      if(TaskRouter.bind(app.title,permitted,app.title)!=app ||
          TaskRouter.bind(channel.label,permitted,channel.label)!=app)return@mapNotNull null
      channel
    }.distinctBy{it.packageId}
  }

  fun available(context:Context,explicit:String=""):List<MessageChannel> = try {
    val pm=context.packageManager
    val apps=context.launchers()
    val ids=apps.mapTo(hashSetOf()){it.packageId}
    // The existing MAIN/LAUNCHER visibility declaration covers every allowed
    // package. Ignore hidden services and filters belonging to other apps.
    fun handlers(intent:Intent,textOnly:Boolean=false):Set<String>{
      val flags=if(textOnly)PackageManager.GET_RESOLVED_FILTER else 0
      return pm.queryIntentActivities(intent,flags).mapNotNullTo(hashSetOf()){result->
        val activity=result.activityInfo?:return@mapNotNullTo null
        if(!activity.exported || activity.packageName !in ids)return@mapNotNullTo null
        if(textOnly){
          val filter=result.filter?:return@mapNotNullTo null
          // Android can store a partial text/* MIME type as just "text".
          if((0 until filter.countDataTypes()).none{isTextType(filter.getDataType(it))})return@mapNotNullTo null
        }
        activity.packageName
      }
    }
    fun main(category:String)=handlers(Intent(Intent.ACTION_MAIN).addCategory(category))
    fun address(scheme:String)=handlers(Intent(Intent.ACTION_SENDTO,Uri.fromParts(scheme,"",null)))
    val messages=main(Intent.CATEGORY_APP_MESSAGING)+address("imto")+address("xmpp")
    val text=handlers(Intent(Intent.ACTION_SEND).setType("text/plain"),true)
    val social=pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
      .mapNotNullTo(hashSetOf()){it.activityInfo?.takeIf{a->a.exported &&
          a.applicationInfo?.category==ApplicationInfo.CATEGORY_SOCIAL}?.packageName}
    val sms=listOf("sms","smsto","mms","mmsto").flatMapTo(hashSetOf(),::address)
    runCatching{Telephony.Sms.getDefaultSmsPackage(context)}.getOrNull()?.let{sms.add(it)}
    val other=main(Intent.CATEGORY_APP_BROWSER)+main(Intent.CATEGORY_APP_FILES)+
      main(Intent.CATEGORY_APP_EMAIL)+main(Intent.CATEGORY_APP_CONTACTS)+address("mailto")+
      handlers(Intent(Intent.ACTION_VIEW,Uri.parse("https://example.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE))+
      handlers(Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream"))
    val potential=messages+social+text+MessageChannel.aliases.map{it.packageId}
    val facts=mutableMapOf<String,Evidence>()
    for(id in potential){
      if(id !in ids || !ClickService.permitted(id))continue
      // Inspect package declarations only. No contact permission or contact
      // records are requested from the user or another app.
      val info=runCatching{pm.getPackageInfo(id,PackageManager.GET_PERMISSIONS)}.getOrNull()?:continue
      val app=info.applicationInfo?:continue
      if(app.packageName!=id || !app.enabled || (app.flags and ApplicationInfo.FLAG_SUSPENDED)!=0)continue
      val permissions=info.requestedPermissions.orEmpty()
      facts[id]=Evidence(messaging=id in messages,social=id in social,text=id in text,
        contacts=Manifest.permission.READ_CONTACTS in permissions,
        smsHandler=id in sms,smsPermission=Manifest.permission.SEND_SMS in permissions,otherHandler=id in other)
    }
    select(apps,facts,explicit).filter{channel->
      runCatching{DisplayLaunch.entry(pm,context.packageName,channel.packageId)?.packageName==channel.packageId}
        .getOrDefault(false)
    }
  }catch(_:RuntimeException){emptyList()}

  internal fun isTextType(type:String)=type=="text/plain" || type=="text/*" || type=="text"
}
