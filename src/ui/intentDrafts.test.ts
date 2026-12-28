import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createIntentDrafts, createVoiceLaunch, appendShortcutText, shortcutReceiver, reuseShortcutDraft } from './intentDrafts'
import { parseQuickUrl } from './quickAccess'

const host = {
  key: 'host',
  environmentId: 'env',
  hostKeyId: 'key',
  status: 'online' as const,
  writable: true,
}
const page = { name: 'new' as const, hostId: 'host', projectId: 'project' }
const data = { action: 'new', draft: '  帮我检查公开代码中的 TODO 🌱\n不要写入  ' }

test('Apple actions are exactly the ten first-party destinations, never external shell commands', () => {
  const src = readFileSync('platform/apple/KivioIntents.swift', 'utf8')
  const choices = src
    .match(/enum KivioDestination:[^{]+\{\s*case ([^\n]+)/)?.[1]
    .split(',')
    .map((s) => s.trim())
  assert.equal(choices?.length, 10)
  const bridge = createIntentDrafts()
  for (const action of choices!) {
    assert.deepEqual(bridge.open({ action }), { quick: action })
    assert.equal(parseQuickUrl('kiviomobile://quick/' + action, false), action)
    assert.equal(bridge.open({ action: action + '?run=a' }), undefined)
    if (action !== 'new') assert.equal(bridge.open({ action, draft: 'hello' }), undefined)
  }
  assert.equal(parseQuickUrl('kiviomobile://quick/new?draft=hi', false), undefined)
  assert.equal((src.match(/\.requiresAuthentication/g) || []).length, 8)
  assert.match(src, /intent: TalkToKivio\(\)/)
})
test('an authenticated phone draft cannot be consumed by a paired project, even when it is the selected destination', () => {
  const actions = readFileSync('platform/apple/KivioIntents.swift', 'utf8')
  const draftIntent = actions.split('struct PrepareKivioPhoneDraft: AppIntent')[1]?.split('\n}')[0]
  assert.ok(draftIntent)
  assert.match(draftIntent, /openAppWhenRun: Bool \{ true \}/)
  assert.match(draftIntent, /\.requiresAuthentication/)
  assert.match(draftIntent, /KivioIntentInbox\.open\("device", text: text\)/)
  assert.match(actions, /intent: PrepareKivioPhoneDraft\(\)/)
  const inbox = readFileSync('modules/kivio-system/ios/KivioIntentInbox.swift', 'utf8')
  assert.match(inbox, /action == "new" \|\| action == "device"/)
  const bridge = createIntentDrafts()
  const route = bridge.open({ action: 'device', draft: data.draft })!
  const id = route.draftTicket!
  assert.deepEqual(route, { quick: 'new', draftTicket: id })
  assert.equal(bridge.pending(id), true)
  const saved = { hostId: host.key, projectId: page.projectId, environmentId: host.environmentId }
  const selected = shortcutReceiver([host], saved, page)
  assert.equal(selected, host)
  assert.equal(bridge.bind(id, selected!, page), false)
  assert.equal(bridge.bind(id, host, { name: 'new', hostId: host.key, setId: 'set-1' }), false)
  assert.equal(bridge.take(id, host, page), undefined)
  assert.equal(bridge.takeForDevice(id), data.draft.trim())
  assert.equal(bridge.takeForDevice(id), undefined)
})
test('a phone draft requires explicit, bounded text from the private bridge and expires', () => {
  let now = 1000
  const bridge = createIntentDrafts(() => now)
  assert.equal(parseQuickUrl('kiviomobile://quick/device', false), undefined)
  assert.equal(parseQuickUrl('kiviolocal://quick/device', true), undefined)
  assert.equal(bridge.open({ action: 'device' }), undefined)
  assert.equal(bridge.open({ action: 'device', draft: 'hi', send: true }), undefined)
  for (const draft of [' ', null, {}, 'a\0b', '🌱'.repeat(6001)])
    assert.equal(bridge.open({ action: 'device', draft }), undefined)
  const id = bridge.open({ action: 'device', draft: '🌱'.repeat(6000) })!.draftTicket!
  now += 300000
  assert.equal(bridge.takeForDevice(id), undefined)
})
test('private shortcut payload is consumed once and excluded from route snapshots', () => {
  const bridge = createIntentDrafts()
  const route = bridge.open(data)!
  assert.deepEqual(Object.keys(route).sort(), ['draftTicket', 'quick'])
  assert.ok(!JSON.stringify(route).includes('TODO'))
  assert.equal(bridge.bind(route.draftTicket!, host, page), true)
  assert.equal(bridge.bind(route.draftTicket!, host, page), false)
  assert.equal(bridge.take(route.draftTicket!, host, page), data.draft.trim())
  assert.equal(bridge.take(route.draftTicket!, host, page), undefined)
})
test('reject old or unbound input and do not retarget text when authorization or project changes', () => {
  let clock = 345000
  const bridge = createIntentDrafts(() => clock)
  const offer = () => bridge.open(data)!.draftTicket!
  const bound = () => {
    const id = offer()
    assert.equal(bridge.bind(id, host, page), true)
    return id
  }
  assert.equal(bridge.take(offer(), host, page), undefined)
  for (const other of [
    { writable: false },
    { status: 'revoked' as const },
    { status: 'offline' as const },
    { key: 'another' },
    { environmentId: 'another' },
    { hostKeyId: 'new key' },
  ]) {
    assert.equal(bridge.take(bound(), { ...host, ...other }, page), undefined)
  }
  for (const other of [{ projectId: 'other' }, { setId: 'project' }])
    assert.equal(bridge.take(bound(), host, other), undefined)
  assert.equal(bridge.bind(offer(), { ...host, status: 'login' }, page), false)
  assert.equal(bridge.bind(offer(), host, { ...page, hostId: 'other' }), false)
  assert.equal(bridge.bind(offer(), host, { ...page, setId: 'set' }), false)
  const old = bound()
  const fresh = bound()
  assert.equal(bridge.take(old, host, page), undefined)
  assert.equal(bridge.take(fresh, host, page), data.draft.trim())
  for (const delta of [-1, 300000]) {
    const id = bound()
    clock += delta
    assert.equal(bridge.take(id, host, page), undefined)
  }
  bridge.clear()
})
test('invalid input is refused, append keeps the earlier text and never truncates content', () => {
  const bridge = createIntentDrafts()
  for (const draft of ['  ', 'a'.repeat(12001), null, ['shell'], 'a\0b', {}])
    assert.equal(bridge.open({ action: 'new', draft }), undefined)
  assert.equal(appendShortcutText('旧草稿', '新任务'), '旧草稿\n\n新任务')
  assert.equal(appendShortcutText('   ', '新任务'), '新任务')
  assert.equal(appendShortcutText('a'.repeat(12000), 'x'), undefined)
})

test('an unpaired or reconnecting phone can keep the text and hand it to an explicitly chosen project later', () => {
  const draft = createIntentDrafts()
  const id = draft.open(data)!.draftTicket!
  assert.equal(draft.pending(id), true)
  const text = draft.takeForDevice(id)
  assert.equal(text, data.draft.trim())
  assert.equal(draft.pending(id), false)
  assert.equal(draft.takeForDevice(id), undefined)
  const explicit = draft.open({ action: 'new', draft: text })!.draftTicket!
  assert.equal(draft.bind(explicit, host, { name: 'new', hostId: host.key, setId: 'set-1' }), true)
  assert.equal(draft.pending(explicit), false)
  assert.equal(draft.takeForDevice(explicit), undefined)
  assert.equal(draft.take(explicit, host, { setId: 'set-1' }), text)
})
test('only a ready, writable, remembered destination gets text, unrelated machines never delay it', () => {
  const saved = { hostId: host.key, projectId: 'project', environmentId: host.environmentId }
  const other = { ...host, key: 'other', status: 'connecting' as const }
  assert.equal(shortcutReceiver([other, host], saved, page), host)
  assert.equal(shortcutReceiver([], saved, page), undefined)
  assert.equal(shortcutReceiver([host], undefined, page), undefined)
  assert.equal(shortcutReceiver([host], saved, { name: 'choose' }), undefined)
  assert.equal(shortcutReceiver([host], { ...saved, hostKeyId: 'different' }, page), undefined)
  assert.equal(shortcutReceiver([host], { ...saved, projectId: undefined }, { name: 'new', hostId: host.key }), undefined)
  assert.equal(shortcutReceiver([host], saved, { ...page, projectId: 'moved' }), undefined)
  for (const change of [
    { directoryReady: false },
    { status: 'offline' as const },
    { writable: false },
    { environmentId: 'different' },
  ]) {
    assert.equal(shortcutReceiver([{ ...host, ...change }], saved, page), undefined)
  }
})
test('reuse the mounted editor for incoming text only in the same project or set', () => {
  assert.equal(reuseShortcutDraft(page, { ...page, draftTicket: 1 }), true)
  assert.equal(reuseShortcutDraft(page, page), false)
  assert.equal(reuseShortcutDraft(page, { ...page, hostId: 'other', draftTicket: 1 }), false)
  assert.equal(reuseShortcutDraft(page, { ...page, projectId: 'other', draftTicket: 1 }), false)
  assert.equal(
    reuseShortcutDraft(page, { ...page, projectId: undefined, setId: 'project', draftTicket: 1 }),
    false,
  )
  assert.equal(reuseShortcutDraft(undefined, { ...page, draftTicket: 1 }), false)
})
test('voice activation is authenticated, fresh and impossible through a public URL or a draft', () => {
  let now = 1000
  const launch = createVoiceLaunch(() => now)
  assert.equal(parseQuickUrl('kiviomobile://quick/voice', false), undefined)
  assert.equal(createIntentDrafts().open({ action: 'voice' }), undefined)
  assert.equal(launch.open({ action: 'voice', draft: 'extra' }), undefined)
  const first = launch.open({ action: 'voice' })!.voiceTicket
  const second = launch.open({ action: 'voice' })!.voiceTicket
  assert.equal(launch.take(first), false)
  assert.equal(launch.take(second), true)
  assert.equal(launch.take(second), false)
  const late = launch.open({ action: 'voice' })!.voiceTicket
  now += 12000
  assert.equal(launch.take(late), false)
})

test('Apple local operations use only selected input and return text to the next Shortcuts step', () => {
  const actions = readFileSync('platform/apple/KivioIntents.swift', 'utf8')
  const tools = readFileSync('modules/kivio-system/ios/KivioDeviceTools.swift', 'utf8')
  const screen = readFileSync('src/ui/appleTools.ios.tsx', 'utf8')
  assert.equal((actions.match(/ReturnsValue<String>/g) || []).length, 3)
  assert.match(actions, /supportedContentTypes: \[\.image\]/)
  assert.match(actions, /KivioReadDocument/)
  assert.match(tools, /pdf\.allowsCopying/)
  assert.match(tools, /VNRecognizeTextRequest/)
  assert.match(tools, /\.resolvingSymlinksInPath\(\)/)
  assert.match(tools, /file.path.hasPrefix\(base.path \+ "\/"\)/)
  assert.match(tools, /#available\(iOS 26.0, \*\), modelState == "available"/)
  for (const name of ['summary', 'actions', 'rewrite', 'ask']) {
    assert.ok(
      tools.includes('case "' + name + '"') &&
        actions.includes('.' + name + ':') &&
        readFileSync('src/ui/appleTask.ts', 'utf8').includes("'" + name + "'"),
    )
  }
  assert.doesNotMatch(tools + actions, /URLSession|UIPasteboard|UIScreen\.main|PHAsset|https?:\/\//)
  assert.doesNotMatch(screen, /\.send\(|fetch\(|getStringAsync\(/)
})
