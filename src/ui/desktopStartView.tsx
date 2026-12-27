import { corners } from './corners'
import { useMemo, useState, type RefObject } from 'react'
import { StyleSheet, View, useWindowDimensions } from 'react-native'
import { platform } from './catalog'
import {
  ChevronDown,
  ChevronRight,
  Folder,
  FolderOpen,
  FolderPlus,
  Layers,
  MessageCircle,
  Monitor,
} from 'lucide-react-native'
import type { Agent, Group, Host } from '../core/types'
import { AgentBrandIcon } from './brandIcons'
import { deviceStatus, stamp } from './flow'
import { MotionPress } from './pressMotion'
import { Txt, useKit, RevealMotion, useLayoutMetrics } from './kit'
import { firstTargets } from './desktopStart'
import { useIsFocused } from '@react-navigation/native'
import { ProjectSuggestions, StarterList, useStarterPrompts } from './projectSuggestions'
import { desktopStarters } from './starterPrompts'
import { projectActivity, desktopSeed } from './projectBrief'
import { sessionPreview } from './phonePlaces'

type Props = {
  host: Host
  group?: Group
  set: boolean
  agent?: Agent
  target: RefObject<React.ComponentRef<typeof View> | null>
  onAgent: () => void
  onProject: () => void
  unbound: boolean
  onCreate?: () => void
  select: (h: Host, g: Group, isSet: boolean) => void
  open: (id: string, pending?: { interactionId: string; runId: string }) => void
  choosing: boolean
  prompt: (text: string) => void
  busy: boolean
  compact: boolean
  editing: boolean
  blocked: boolean
  hasText: boolean
}

