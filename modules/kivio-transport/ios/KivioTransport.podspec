Pod::Spec.new do |s|
  s.name = 'KivioTransport'
  s.version = '1.0.0'
  s.summary = 'Kivio authenticated host transport and private mobile storage'
  s.license = { :type => 'GPL-3.0-or-later' }
  s.author = 'Kivio'
  s.homepage = 'https://github.com/kivio-app/kivio-mobile'
  s.source = { :git => s.homepage + '.git' }
  s.static_framework = true
  s.platforms = { :ios => '16.4' }
  s.swift_version = '5.9'
  s.source_files = '**/*.swift'
  s.dependency 'ExpoModulesCore'
  s.frameworks = 'CryptoKit', 'Network', 'Security', 'UserNotifications'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES' }
end
