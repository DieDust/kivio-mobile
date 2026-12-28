import type { Progress } from '../../modules/kivio-agent'
import type { Translate } from './kit'
import type { TraceGroup } from './phoneTrace'

interface WorkState {
  busy: boolean
  paused?: boolean
  stage?: string
  replying: boolean
  manual?: boolean
  saved?: boolean
  groups: readonly TraceGroup[]
}

/** A gap between calls is still part of the active work. Use rendered reply
 * content (not a raw tool packet) to decide when the reader can move on. */
export function workDisclosure({ busy, paused, stage, replying, manual, saved, groups }: WorkState, t: Translate) {
  const working = groups.find(group => group.running)
  const showReply = replying && !working
  const open = manual ?? saved ?? (busy && (!!paused || !showReply))
  const label = paused ? t('已暂停', 'Paused')
    : !busy ? ''
    : working ? working.title
    : showReply ? t('正在回复', 'Writing reply')
    : stage?.trim() || (groups.length ? t('正在整理结果', 'Preparing the result') : t('正在思考…', 'Thinking…'))
  return { open, label }
}

/** Active SDK text is a short burst. Poll less often when waiting on tools
 * or in the background, and never start a second read while one is in flight. */
export function progressDelay(frame: Progress | undefined, foreground: boolean, idleFrames: number) {
  if (!foreground) return 800
  // A lost frame needs a full snapshot as well as a progress read. Retry a
  // handoff promptly, but don't keep serializing history at streaming speed.
  if (!frame) return idleFrames < 2 ? 100 : Math.min(800, idleFrames * 120)
  if (frame?.text && idleFrames < 4) return 65
  if (frame?.activity?.some(event => event.state === 'running') || frame?.calls?.length) return 220
  return idleFrames < 3 ? 100 : 165
}
