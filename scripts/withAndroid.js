const fs = require('node:fs')
const path = require('node:path')
const {
  AndroidConfig,
  withAndroidColors,
  withAndroidColorsNight,
  withAppBuildGradle,
  withAndroidManifest,
  withAndroidStyles,
  withDangerousMod,
  withGradleProperties,
  withMainActivity,
} = require('expo/config-plugins')

const KIVIO_PROGUARD_MARKER = '# kivio-native-modules'
const KIVIO_PROGUARD_RULES = `
${KIVIO_PROGUARD_MARKER}
-keep class app.kivio.** { *; }
-keepclassmembers class app.kivio.** { *; }
`

function upsertGradleProp(items, key, value) {
  const existing = items.find((item) => item.type === 'property' && item.key === key)
  if (existing) {
    existing.value = value
  } else {
    items.push({ type: 'property', key, value })
  }
}

function upsertStyleItem(style, name, value, extra = {}) {
  if (!style.item) style.item = []
  const existing = style.item.find((item) => item.$?.name === name)
  if (existing) {
    existing.$ = { ...existing.$, name, ...extra }
    existing._ = value
  } else {
    style.item.push({ $: { name, ...extra }, _: value })
  }
}

module.exports = (config) => {
  config = withMainActivity(config, (c) => {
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
    const dispatchBlock = `  override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
    if (event.action == android.view.KeyEvent.ACTION_DOWN && !event.isAltPressed && !event.isShiftPressed) {
      val inWebView = currentFocus is android.webkit.WebView
      val primaryMod = event.isCtrlPressed || event.isMetaPressed
      if (!inWebView && primaryMod) {
        if (
          event.keyCode == android.view.KeyEvent.KEYCODE_V &&
          currentFocus is android.widget.EditText &&
          app.kivio.system.KivioSystemModule.tryHandleImagePasteShortcut(this, event.repeatCount == 0)
        ) {
          return true
        }
        val shortcut = when (event.keyCode) {
          android.view.KeyEvent.KEYCODE_K -> "commandPalette"
          android.view.KeyEvent.KEYCODE_N -> "newConversation"
          android.view.KeyEvent.KEYCODE_BACKSLASH -> "toggleSidebar"
          android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> "submit"
          android.view.KeyEvent.KEYCODE_1 -> "tab:Home"
          android.view.KeyEvent.KEYCODE_2 -> "tab:Workspace"
          android.view.KeyEvent.KEYCODE_3 -> "tab:Bots"
          android.view.KeyEvent.KEYCODE_4 -> "tab:Tasks"
          android.view.KeyEvent.KEYCODE_5 -> "tab:Settings"
          else -> null
        }
        if (shortcut != null) {
          val bridge = reactHost?.currentReactContext ?: return super.dispatchKeyEvent(event)
          if (event.repeatCount == 0) bridge.emitDeviceEvent("KivioShortcut", shortcut)
          return true
        }
      }
      if (!inWebView && event.hasNoModifiers()) {
        if (
          event.keyCode == android.view.KeyEvent.KEYCODE_PASTE &&
          currentFocus is android.widget.EditText &&
          app.kivio.system.KivioSystemModule.tryHandleImagePasteShortcut(this, event.repeatCount == 0)
        ) {
          return true
        }
        val eventName = when {
          event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE -> "KivioShortcut"
          event.keyCode == android.view.KeyEvent.KEYCODE_TAB
            && currentFocus?.getTag(com.facebook.react.R.id.view_tag_native_id) == "kivio-completion"
            -> "KivioAcceptCompletion"
          else -> null
        }
        if (eventName != null) {
          val bridge = reactHost?.currentReactContext ?: return super.dispatchKeyEvent(event)
          if (event.repeatCount == 0) {
            bridge.emitDeviceEvent(eventName, if (eventName == "KivioShortcut") "escape" else null)
          }
          return true
        }
      }
    }
    return super.dispatchKeyEvent(event)
  }`
    if (!c.modResults.contents.includes('tryHandleImagePasteShortcut')) {
      const legacy = /  override fun dispatchKeyEvent\(event: android\.view\.KeyEvent\): Boolean \{[\s\S]*?return super\.dispatchKeyEvent\(event\)\n  \}/
      if (legacy.test(c.modResults.contents)) {
        c.modResults.contents = c.modResults.contents.replace(legacy, dispatchBlock)
      } else {
        const anchor = 'class MainActivity : ReactActivity() {'
        if (!c.modResults.contents.includes(anchor)) throw new Error('MainActivity template changed')
        c.modResults.contents = c.modResults.contents.replace(anchor, anchor + '\n' + dispatchBlock + '\n')
      }
    }
    c.modResults.contents = require('./androidWindow')(c.modResults.contents)
    return c
  })
  config = withGradleProperties(config, (c) => {
    // Strip unused Fresco animated GIF native libs and enable R8 + resource shrinking for release APKs.
    upsertGradleProp(c.modResults, 'expo.gif.enabled', 'false')
    upsertGradleProp(c.modResults, 'android.enableMinifyInReleaseBuilds', 'true')
    upsertGradleProp(c.modResults, 'android.enableShrinkResourcesInReleaseBuilds', 'true')
    return c
  })
  config = withAndroidStyles(config, (c) => {
    const styles = c.modResults.resources.style ?? []
    const appTheme = styles.find((s) => s.$?.name === 'AppTheme')
    if (appTheme) {
      upsertStyleItem(appTheme, 'android:windowBackground', '@color/splashscreen_background')
      upsertStyleItem(appTheme, 'android:scrollbarThumbVertical', '@drawable/kivio_scroll_thumb')
      upsertStyleItem(appTheme, 'android:scrollbarThumbHorizontal', '@drawable/kivio_scroll_thumb')
      upsertStyleItem(appTheme, 'android:scrollbarSize', '3dp')
      upsertStyleItem(appTheme, 'android:scrollbarDefaultDelayBeforeFade', '420')
      upsertStyleItem(appTheme, 'android:scrollbarFadeDuration', '210')
      upsertStyleItem(appTheme, 'android:fadeScrollbars', 'true')
      upsertStyleItem(appTheme, 'android:enforceNavigationBarContrast', 'false', { 'tools:targetApi': '29' })
    }
    const splashTheme = styles.find((s) => s.$?.name === 'Theme.App.SplashScreen')
    if (splashTheme) {
      upsertStyleItem(splashTheme, 'android:windowBackground', '@drawable/kivio_launch')
      upsertStyleItem(splashTheme, 'android:windowSplashScreenAnimatedIcon', '@mipmap/ic_launcher', {
        'tools:targetApi': '31',
      })
      upsertStyleItem(splashTheme, 'android:windowSplashScreenBackground', '@color/splashscreen_background', {
        'tools:targetApi': '31',
      })
    }
    return c
  })
  config = withAndroidColors(config, (c) => {
    let xml = c.modResults
    xml = AndroidConfig.Colors.assignColorValue(xml, { name: 'splashscreen_background', value: '#FCFBF9' })
    xml = AndroidConfig.Colors.assignColorValue(xml, { name: 'iconBackground', value: '#FCFBF9' })
    xml = AndroidConfig.Colors.assignColorValue(xml, { name: 'colorPrimary', value: '#2457D6' })
    c.modResults = xml
    return c
  })
  config = withAndroidColorsNight(config, (c) => {
    let xml = c.modResults
    xml = AndroidConfig.Colors.assignColorValue(xml, { name: 'splashscreen_background', value: '#0C0C0E' })
    xml = AndroidConfig.Colors.assignColorValue(xml, { name: 'iconBackground', value: '#0C0C0E' })
    xml = AndroidConfig.Colors.assignColorValue(xml, { name: 'colorPrimary', value: '#85ADFF' })
    c.modResults = xml
    return c
  })
  config = withDangerousMod(config, [
    'android',
    async (c) => {
      // Keep pre-Android 12 launches centered at a fixed size too. Expo's
      // default splash image can be an unbranded template at some densities.
      const drawable = path.join(c.modRequest.platformProjectRoot, 'app', 'src', 'main', 'res', 'drawable')
      fs.mkdirSync(drawable, { recursive: true })
      fs.writeFileSync(
        path.join(drawable, 'kivio_launch.xml'),
        `<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
  <item android:drawable="@color/splashscreen_background" />
  <item android:width="96dp" android:height="96dp" android:gravity="center" android:drawable="@mipmap/ic_launcher" />
</layer-list>
`,
      )
      const proguardPath = path.join(c.modRequest.platformProjectRoot, 'app', 'proguard-rules.pro')
      const currentProguard = fs.existsSync(proguardPath) ? fs.readFileSync(proguardPath, 'utf8') : ''
      if (!currentProguard.includes(KIVIO_PROGUARD_MARKER)) {
        fs.writeFileSync(proguardPath, currentProguard.trimEnd() + '\n' + KIVIO_PROGUARD_RULES)
      }
      return c
    },
  ])
  config = withAppBuildGradle(config, (c) => {
    const before = c.modResults.contents
    c.modResults.contents = before.replace(
      /(release \{[^{}]*?)signingConfig signingConfigs.debug/,
      '$1signingConfig null',
    )
    if (!/release \{[^{}]*?signingConfig null/.test(c.modResults.contents))
      throw new Error('Cannot verify unsigned release configuration')
    if (process.env.KIVIO_PHONE_BUILD === '1') {
      c.modResults.contents = c.modResults.contents.replace(
        'minSdkVersion rootProject.ext.minSdkVersion',
        'minSdkVersion 26',
      )
    }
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
if (System.getProperty("os.name").toLowerCase().contains("win")) {
    android.externalNativeBuild.cmake.buildStagingDirectory = new File(rootDir.toPath().root.toFile(), ".kcx")
    android.defaultConfig.externalNativeBuild.cmake.arguments.add("-DCMAKE_OBJECT_PATH_MAX=210")
}
`
    return c
  })
  return withAndroidManifest(config, (c) => {
    const app = c.modResults.manifest.application[0]
    app.$['android:allowBackup'] = 'false'
    app.$['android:fullBackupContent'] = 'false'
    app.$['android:usesCleartextTraffic'] = 'false'
    const mainActivity = app.activity?.find((a) => a.$?.['android:name'] === '.MainActivity')
    if (mainActivity) {
      mainActivity.$['android:resizeableActivity'] = 'true'
    }
    return c
  })
}
