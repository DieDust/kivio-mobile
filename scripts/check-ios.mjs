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
  'NSLocalNetworkUsageDescription',
  'NSSupportsLiveActivities',
])
  assert.ok(app[key], key)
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
const phase = widget.buildPhases.map((p) => objects.PBXSourcesBuildPhase[p.value]).find(Boolean)
assert.equal(phase.files.length, 2)
for (const entry of phase.files)
  assert.ok(
    fs.existsSync(
      'ios/' + objects.PBXFileReference[objects.PBXBuildFile[entry.value].fileRef].path.replaceAll('"', ''),
    ),
  )
console.log('PASS Kivio app + WidgetKit target, Live Activities, group and permissions')
