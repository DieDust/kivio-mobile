let segmenter: Intl.Segmenter | undefined

export function graphemeBoundaries(text: string) {
  if (typeof Intl !== 'undefined' && typeof Intl.Segmenter === 'function') {
    const parts = (segmenter ??= new Intl.Segmenter(undefined, { granularity: 'grapheme' })).segment(text)
    return [...Array.from(parts, (p) => p.index), text.length]
  }
  // Hermes builds without Segmenter still need whole code points, skin tones,
  // combining marks and joined emoji when stepping over mixed-language text.
  const stops: number[] = []
  let i = 0,
    prev = '',
    regional = 0
  for (const ch of text) {
    const cp = ch.codePointAt(0)!
    const flag = cp >= 0x1f1e6 && cp <= 0x1f1ff
    const extender =
      cp === 0x200d ||
      prev === '\u200d' ||
      (cp >= 0x1f3fb && cp <= 0x1f3ff) ||
      /[\u0300-\u036f\u20d0-\u20ff\ufe00-\ufe0f]/.test(ch) ||
      (flag && regional % 2 === 1) ||
      (prev === '\r' && ch === '\n')
    if (!i || !extender) stops.push(i)
    regional = flag ? regional + 1 : 0
    i += ch.length
    prev = ch
  }
  stops.push(i)
  return stops
}
