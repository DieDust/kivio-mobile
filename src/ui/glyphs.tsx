import { forwardRef, type ReactNode } from 'react'
import type { LucideProps } from 'lucide-react-native'
import Svg, { Circle, Path, Rect } from 'react-native-svg'
import { momo } from '../generated/momo'
import type { TabName } from './flow'

// Match the existing icon API so routes, empty states and command results
// use the same artwork. A selected tab supplies the ink for the cutouts.
type Ink = NonNullable<LucideProps['color']>
type GlyphProps = LucideProps & { cutout?: Ink }

function glyph(
  name: string,
  draw: (ink: Ink, cutout: Ink | undefined) => ReactNode,
  { origin, grid } = { origin: 0, grid: 24 },
) {
  const Icon = forwardRef<Svg, GlyphProps>(function Glyph(
    { size = 24, color = 'currentColor', strokeWidth = 1.8, cutout, ...props },
    ref,
  ) {
    return (
      <Svg
        ref={ref}
        width={size}
        height={size}
        viewBox={`${origin} ${origin} ${grid} ${grid}`}
        stroke={color}
        strokeWidth={(Number(strokeWidth) * grid) / 24}
        strokeLinecap="round"
        strokeLinejoin="round"
        fill={cutout ? color : 'none'}
        accessible={false}
        {...props}
      >
        {draw(color ?? 'currentColor', cutout)}
      </Svg>
    )
  })
  Icon.displayName = name
  return Icon
}

// A softly rounded roof and a doorway that stays open in the filled state.
const HomeGlyph = glyph('HomeGlyph', (ink, cutout) => (
  <>
    <Path d="M3.15 11.12c0-1.55.36-2.28 1.57-3.27l5.15-4.16C10.65 3.06 11.27 2.75 12 2.75s1.35.31 2.13.94l5.15 4.16c1.21.99 1.57 1.72 1.57 3.27v6.19c0 2.74-1.2 3.94-3.94 3.94H7.09c-2.74 0-3.94-1.2-3.94-3.94Z" />
    <Path d="M9 20.85v-5.1a3 3 0 0 1 6 0v5.1" stroke={cutout ?? ink} fill="none" />
  </>
))

// The same silhouette and eyes as the default desktop Momo avatar. Scale
// the outline back to the 24-unit tab grid, including at small metadata sizes.
const mascot = momo.seahorse
export const BotGlyph = glyph(
  'BotGlyph',
  (ink, cutout) => (
    <>
      <Path d={mascot.bodyD} />
      {mascot.eyes.map((d) => (
        <Path key={d} d={d} stroke="none" fill={cutout ?? ink} />
      ))}
    </>
  ),
  { origin: 16, grid: 208 },
)

// Kivio desktop src/settings/NavIcons.tsx · ExtensionsIcon and TasksIcon.
const WorkspaceGlyph = glyph('WorkspaceGlyph', () => (
  <>
    <Rect x={3.5} y={3.5} width={7} height={7} rx={2} />
    <Rect x={3.5} y={13.5} width={7} height={7} rx={2} />
    <Rect x={13.5} y={13.5} width={7} height={7} rx={2} />
    <Path d="M17 2.75 L21.25 7 L17 11.25 L12.75 7 Z" />
  </>
))

const TasksGlyph = glyph('TasksGlyph', (ink, cutout) => (
  <>
    {cutout ? <Circle cx={12} cy={12} r={8.75} /> : <Path d="M15.85 4.7 A8.25 8.25 0 1 0 20.2 11.15" />}
    <Path
      d="M8.75 11.75 L11.5 14.5 L20 6"
      transform={cutout ? 'translate(.15 3.1) scale(.82)' : undefined}
      fill="none"
      stroke={cutout ?? ink}
      strokeWidth={cutout ? 2.65 : 2}
    />
  </>
))

export const navigationGlyphs = {
  Home: HomeGlyph,
  Bots: BotGlyph,
  Workspace: WorkspaceGlyph,
  Tasks: TasksGlyph,
} satisfies Record<TabName, typeof HomeGlyph>

// Match the sign-in buttons in Kivio Desktop · settings/remote/KivioLinkSignIn.tsx.
export const GoogleMark = glyph('GoogleMark', (ink) => (
  <Path
    fill={ink}
    stroke="none"
    d="M21.35 11.1H12v2.98h5.36c-.24 1.38-1.02 2.55-2.19 3.33v2.77h3.55c2.08-1.91 3.28-4.73 3.28-8.1 0-.65-.06-1.32-.19-1.98zM12 22c2.97 0 5.46-.98 7.28-2.66l-3.55-2.77c-.98.66-2.24 1.06-3.73 1.06-2.87 0-5.3-1.94-6.17-4.54H2.18v2.85A9.996 9.996 0 0 0 12 22zm-6.17-8.91A6.01 6.01 0 0 1 5.51 11c0-.69.12-1.36.32-1.99V6.16H2.18A9.996 9.996 0 0 0 1 11c0 1.61.39 3.14 1.18 4.49l3.65-2.4zM12 4.98c1.62 0 3.07.56 4.21 1.65l3.15-3.15C17.45 1.69 14.97.6 12 .6 7.7.6 3.98 3.07 2.18 6.66l3.65 2.85C6.7 6.91 9.13 4.98 12 4.98z"
  />
))
export const GitHubMark = glyph('GitHubMark', (ink) => (
  <Path
    fill={ink}
    stroke="none"
    d="M12 .5A11.5 11.5 0 0 0 .5 12.3c0 5.22 3.29 9.64 7.86 11.2.58.11.79-.26.79-.57v-2.02c-3.2.71-3.88-1.58-3.88-1.58-.52-1.36-1.28-1.72-1.28-1.72-1.05-.73.08-.72.08-.72 1.16.08 1.77 1.22 1.77 1.22 1.03 1.81 2.7 1.29 3.36.98.1-.76.4-1.29.73-1.59-2.56-.3-5.25-1.31-5.25-5.84 0-1.29.45-2.34 1.19-3.17-.12-.3-.52-1.51.11-3.15 0 0 .97-.32 3.18 1.21a10.8 10.8 0 0 1 5.8 0c2.2-1.53 3.17-1.21 3.17-1.21.63 1.64.23 2.85.11 3.15.74.83 1.19 1.88 1.19 3.17 0 4.54-2.7 5.54-5.27 5.83.41.37.78 1.09.78 2.2v3.26c0 .31.21.68.8.57A11.52 11.52 0 0 0 23.5 12.3 11.5 11.5 0 0 0 12 .5z"
  />
))
