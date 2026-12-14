const { withAppBuildGradle, withAndroidManifest, withMainActivity } = require('expo/config-plugins')
module.exports = (config) => {
  withMainActivity(config, (c) => {
    const src = c.modResults.contents
    // Android can recreate an existing task from its launcher intent, then deliver
    // the notification intent before React has installed the URL event listener.
    if (!src.includes('override fun onNewIntent(')) {
      const anchor = 'class MainActivity : ReactActivity() {'
      if (!src.includes(anchor)) throw new Error('MainActivity template changed')
      c.modResults.contents = src.replace(
        anchor,
        anchor +
          `
  override fun onNewIntent(intent: android.content.Intent) {
    setIntent(intent)
    super.onNewIntent(intent)
  }
`,
      )
    }
    // React Native's JS key events aren't enabled in every build. Intercept only
    // these shortcuts, leaving terminal input and ordinary Tab navigation native.
    if (!src.includes('override fun dispatchKeyEvent(')) {
      const anchor = 'class MainActivity : ReactActivity() {'
      if (!src.includes(anchor)) throw new Error('MainActivity template changed')
      c.modResults.contents = c.modResults.contents.replace(
        anchor,
        anchor +
          `
  override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
    if (event.action == android.view.KeyEvent.ACTION_DOWN && !event.isAltPressed && !event.isShiftPressed) {
      val key = when {
        event.keyCode == android.view.KeyEvent.KEYCODE_K && (event.isCtrlPressed || event.isMetaPressed)
          && currentFocus !is android.webkit.WebView -> "KivioCommandPalette"
        event.keyCode == android.view.KeyEvent.KEYCODE_TAB && event.hasNoModifiers()
          && currentFocus?.getTag(com.facebook.react.R.id.view_tag_native_id) == "kivio-completion"
          -> "KivioAcceptCompletion"
        else -> null
      }
      if (key != null) {
        val bridge = reactHost?.currentReactContext ?: return super.dispatchKeyEvent(event)
        if (event.repeatCount == 0) bridge.emitDeviceEvent(key, null)
        return true
      }
    }
    return super.dispatchKeyEvent(event)
  }
`,
      )
    }
    return c
  })
  withAppBuildGradle(config, (c) => {
    const before = c.modResults.contents
    c.modResults.contents = before.replace(
      /(release \{[^{}]*?)signingConfig signingConfigs.debug/,
      '$1signingConfig null',
    )
    if (!/release \{[^{}]*?signingConfig null/.test(c.modResults.contents))
      throw new Error('Cannot verify unsigned release configuration')
    if (!before.includes('inputs.property("kivioStage"'))
      c.modResults.contents += `
tasks.matching { it.name == 'createBundleReleaseJsAndAssets' }.configureEach {
    inputs.property("kivioStage", System.getenv("EXPO_PUBLIC_KIVIO_STAGE") ?: "4")
}
`
    if (!before.includes('kivio_compile_pool'))
      c.modResults.contents += `
android.defaultConfig.externalNativeBuild.cmake.arguments.addAll([
    "-DCMAKE_JOB_POOLS=kivio_compile_pool=4", "-DCMAKE_JOB_POOL_COMPILE=kivio_compile_pool"
])
`
    return c
  })
  return withAndroidManifest(config, (c) => {
    const app = c.modResults.manifest.application[0]
    app.$['android:allowBackup'] = 'false'
    app.$['android:fullBackupContent'] = 'false'
    app.$['android:usesCleartextTraffic'] = 'false'
    return c
  })
}