export function DesktopStart({
  host,
  group,
  set,
  agent,
  target,
  onAgent,
  onProject,
  unbound,
  onCreate,
  select,
  open,
  prompt,
  busy,
  compact,
  editing,
  blocked,
  choosing,
  hasText,
}: Props) {
  const { c, t, zh, feedback, reduceMotion } = useKit()
  const focused = useIsFocused()
  const { wide } = useLayoutMetrics()
  const [availableWidth, fit] = useState(0)
  const columns = availableWidth >= (compact ? 535 : 646) && !blocked
  const recent = useMemo(
    () => projectActivity(host, group?.id, set),
    [host.status, host.directoryReady, host.threads, host.bots, host.chats, host.inboxReady, host.drafts, host.pending,
      host.key, group?.id, set],
  )
  const eligible = !!group && focused && !choosing && !busy && !blocked && !editing && !hasText && host.writable
  const seed = useMemo(
    () => (eligible ? desktopSeed(host, group, set, zh) : undefined),
    [eligible, host, group, set, zh],
  )
  const tags = {
    answer: t('等你回答', 'Reply'),
    review: t('待确认', 'Review'),
    track: t('查看进度', 'Progress'),
    draft: t('草稿', 'Draft'),
    failed: t('查看失败原因', 'Investigate'),
    unread: t('未读', 'Unread'),
    open: '',
  }
  const nearby = useMemo(
    () => (group ? [] : firstTargets(host)),
    [group, host.threads, host.bots, host.chats, host.projects, host.sets],
  )
  const online = host.status === 'online'
  const place = group?.name || (unbound ? t('不使用项目', 'No project') : t('工作区不可用', 'Workspace unavailable'))
  const Project = set ? Layers : group ? Folder : Monitor
  const { width, fontScale } = useWindowDimensions()
  const details = [host.label, online ? platform(host.os) : deviceStatus(host, t)].filter(Boolean).join(' · ')
  const shortDetails = online && width / fontScale < 300 ? host.label : details
  const starters = useMemo(
    () => eligible ? desktopStarters(host, { group: group.id, set, agent: agent?.id }, zh) : undefined,
    [eligible, host, group, set, agent?.id, zh],
  )
  const hints = useStarterPrompts(starters)
  const heading = (label: string) => (
    <Txt kind="meta" style={[ui.section, { color: c.secondary }, columns && { marginTop: 2 }]}>
      {label}
    </Txt>
  )
  const activate = (run: () => void) => {
    feedback('select')
    run()
  }
  return (
    <View
      onLayout={(e) => fit(e.nativeEvent.layout.width)}
      style={{ gap: columns ? 24 : compact ? 4 : 14, flexDirection: columns ? 'row' : 'column' }}
    >
      <View
        style={[
          ui.context,
          { backgroundColor: c.surface, borderColor: c.glassBorder },
          columns && { width: '40%', alignSelf: 'flex-start' },
        ]}
      >
        <MotionPress
          disabled={busy}
          accessibilityRole="button"
          accessibilityLabel={[t('切换工作区', 'Switch workspace'), place, details].join(', ')}
          onPress={() => activate(onProject)}
          style={({ pressed }) => [
            ui.row,
            { minHeight: compact ? 48 : 74, backgroundColor: pressed ? c.hover : undefined },
          ]}
        >
          <View style={[ui.tile, { backgroundColor: c.soft }]}>
            <Project size={20} color={c.accent} strokeWidth={1.9} />
          </View>
          <View style={{ flex: 1, gap: 4 }}>
            <Txt
              kind="headline"
              numberOfLines={1}
              ellipsizeMode="middle"
              style={{ fontSize: compact ? 15 : 18, lineHeight: compact ? 21 : 25, color: c.text }}
            >
              {place}
            </Txt>
            {(!compact || columns) && (
              <View style={ui.meta}>
                <View style={[ui.dot, { backgroundColor: online ? c.success : c.warning }]} />
                <Txt
                  numberOfLines={1}
                  kind="meta"
                  style={{ flexShrink: 1, fontSize: 12.5, color: c.secondary }}
                >
                  {shortDetails}
                </Txt>
              </View>
            )}
          </View>
          <ChevronDown size={18} color={c.muted} />
        </MotionPress>
        <View style={{ marginLeft: 60, height: StyleSheet.hairlineWidth, backgroundColor: c.border }} />
        <View collapsable={false} ref={target}>
          <MotionPress
            disabled={busy}
            accessibilityRole="button"
            accessibilityLabel={t('切换 Agent', 'Switch agent') + (agent ? ' · ' + agent.name : '')}
            onPress={() => activate(onAgent)}
            style={({ pressed }) => [
              ui.row,
              { minHeight: compact ? 46 : 56, backgroundColor: pressed ? c.hover : undefined },
            ]}
          >
            <View style={ui.tile}>
              {agent ? (
                <AgentBrandIcon id={agent.id} name={agent.name} size={23} />
              ) : (
                <Layers size={19} color={c.secondary} />
              )}
            </View>
            <Txt numberOfLines={1} ellipsizeMode="middle" kind="label" style={[ui.item, { flex: 1 }]}>
              {agent?.name || t('选择 Agent', 'Choose agent')}
            </Txt>
            <Txt numberOfLines={1} kind="meta" style={{ color: c.secondary, fontSize: 12.5, maxWidth: '35%' }}>
              {t('切换', 'Switch')}
            </Txt>
            <ChevronDown size={16} color={c.muted} />
          </MotionPress>
        </View>
      </View>
      <View style={columns ? { flex: 1, minWidth: 0 } : undefined}>
        {!blocked && unbound && (!!nearby.length || !!onCreate) && (
          <RevealMotion reduce={reduceMotion} offset={5}>
            {heading(t('项目与项目集', 'Projects and sets'))}
            {onCreate && (
              <MotionPress
                disabled={busy}
                accessibilityRole="button"
                onPress={() => activate(onCreate)}
                style={({ pressed }) => [ui.line, { backgroundColor: pressed ? c.hover : undefined }]}
              >
                <FolderPlus size={19} color={c.accent} />
                <Txt kind="label" style={[ui.item, { color: c.accent }]}>{t('新建项目', 'New project')}</Txt>
              </MotionPress>
            )}
            {nearby.map(({ group: item, set: isSet }) => {
              const Glyph = isSet ? Layers : FolderOpen
              return (
                <MotionPress
                  key={(isSet ? 'set:' : 'project:') + item.id}
                  disabled={busy}
                  accessibilityRole="button"
                  onPress={() => activate(() => select(host, item, isSet))}
                  style={({ pressed }) => [
                    ui.line,
                    { backgroundColor: pressed ? c.hover : undefined },
                    compact && { minHeight: 43, paddingVertical: 7 },
                  ]}
                >
                  <Glyph size={19} color={c.secondary} />
                  <Txt numberOfLines={1} kind="label" style={[ui.item, { flex: 1 }]}>
                    {item.name}
                  </Txt>
                  {isSet && (
                    <Txt kind="meta" style={ui.time}>
                      {t('项目集', 'Set')}
                    </Txt>
                  )}
                  <ChevronRight color={c.muted} size={16} />
                </MotionPress>
              )
            })}
          </RevealMotion>
        )}
        {!blocked && group && !(compact && editing) && (
          <RevealMotion key={group.id} reduce={reduceMotion} offset={6} duration={180}>
            {online && host.writable && (
              <ProjectSuggestions seed={seed} fill={prompt} compact={compact}>
                {hints && (
                  <View>
                    {heading(t('建议提问', 'Suggested prompts'))}
                    <StarterList prompts={hints} fill={prompt} compact={compact} />
                  </View>
                )}
              </ProjectSuggestions>
            )}
            {(!wide || recent.some((x) => x.rank <= 2)) && !editing && recent.length > 0 && (
              <View style={{ marginTop: 12 }}>
                {heading(t('继续工作', 'Continue working'))}
                {recent.map(({ thread, request, action }) => (
                  <MotionPress
                    key={thread.id}
                    accessibilityRole="button"
                    disabled={busy}
                    onPress={() => activate(() => open(thread.id, request))}
                    style={({ pressed }) => [
                      ui.line,
                      { backgroundColor: pressed ? c.hover : undefined },
                      compact && { minHeight: 43, paddingVertical: 7 },
                    ]}
                  >
                    <MessageCircle color={c.secondary} size={18} strokeWidth={1.7} />
                    <View style={{ flex: 1, gap: 3 }}>
                      <Txt numberOfLines={1} kind="body" style={ui.item}>
                        {thread.title || t('新对话', 'New chat')}
                      </Txt>
                      {!!sessionPreview(thread.title, thread.preview) && (
                        <Txt numberOfLines={1} kind="meta" style={{ fontSize: 12, lineHeight: 17 }}>
                          {thread.preview}
                        </Txt>
                      )}
                    </View>
                    <Txt
                      kind="meta"
                      numberOfLines={1}
                      style={[ui.time, tags[action] ? { color: c.accent } : undefined]}
                    >
                      {tags[action] || stamp(thread.updatedAt)}
                    </Txt>
                  </MotionPress>
                ))}
              </View>
            )}
          </RevealMotion>
        )}
      </View>
    </View>
  )
}
const ui = StyleSheet.create({
  context: {
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: corners.card,
    borderCurve: 'continuous',
    overflow: 'hidden',
  },
  tile: { width: 36, height: 36, borderRadius: corners.inset, alignItems: 'center', justifyContent: 'center' },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10, paddingHorizontal: 14, paddingVertical: 9 },
  meta: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  dot: { height: 6, width: 6, borderRadius: corners.pill },
  section: {
    fontSize: 13,
    lineHeight: 19,
    fontWeight: '600',
    paddingHorizontal: 6,
    marginBottom: 4,
    marginTop: 10,
  },
  line: {
    flexDirection: 'row',
    minHeight: 52,
    alignItems: 'center',
    gap: 13,
    borderRadius: corners.inset,
    paddingHorizontal: 8,
    paddingVertical: 10,
  },
  item: { fontSize: 15, fontWeight: '500', lineHeight: 21 },
  time: { fontSize: 12, lineHeight: 16, maxWidth: '35%' },
})
