import assert from 'node:assert/strict'
import test from 'node:test'
import { phoneCommand, phoneSuggestions } from './phoneShortcuts'

test('each phone suggestion opens the corresponding local workspace', () => {
  const entries = phoneSuggestions('/')
  assert.equal(entries.length, 8)
  assert.equal(phoneCommand('/技能'), 'skills')
  for (const { key } of entries) assert.equal(phoneCommand('/' + key), key)
  assert.equal(phoneCommand(' /Terminal '), 'linux')
  assert.equal(phoneCommand('/'), 'dock')
  assert.deepEqual(phoneSuggestions('/Sc'), [])
  assert.equal(phoneCommand('/screen'), 'background')
})

test('never interpret a file path, prefix, command with arguments or quoted text as an action', () => {
  for (const text of [
    '/etc/hosts',
    '/cli',
    '点击 /click',
    '/click payment',
    '/bot\nstart',
    '/toString',
    '/__proto__',
    'bot',
  ]) {
    assert.equal(phoneCommand(text), undefined)
  }
  assert.deepEqual(phoneSuggestions('https://kivio.app/'), [])
})
