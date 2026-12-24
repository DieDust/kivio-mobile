import assert from 'node:assert/strict'
import test from 'node:test'
import type { Turn } from '../../modules/kivio-agent'
import { citedReply, referenceText } from './phoneCitedReply'

const first = 'https://example.org/release'
const second = 'https://example.net/details'
const turn: Turn = {
  prompt: 'What changed?',
  citations: [
    { url: first, title: 'Release', kind: 'body' },
    { url: second, title: 'Details', kind: 'snippet' },
  ],
}

test('only tool-backed positions become interactive, including around a visual card', () => {
  const intro = '🚀 [1] \u2063 ' + first
  const tail = second + ' and ' + first
  const cited = citedReply(intro, tail, turn)
  assert.ok(cited && cited.suffix)
  const render = (text: string) => referenceText(text, cited.references, source => '<' + source.url + '>')
  assert.deepEqual(render(cited.body), ['🚀 [1] \u2063 ', '<' + first + '>', ''])
  assert.deepEqual(render(cited.suffix), ['', '<' + second + '>', ' and ', '<' + first + '>', ''])
  assert.equal(render('[1]'), '[1]')
  assert.equal(cited.sources.length, 2)
})

test('plain links and code keep normal markdown behavior', () => {
  const prose = '[elsewhere](https://unrelated.org) `' + first + '`'
  const cited = citedReply(prose + '\n\n' + first, undefined, turn)
  assert.ok(cited)
  assert.equal(cited.body.split('\n\n')[0], prose)
  assert.equal(cited.suffix, undefined)
  assert.equal(citedReply(first, undefined, { prompt: 'No tools' }), undefined)
  assert.equal(referenceText('[2]', undefined, () => 'link'), '[2]')
})

test('a visual-only introduction does not move the suffix above the card', () => {
  const cited = citedReply('', first, turn)
  assert.ok(cited && cited.suffix)
  assert.equal(cited.body, '')
  assert.deepEqual(referenceText(cited.suffix, cited.references, source => source.url), ['', first, ''])
})

test('existing invisible characters cannot absorb a footnote or inflate each occurrence', () => {
  const intro = 'See \u2063' + first
  const cited = citedReply(intro, undefined, turn)
  assert.ok(cited)
  assert.deepEqual(referenceText(cited.body, cited.references, source => source.url), ['See \u2063', first, ''])
  const many = '\u2063'.repeat(1024) + '\n' + Array(100).fill(first).join(' ')
  const large = citedReply(many, undefined, turn)
  assert.ok(large && large.body.length <= many.length)
  assert.equal(large.references?.marker.length, 1)
})

test('ambiguous delimiters preserve both original sections and trusted source list', () => {
  for (const separator of ['\u2064\u2063\u2064', '\u2063\u2062\u2061\u2060\u200b']) {
    const intro = 'Original ' + separator + ' [1]'
    const cited = citedReply(intro, second, turn)
    assert.ok(cited)
    assert.equal(cited.body, intro)
    assert.equal(cited.suffix, second)
    assert.equal(cited.references, undefined)
    assert.equal(cited.sources.length, 2)
  }
})
