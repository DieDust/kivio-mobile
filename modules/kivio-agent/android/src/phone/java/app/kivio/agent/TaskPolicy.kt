package app.kivio.agent

/** The UI asks only for the next missing capability. The task owns the display. */
internal enum class SetupStep { UNSUPPORTED, ROOT, GET_SERVICE, START_SERVICE, LINK, CONTROLS, RECONNECT, NOTIFICATIONS, READY }
internal data class TaskSetup(
  val supported:Boolean, val rootConfigured:Boolean, val rootAvailable:Boolean,
  val service:String, val controls:Boolean, val notifications:Boolean, val controlsEnabled:Boolean=false,
  val systemDisplay:Boolean=false
) {
  // A running shell service must never displace a verified Root grant.
  // Seeing a su binary by itself does not authorize any operation.
  val useRoot=rootConfigured ||
    !systemDisplay && rootAvailable && service !in setOf("authorized","ready","stopped")
  val mode get()=when {useRoot->"root";systemDisplay->"lsposed";else->"shizuku"}
  val availableMode get()=if(supported && (systemDisplay || service=="authorized" || rootConfigured))mode else ""
  fun nextStep(visible:Boolean)=if(visible)visibleStep else step
  val visibleStep get()=when {
    controls -> SetupStep.READY
    controlsEnabled -> SetupStep.RECONNECT
    else -> SetupStep.CONTROLS
  }
  val step get()=when {
    !supported -> SetupStep.UNSUPPORTED
    useRoot && !rootConfigured -> SetupStep.ROOT
    !systemDisplay && !useRoot && service=="ready" -> SetupStep.LINK
    !systemDisplay && !useRoot && service=="stopped" -> SetupStep.START_SERVICE
    !systemDisplay && !useRoot && service!="authorized" -> SetupStep.GET_SERVICE
    !controls && controlsEnabled -> SetupStep.RECONNECT
    !controls -> SetupStep.CONTROLS
    !notifications -> SetupStep.NOTIFICATIONS
    else -> SetupStep.READY
  }
}

/** Shell and Root cannot claim a framework lease, nor can system claim the shell's lease. */
internal object DisplayAuthority {
  // Only before giving out the surface. A previous grant allows starting
  // the local worker, which must still prove UID 0 on the live Binder call.
  fun beforeLease(requested:String,systemReady:Boolean,rootKnown:Boolean,shellReady:Boolean):String?=when{
    requested=="adb" -> "adb"
    requested !in setOf("lsposed","root","shizuku") -> null
    rootKnown -> "root"
    systemReady -> "lsposed"
    requested=="shizuku" && shellReady -> "shizuku"
    else -> null
  }
  fun recoverFramework(mode:String,owner:Int,screen:Int,started:Boolean,systemReady:Boolean)=
    mode=="root" && owner==-1 && screen==-1 && !started && systemReady

  // An authenticated display worker may briefly outlive its authorizing
  // service. Root and the test host are their own workers, checked by UID
  // and lease. Do not probe an unrelated service on their behalf.
  fun serviceAvailable(mode:String,framework:()->Boolean,shizuku:()->Boolean)=when(mode){
    "root","adb"->true
    "lsposed"->framework()
    "shizuku"->shizuku()
    else->false
  }

  // Evaluate in the bound application, on the calling thread. A screen
  // released during a slow framework call invalidates even a positive reply.
  inline fun lockState(id:Int, live:()->Boolean, unlocked:()->Boolean):Int {
    if(id<=0 || !live())return DisplayTasks.STALE
    val open=try{unlocked()}catch(_:Exception){return DisplayTasks.LOCK_CHECK}
      catch(_:LinkageError){return DisplayTasks.LOCK_CHECK}
    return when{
      !live()->DisplayTasks.STALE
      !open->DisplayTasks.LOCKED
      else->DisplayTasks.OK
    }
  }

  fun allows(mode:String,uid:Int)=when(mode){
    "lsposed"->uid==1000
    "root"->uid==0
    "shizuku"->uid==0 || uid==2000
    "adb"->uid==2000
    else->false
  }
}

/** Removing model access doesn't revoke a local preview or an explicit handoff.
 * A pending synthesis can use the verified local result without another request. */
internal enum class DisplayRevocation {
  LOCAL, PAUSE, ASK, KEEP_RESULT;

  companion object {
    fun resolve(id:String,profile:String,summaryProfile:String,pending:Boolean,textAllowed:Boolean)=when {
      summaryProfile.isNotEmpty() && (id==profile || id==summaryProfile)->KEEP_RESULT
      id!=profile || !pending->LOCAL
      textAllowed->PAUSE
      else->ASK
    }
  }
}

/** A single-task grant is never written to preferences or inherited by the next job. */
internal class TaskConsent {
  private var profile=""
  private var pictures=false
  fun allow(id:String,includeImages:Boolean){
    require(id.isNotBlank())
    profile=id
    pictures=includeImages
  }
  fun text(id:String)=profile.isNotEmpty() && profile==id
  fun images(id:String)=text(id)&&pictures
  fun clear(){profile="";pictures=false}
}

/** Coarsen long account and identity numbers before they leave the phone. */
internal object ScreenPrivacy {
  val sensitiveCaption=Regex("验证码|支付密码|动态口令|one.time (?:password|code)|passcode",RegexOption.IGNORE_CASE)
  private val personal=Regex("""(?<![0-9])(?:[0-9][ -]?){12,18}(?:[0-9]|[Xx])(?![0-9])""")
  fun scrub(text:String)=personal.replace(text,"[号码已隐藏]")
  fun shouldHideImage(page:ObservedPage)=page.blocked || page.text.any(personal::containsMatchIn) ||
      page.nodes.any{personal.containsMatchIn(it.label) || personal.containsMatchIn(it.key)}
}
