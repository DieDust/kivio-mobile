const fs = require('node:fs')
const path = require('node:path')
const {
  IOSConfig,
  withAppDelegate,
  withDangerousMod,
  withEntitlementsPlist,
  withInfoPlist,
  withXcodeProject,
} = require('expo/config-plugins')
const plist = require('@expo/plist').default
const name = 'KivioWidgets'
module.exports = (config) => {
  const group = config.ios.infoPlist.KivioAppGroup
  const bundle = config.ios.bundleIdentifier + '.widget'
  const version = config.version
  const build = config.ios.buildNumber
  // Prebuild merges existing native files. A subsequent local build without
  // push must drop the old entitlement and the corresponding runtime flag.
  if (!config.ios.infoPlist.KivioAPNsEnvironment) {
    config = withInfoPlist(config, (c) => {
      delete c.modResults.KivioAPNsEnvironment
      return c
    })
    config = withEntitlementsPlist(config, (c) => {
      delete c.modResults['aps-environment']
      return c
    })
  }
  config = withAppDelegate(config, (c) => {
    const src = c.modResults.contents
    const shortcutBlock = `  private func kivioKeyCommand(
    _ input: String,
    modifiers: UIKeyModifierFlags,
    action: String,
    title: String? = nil,
    priority: Bool = false
  ) -> UIKeyCommand {
    let cmd = UIKeyCommand(
      title: title ?? "",
      action: #selector(handleKivioShortcut(_:)),
      input: input,
      modifierFlags: modifiers,
      propertyList: action,
      discoverabilityTitle: title
    )
    if priority { cmd.wantsPriorityOverSystemBehavior = true }
    return cmd
  }

  override var keyCommands: [UIKeyCommand]? {
    (super.keyCommands ?? []) + [
      kivioKeyCommand("k", modifiers: .command, action: "commandPalette", title: "Quick Switcher", priority: true),
      kivioKeyCommand("n", modifiers: .command, action: "newConversation", title: "New Conversation"),
      kivioKeyCommand("\\\\", modifiers: .command, action: "toggleSidebar", title: "Toggle Sidebar"),
      kivioKeyCommand("\\r", modifiers: .command, action: "submit", title: "Send Message", priority: true),
      kivioKeyCommand(UIKeyCommand.inputEscape, modifiers: [], action: "escape", priority: true),
      kivioKeyCommand("1", modifiers: .command, action: "tab:Home", title: "Chats"),
      kivioKeyCommand("2", modifiers: .command, action: "tab:Workspace", title: "Projects"),
      kivioKeyCommand("3", modifiers: .command, action: "tab:Bots", title: "Bots"),
      kivioKeyCommand("4", modifiers: .command, action: "tab:Tasks", title: "Tasks"),
      kivioKeyCommand("5", modifiers: .command, action: "tab:Settings", title: "Settings"),
    ]
  }

  @objc private func handleKivioShortcut(_ sender: UIKeyCommand) {
    guard let action = sender.propertyList as? String else { return }
    NotificationCenter.default.post(
      name: .init("KivioShortcut"),
      object: nil,
      userInfo: ["action": action]
    )
  }`
    if (src.includes(shortcutBlock)) return c
    const current = /  private func kivioKeyCommand\([\s\S]*?@objc private func handleKivioShortcut\(_ sender: UIKeyCommand\) \{[\s\S]*?\n  \}/
    const legacy = /  override var keyCommands: \[UIKeyCommand\]\? \{[\s\S]*?@objc private func showKivioCommands\(_ sender: UIKeyCommand\) \{[\s\S]*?\n  \}/
    const header = src.includes('import UIKit') ? '' : 'import UIKit\n'
    if (current.test(src)) {
      c.modResults.contents = header + src.replace(current, shortcutBlock)
      return c
    }
    if (legacy.test(src)) {
      c.modResults.contents = header + src.replace(legacy, shortcutBlock)
      return c
    }
    const anchor = 'var window: UIWindow?'
    if (!src.includes(anchor)) throw new Error('AppDelegate template changed')
    c.modResults.contents = header + src.replace(anchor, anchor + '\n\n' + shortcutBlock)
    return c
  })
  config = withDangerousMod(config, [
    'ios',
    async (c) => {
      const { projectRoot, platformProjectRoot } = c.modRequest
      const dest = path.join(platformProjectRoot, name)
      const app = c.modRequest.projectName
      if (!app) throw new Error('Cannot locate iOS app target')
      fs.copyFileSync(
        path.join(projectRoot, 'platform/apple/KivioIntents.swift'),
        path.join(platformProjectRoot, app, 'KivioIntents.swift'),
      )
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
    const app = c.modRequest.projectName
    const filename = app + '/KivioIntents.swift'
    if (!project.hasFile(filename)) {
      IOSConfig.XcodeUtils.addBuildSourceFileToGroup({
        filepath: filename,
        groupName: app,
        project,
        targetUuid: project.getFirstTarget().uuid,
      })
    }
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
