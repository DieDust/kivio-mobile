import test from 'node:test'
import assert from 'node:assert/strict'
import { clockSetting, nextOccurrence, scheduleRefresh, type PhoneSchedule } from './scheduleTime'
test('time text accepts a single digit without accepting missing or invalid fields', () => {
  assert.equal(clockSetting('0', '0'), '00:00')
  assert.equal(clockSetting('9', '08'), '09:08')
  assert.equal(clockSetting('23', '59'), '23:59')
  for (const [h, m] of [
    ['24', '05'],
    ['5', '60'],
    ['', '1'],
    ['3', ''],
    ['A', '9'],
    ['111', '0'],
  ])
    assert.equal(clockSetting(h, m), undefined)
})
test('preview chooses the next local morning and skips weekends', () => {
  const friday = new Date(2026, 8, 4, 8, 0).getTime()
  assert.equal(nextOccurrence('08:00', 'once', friday), new Date(2026, 8, 5, 8, 0).getTime())
  assert.equal(nextOccurrence('08:00', 'daily', friday - 1), friday)
  assert.equal(nextOccurrence('08:00', 'weekdays', friday), new Date(2026, 8, 7, 8, 0).getTime())
})
test('list has no idle polling and refreshes after a timer becomes due', () => {
  const entry: PhoneSchedule = {
    id: 'x',
    kind: 'status',
    repeat: 'once',
    enabled: true,
    time: '08:00',
    nextAt: 5000,
    prompt: '',
  }
  assert.equal(scheduleRefresh([], 1), undefined)
  assert.equal(scheduleRefresh([{ ...entry, enabled: false }], 3000), undefined)
  assert.equal(scheduleRefresh([entry], 1200), 4150)
  assert.equal(scheduleRefresh([entry], 5000), 3500)
  assert.equal(scheduleRefresh([entry], 99_999), 30_000)
  assert.equal(scheduleRefresh([{ ...entry, status: 'running', enabled: false }], 500), 1200)
})
