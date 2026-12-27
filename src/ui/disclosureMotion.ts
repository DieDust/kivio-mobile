/** Only an actual visibility change should start a height animation.
 * A cell's measured height can change as the inverted list repositions it. */
export type DisclosureLayout = 'measure' | 'fixed' | 'natural'

export function disclosureMotion(layout: DisclosureLayout, open: boolean, instant: boolean) {
  if (!open) {
    if (instant || layout === 'measure') return 'remove'
    return layout === 'natural' ? 'pin' : 'collapse'
  }
  if (layout === 'natural') return 'rest'
  if (instant) return 'reveal'
  return layout === 'measure' ? 'wait' : 'expand'
}
