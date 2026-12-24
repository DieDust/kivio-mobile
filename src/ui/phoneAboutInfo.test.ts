import assert from 'node:assert/strict'
import test from 'node:test'
import catalog from '../../modules/kivio-agent/android/src/main/resources/kivio-efforts.json'
import { bundledEfforts, installedBuild, mobileLicense, mobileReleases, modelLibrary } from './phoneAboutInfo'

test('About reads installed Android build numbers without rounding or inventing a version', () => {
  assert.deepEqual(installedBuild('1.0.12 · 103'), { version: '1.0.12', build: '103' })
  assert.deepEqual(installedBuild(' 3.0.0-beta.2 · 9007199254740993 '),
    { version: '3.0.0-beta.2', build: '9007199254740993' })
  assert.deepEqual(installedBuild(' · 41'), { version: undefined, build: '41' })
  for (const label of [undefined, '', 'Kivio Android', '1.0.12 · -1', 'unknown · 3'])
    assert.equal(installedBuild(label), undefined)
})

test('mobile release and model links refer to separate projects and the installed snapshot', () => {
  const metadata = bundledEfforts()
  assert.equal(metadata.version, catalog.version)
  assert.ok(metadata.models > 0)
  assert.equal(metadata.models, new Set(catalog.groups.flatMap(group => group.models)).size)
  assert.equal(mobileReleases, 'https://github.com/kivio-app/kivio-mobile/releases')
  assert.equal(mobileLicense, 'https://github.com/kivio-app/kivio-mobile/blob/main/LICENSE')
  assert.equal(modelLibrary, 'https://github.com/kivio-app/kivio-models')
})
