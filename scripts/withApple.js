const fs = require('node:fs')
const path = require('node:path')
const { withAppDelegate, withDangerousMod, withXcodeProject } = require('expo/config-plugins')
const plist = require('@expo/plist').default
const name = 'KivioWidgets'
module.exports = (config) => {
  const group = config.ios.infoPlist.KivioAppGroup
  const bundle = config.ios.bundleIdentifier + '.widget'
  const version = config.version
  const build = config.ios.buildNumber
  withAppDelegate(config, (c) => {
    const src = c.modResults.contents
    if (src.includes('func showKivioCommands(')) return c
    const anchor = 'var window: UIWindow?'
    if (!src.includes(anchor)) throw new Error('AppDelegate template changed')
    c.modResults.contents =
      'import UIKit\n' +
      src.replace(
        anchor,
        anchor +
          `

  override var keyCommands: [UIKeyCommand]? {
    (super.keyCommands ?? []) + [
      UIKeyCommand(
        title: "Quick Switcher",
        action: #selector(showKivioCommands(_:)),
        input: "k",
        modifierFlags: .command
      )
    ]
  }

  @objc private func showKivioCommands(_ sender: UIKeyCommand) {
    NotificationCenter.default.post(name: .init("KivioCommandPalette"), object: nil)
  }`,
      )
    return c
  })
  withDangerousMod(config, [
    'ios',
    async (c) => {
      const { projectRoot, platformProjectRoot } = c.modRequest
      const dest = path.join(platformProjectRoot, name)
      fs.mkdirSync(dest, { recursive: true })
      for (const file of [
        'platform/apple/KivioWidgets.swift',
        'modules/kivio-system/ios/KivioActivity.swift',
      ]) {
        fs.copyFileSync(path.join(projectRoot, file), path.join(dest, path.basename(file)))
      }
      fs.writeFileSync(
        path.join(dest, name + '-Info.plist'),
        plist.build({
          CFBundleDisplayName: 'Kivio',
          CFBundleExecutable: '$(EXECUTABLE_NAME)',
          CFBundleIdentifier: '$(PRODUCT_BUNDLE_IDENTIFIER)',
          CFBundleName: '$(PRODUCT_NAME)',
          CFBundlePackageType: 'XPC!',
          CFBundleInfoDictionaryVersion: '6.0',
          CFBundleDevelopmentRegion: '$(DEVELOPMENT_LANGUAGE)',
          CFBundleShortVersionString: version,
          CFBundleVersion: build,
          KivioAppGroup: group,
          NSExtension: { NSExtensionPointIdentifier: 'com.apple.widgetkit-extension' },
        }),
      )
      fs.writeFileSync(
        path.join(dest, name + '.entitlements'),
        plist.build({ 'com.apple.security.application-groups': [group] }),
      )
      return c
    },
  ])
  return withXcodeProject(config, (c) => {
    const project = c.modResults
    const objects = project.hash.project.objects
    const existing = Object.values(objects.PBXNativeTarget).find(
      (item) => item?.name?.replace(/"/g, '') === name,
    )
    if (!existing) {
      objects.PBXTargetDependency ??= {}
      objects.PBXContainerItemProxy ??= {}
      const target = project.addTarget(name, 'app_extension', name, bundle)
      const key = target.uuid
      project.addBuildPhase(
        [name + '/KivioActivity.swift', name + '/KivioWidgets.swift'],
        'PBXSourcesBuildPhase',
        'Sources',
        key,
      )
      project.addBuildPhase([], 'PBXFrameworksBuildPhase', 'Frameworks', key)
      project.addBuildPhase([], 'PBXResourcesBuildPhase', 'Resources', key)
      const main = objects.PBXGroup[project.getFirstProject().firstProject.mainGroup]
      for (const [value, file] of Object.entries(objects.PBXFileReference)) {
        if (file?.path?.replace(/"/g, '').startsWith(name + '/'))
          main.children.push({ value, comment: file.name.replace(/"/g, '') })
      }
    }
    const target = Object.values(objects.PBXNativeTarget).find(
      (item) => item?.name?.replace(/"/g, '') === name,
    )
    for (const file of Object.values(objects.PBXFileReference)) {
      if (file?.isa !== 'PBXFileReference') continue
      for (const key of Object.keys(file)) {
        if (file[key] === undefined || file[key] === 'undefined') delete file[key]
      }
    }
    for (const entry of objects.XCConfigurationList[target.buildConfigurationList].buildConfigurations) {
      const settings = objects.XCBuildConfiguration[entry.value].buildSettings
      Object.assign(settings, {
        PRODUCT_BUNDLE_IDENTIFIER: bundle,
        SWIFT_VERSION: '5.0',
        IPHONEOS_DEPLOYMENT_TARGET: '16.4',
        TARGETED_DEVICE_FAMILY: '"1,2"',
        CODE_SIGN_ENTITLEMENTS: name + '/' + name + '.entitlements',
        SKIP_INSTALL: 'YES',
        LD_RUNPATH_SEARCH_PATHS:
          '"$(inherited) @executable_path/Frameworks @executable_path/../../Frameworks"',
        APPLICATION_EXTENSION_API_ONLY: 'YES',
        CURRENT_PROJECT_VERSION: build,
        MARKETING_VERSION: version,
        GENERATE_INFOPLIST_FILE: 'NO',
        CODE_SIGN_STYLE: 'Automatic',
      })
    }
    return c
  })
}
