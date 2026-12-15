import { forwardRef, type ReactNode } from 'react'
import type { LucideProps } from 'lucide-react-native'
import Svg, { Circle, Path, Rect } from 'react-native-svg'
import type { TabName } from './flow'

// Unified 24x24 geometric icon family (1.75px stroke) so navigation chrome,
// metadata badges and empty states share identical optical weight and fill balance.
type Ink = NonNullable<LucideProps['color']>
type GlyphProps = LucideProps & { cutout?: Ink }

function glyph(
  name: string,
  draw: (ink: Ink, cutout: Ink | undefined) => ReactNode,
  { origin, grid } = { origin: 0, grid: 24 },
) {
  const Icon = forwardRef<Svg, GlyphProps>(function Glyph(
    { size = 24, color = 'currentColor', strokeWidth = 1.75, cutout, ...props },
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

// Primary "对话 / Triage" speech bubble — clean rounded geometry at every scale.
const HomeGlyph = glyph('HomeGlyph', (ink, cutout) => (
  <>
    <Path d="M20.25 14.25a2.75 2.75 0 0 1-2.75 2.75H8.1l-4.35 3.5V6.5A2.75 2.75 0 0 1 6.5 3.75h11a2.75 2.75 0 0 1 2.75 2.75z" />
    {cutout && (
      <Path
        d="M8.5 9.5h7M8.5 13h4.5"
        stroke={cutout}
        fill="none"
        strokeWidth={1.85}
      />
    )}
  </>
))

// Geometric Bot face & antenna on the 24-unit grid (never blurs at 13–14px metadata sizes).
export const BotGlyph = glyph('BotGlyph', (ink, cutout) => (
  <>
    <Path d="M12 3.5v3" fill="none" />
    <Rect x={3.5} y={6.5} width={17} height={13} rx={4.5} />
    <Circle cx={9.25} cy={13} r={1.2} stroke="none" fill={cutout ?? ink} />
    <Circle cx={14.75} cy={13} r={1.2} stroke="none" fill={cutout ?? ink} />
  </>
))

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
    <Circle cx={12} cy={12} r={8.5} />
    <Path
      d="M8.6 12.2l2.3 2.3 4.6-4.8"
      fill="none"
      stroke={cutout ?? ink}
      strokeWidth={cutout ? 2.1 : 1.8}
    />
  </>
))

export const SettingsGlyph = glyph('SettingsGlyph', (ink, cutout) => (
  <>
    <Path d="M4 7.5h9.5M17.5 7.5H20M4 16.5h3.5M11.5 16.5H20" fill="none" />
    <Circle cx={15.5} cy={7.5} r={2.1} fill={cutout ? ink : 'none'} />
    <Circle cx={9.5} cy={16.5} r={2.1} fill={cutout ? ink : 'none'} />
  </>
))

export const ComposeGlyph = glyph('ComposeGlyph', () => (
  <>
    <Path d="M11 4H6.5A2.5 2.5 0 0 0 4 6.5v11A2.5 2.5 0 0 0 6.5 20h11a2.5 2.5 0 0 0 2.5-2.5V13" fill="none" />
    <Path d="M17.2 3.3a1.9 1.9 0 0 1 2.7 2.7L12 13.9l-3.4.7.7-3.4z" fill="none" />
  </>
))

export const navigationGlyphs = {
  Home: HomeGlyph,
  Bots: BotGlyph,
  Workspace: WorkspaceGlyph,
  Tasks: TasksGlyph,
  Settings: SettingsGlyph,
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
