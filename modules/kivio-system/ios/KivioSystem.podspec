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
  s.frameworks = 'Speech', 'AVFoundation', 'ActivityKit', 'WidgetKit', 'SwiftUI'
  s.source_files = '*.swift'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES' }
end
