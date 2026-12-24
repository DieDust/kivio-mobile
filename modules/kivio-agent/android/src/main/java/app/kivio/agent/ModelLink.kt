package app.kivio.agent

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** A point-in-time hint for model connection errors, never a precondition for
 * a request. A validated internet connection need not reach this provider.
 * Do not record addresses, network names, interfaces or the response body. */
internal enum class ModelLink {
  UNKNOWN, NO_DEFAULT, SIGN_IN, UNVERIFIED, VALIDATED;

  private fun hint(english:Boolean):String = if(english)when(this){
    UNKNOWN->""
    NO_DEFAULT->"No default network is available to Kivio"
    SIGN_IN->"The network requires sign-in"
    UNVERIFIED->"Android has not confirmed internet access"
    VALIDATED->"Android last verified internet access"
  }else when(this){
    UNKNOWN->""
    NO_DEFAULT->"Kivio 当前没有可用的默认网络"
    SIGN_IN->"当前网络需要登录"
    UNVERIFIED->"系统尚未确认可访问互联网"
    VALIDATED->"系统上次检测可访问互联网"
  }

  companion object {
    fun current(context:Context):ModelLink=runCatching {
      val manager=context.getSystemService(ConnectivityManager::class.java)?:return UNKNOWN
      val network=manager.activeNetwork?:return NO_DEFAULT
      val caps=manager.getNetworkCapabilities(network)?:return UNKNOWN
      // If the user switched networks between the two reads, neither set of
      // capabilities can usefully describe the current connection.
      if(manager.activeNetwork!=network)return UNKNOWN
      when{
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)->SIGN_IN
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
          caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)->VALIDATED
        else->UNVERIFIED
      }
    }.getOrDefault(UNKNOWN)

    fun describe(kind:String, status:Int, english:Boolean, sample:()->ModelLink):String? {
      if(status in 100..599)return null
      val reason=when(kind){
        "network","connection"->if(english)"Connection to the model failed or was interrupted" else "与模型服务的连接未建立或已中断"
        "timeout"->if(english)"Timed out waiting for the model" else "等待模型回复超时"
        else->return null
      }
      val state=runCatching(sample).getOrDefault(UNKNOWN)
      val hint=state.hint(english)
      return if(hint.isEmpty())reason else "$reason · $hint"
    }
  }
}
