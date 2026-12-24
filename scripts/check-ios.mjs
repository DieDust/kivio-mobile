import fs from 'node:fs'
import xcode from 'xcode'
import plistModule from '@expo/plist'
import assert from 'node:assert/strict'
const plist = plistModule.default ?? plistModule
const read = (file) => plist.parse(fs.readFileSync('ios/' + file, 'utf8'))
const app = read('Kivio/Info.plist'),
  extension = read('KivioWidgets/KivioWidgets-Info.plist')
const { default: config } = await import('../app.config.js')
for (const info of [app, extension]) {
  assert.equal(info.CFBundleVersion, String(config.android.versionCode))
  assert.equal(info.CFBundleShortVersionString, config.version)
}
const signed = read('Kivio/Kivio.entitlements')
assert.equal(signed['aps-environment'], process.env.KIVIO_APNS_ENVIRONMENT || undefined)
assert.equal(app.KivioAPNsEnvironment, signed['aps-environment'])
assert.equal(app.KivioAppGroup, extension.KivioAppGroup)
for (const e of [signed, read('KivioWidgets/KivioWidgets.entitlements')])
  assert.deepEqual(e['com.apple.security.application-groups'], [app.KivioAppGroup])
for (const key of [
  'NSCameraUsageDescription',
  'NSMicrophoneUsageDescription',
  'NSPhotoLibraryUsageDescription',
  'NSSpeechRecognitionUsageDescription',
  'NSRemindersFullAccessUsageDescription',
  'NSLocalNetworkUsageDescription',
  'NSSupportsLiveActivities',
])
  assert.ok(app[key], key)
assert.equal(app.KivioReturnScheme, config.scheme)
assert.ok(app.CFBundleURLTypes.some(x => x.CFBundleURLSchemes.includes(config.scheme)))
const file = 'ios/Kivio.xcodeproj/project.pbxproj'
assert.doesNotMatch(fs.readFileSync(file, 'utf8'), /= undefined;/)
const project = xcode.project(file).parseSync()
const objects = project.hash.project.objects
const targets = Object.values(objects.PBXNativeTarget).filter((t) => t.isa)
assert.equal(targets.length, 2)
const appTarget = project.getFirstTarget().firstTarget
const widget = objects.PBXNativeTarget[objects.PBXTargetDependency[appTarget.dependencies[0].value].target]
assert.equal(widget.name.replaceAll('"', ''), 'KivioWidgets')
assert.ok(
  appTarget.buildPhases.some((p) =>
    objects.PBXCopyFilesBuildPhase[p.value]?.files.some(
      (f) => objects.PBXBuildFile[f.value].fileRef === widget.productReference,
    ),
  ),
)
for (const [target, bundle] of [
  [appTarget, config.ios.bundleIdentifier],
  [widget, config.ios.bundleIdentifier + '.widget'],
]) {
  const settings = objects.XCConfigurationList[target.buildConfigurationList].buildConfigurations
  assert.ok(settings.length > 0)
  for (const entry of settings) {
    const build = objects.XCBuildConfiguration[entry.value].buildSettings
    assert.equal(build.PRODUCT_BUNDLE_IDENTIFIER.replaceAll('"', ''), bundle)
    assert.ok(fs.existsSync('ios/' + build.CODE_SIGN_ENTITLEMENTS.replaceAll('"', '')))
  }
}
const phase = widget.buildPhases.map((p) => objects.PBXSourcesBuildPhase[p.value]).find(Boolean)
assert.equal(phase.files.length, 2)
for (const entry of phase.files)
  assert.ok(
    fs.existsSync(
      'ios/' + objects.PBXFileReference[objects.PBXBuildFile[entry.value].fileRef].path.replaceAll('"', ''),
    ),
  )
const sourcesOf = (target) =>
  target.buildPhases
    .map((p) => objects.PBXSourcesBuildPhase[p.value])
    .filter(Boolean)
    .flatMap((phase) =>
      phase.files.map((entry) =>
        objects.PBXFileReference[objects.PBXBuildFile[entry.value].fileRef].path.replaceAll('"', ''),
      ),
    )
assert.equal(sourcesOf(appTarget).filter((name) => name.endsWith('/KivioIntents.swift')).length, 1)
assert.equal(
  sourcesOf(widget).some((name) => name.endsWith('/KivioIntents.swift')),
  false,
)
assert.equal(
  fs.readFileSync('ios/Kivio/KivioIntents.swift', 'utf8'),
  fs.readFileSync('platform/apple/KivioIntents.swift', 'utf8'),
)
console.log('PASS Kivio app + App Intents, WidgetKit target, Live Activities, group and permissions')
