Pod::Spec.new do |s|
  s.name = 'KivioSystem'
  s.version = '1.0.0'
  s.summary = 'Kivio on-device dictation, widgets and activities'
  s.homepage = 'https://github.com/kivio-app/kivio-mobile'
  s.source = { git: s.homepage + '.git' }
  s.author = 'Kivio'
  s.license = 'GPL-3.0-or-later'
  s.platform = :ios, '16.4'
  s.swift_version = '5.9'
  s.static_framework = true
  s.dependency 'ExpoModulesCore'
  s.frameworks = 'Speech', 'AVFoundation', 'ActivityKit', 'WidgetKit', 'SwiftUI', 'Vision', 'ImageIO', 'PDFKit', 'EventKit', 'EventKitUI', 'MessageUI', 'Security'
  s.source_files = '*.swift'
  archive = 'Generated/KivioPhoneAgent.xcframework'
  required = ENV['KIVIO_IOS_AGENT'] == 'required'
  ready = File.file?(File.join(__dir__, archive, 'Info.plist'))
  raise 'Missing iOS agent. Run bash scripts/build-ios-agent.sh before pod install.' if required && !ready
  if ENV['KIVIO_IOS_AGENT'] != 'off' && ready
    s.vendored_frameworks = archive
    s.libraries = 'c++', 'z', 'resolv'
    s.frameworks = 'Speech', 'AVFoundation', 'ActivityKit', 'WidgetKit', 'SwiftUI', 'Vision', 'ImageIO', 'PDFKit', 'EventKit', 'EventKitUI', 'MessageUI', 'Security', 'SystemConfiguration'
  end
  flags = { 'DEFINES_MODULE' => 'YES' }
  flags['SWIFT_ACTIVE_COMPILATION_CONDITIONS'] = '$(inherited) KIVIO_REQUIRE_APPLE_AGENT' if required
  s.pod_target_xcconfig = flags
end
