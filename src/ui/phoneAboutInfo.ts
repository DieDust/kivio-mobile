import catalog from '../../modules/kivio-agent/android/src/main/resources/kivio-efforts.json'

export const mobileProject = 'https://github.com/kivio-app/kivio-mobile'
export const mobileReleases = mobileProject + '/releases'
export const mobileLicense = mobileProject + '/blob/main/LICENSE'
export const modelLibrary = 'https://github.com/kivio-app/kivio-models'

// PhoneHost obtains both values from PackageManager for the installed APK.
// Keep the long version code as text, independent of JS number precision.
export function installedBuild(label?: string) {
  const match = label?.trim().match(/^(\d+(?:\.\d+){1,3}(?:[-+][a-z0-9.+_-]+)?)?\s*·\s*([1-9]\d{0,18})$/i)
  return match ? { version: match[1], build: match[2] } : undefined
}

// This snapshot only describes reasoning levels. It does not list the
// models installed on the device or the live catalog of any provider.
export function bundledEfforts() {
  const ids = new Set(catalog.groups.flatMap(group => group.models))
  return { version: catalog.version, models: ids.size }
}
