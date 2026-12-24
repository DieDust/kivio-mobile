package app.kivio.agent

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import java.io.ByteArrayInputStream

/** Hosts a single local-only Linux machine. There is no JavaScript bridge to Android. */
class LinuxActivity : Activity() {
  private lateinit var web: WebView
  private val origin = "https://kivio-linux.invalid"
  private val files = mapOf(
    "index.html" to "text/html", "libv86.js" to "text/javascript", "xterm.js" to "text/javascript",
    "addon-fit.js" to "text/javascript", "machine.js" to "text/javascript", "xterm.css" to "text/css",
    "v86.wasm" to "application/wasm", "alpine" to "application/octet-stream"
  )

  @Suppress("SetJavaScriptEnabled")
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    window.decorView.setBackgroundColor(Color.rgb(21,22,24))
    web = WebView(this)
    web.setBackgroundColor(Color.rgb(21,22,24))
    val wrap=android.widget.FrameLayout(this)
    wrap.addView(web,ViewGroup.LayoutParams(-1,-1))
    setContentView(wrap)
    wrap.setOnApplyWindowInsetsListener { v, insets ->
      @Suppress("DEPRECATION")
      v.setPadding(insets.systemWindowInsetLeft,insets.systemWindowInsetTop,insets.systemWindowInsetRight,insets.systemWindowInsetBottom)
      insets
    }
    web.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      allowFileAccess = false
      allowContentAccess = false
      setGeolocationEnabled(false)
      mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
      cacheMode = WebSettings.LOAD_NO_CACHE
    }
    web.webChromeClient=WebChromeClient()
    web.webViewClient=object : WebViewClient(){
      override fun onRenderProcessGone(view:WebView, detail:RenderProcessGoneDetail):Boolean {
        if(!isFinishing && !isDestroyed){
          confirmSheet("终端已关闭","重新打开可恢复最近的存档。","返回",cancel=null,onCancel={finish()}) { finish() }
        }
        return true
      }
      override fun shouldOverrideUrlLoading(view:WebView, request:WebResourceRequest):Boolean {
        val url=request.url.toString()
        if (url=="$origin/finish" && request.isForMainFrame) finish()
        return url!="$origin/index.html"
      }
      override fun shouldInterceptRequest(view:WebView, request:WebResourceRequest): WebResourceResponse {
        val name=request.url.lastPathSegment.orEmpty()
        val mime=files[name]
        if(mime!=null && request.url.toString()=="$origin/$name"){
          // Android packages .gz assets transparently under the name without the suffix.
          val handle=try { if(name=="alpine")LocalAssets.disk(this@LinuxActivity) else assets.open("kivio-linux/$name",android.content.res.AssetManager.ACCESS_STREAMING) }
          catch (_:java.io.IOException) {
            return WebResourceResponse("text/plain","UTF-8",404,"Missing",emptyMap(),ByteArrayInputStream(byteArrayOf()))
          }
          return WebResourceResponse(mime,if(mime.startsWith("text")) "UTF-8" else null,handle)
        }
        return WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),ByteArrayInputStream(byteArrayOf()))
      }
    }
    if(android.os.Build.VERSION.SDK_INT>=30) window.insetsController?.setSystemBarsAppearance(0,24)
    web.loadUrl("$origin/index.html")
  }
  @Deprecated("Android back")
  override fun onBackPressed() {
    confirmSheet("退出 Linux 终端？","保存环境会保留文件和进行中的会话，约需 120 MB 可用空间。","保存并退出",
      secondary="放弃本次更改",alternate={finish()}) {
      web.evaluateJavascript("window.saveAndExit?.();void 0",null)
    }
  }
  override fun onDestroy() {
    (web.parent as? ViewGroup)?.removeView(web)
    web.destroy()
    super.onDestroy()
  }
}
