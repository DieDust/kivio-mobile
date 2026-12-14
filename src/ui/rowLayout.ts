export type DirectoryKind = 'attention' | 'recent'

// Reserve a minimum title column plus the trailing label. The inline slot
// fits a short time more readily than a translated action. The caller passes
// the pane's usable text width after deducting the avatar and device target.
export function rowLayout(
  directory: DirectoryKind | undefined,
  textWidth: number,
  fontScale: number,
  narrowWithDevice: boolean,
  full: boolean,
) {
  const expanded = full || fontScale > 1.25
  const stacked =
    expanded ||
    (directory ? textWidth / fontScale < (directory === 'attention' ? 232 : 190) : narrowWithDevice)
  const bounded = !!directory && !full
  return {
    stacked,
    actionFirst: stacked && directory === 'attention',
    bounded,
    unlimited: expanded && !bounded,
    compactPreview: stacked && bounded,
  }
}
