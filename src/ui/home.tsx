import React, { memo, useContext, useDeferredValue, useMemo, useRef, useState } from 'react'
import { Animated, Image, Platform, RefreshControl, ScrollView, StyleSheet, View, useWindowDimensions } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import {
  Check,
  ChevronDown,
  ChevronRight,
  ChevronUp,
  CircleAlert,
  CircleCheck,
  CirclePause,
  CloudOff,
  Folder,
  Inbox,
  Laptop,
  MessageCircleQuestion,
  MessagesSquare,
  RefreshCw,
  Search,
  Settings,
} from 'lucide-react-native'
import { currentInboxEntry } from './inbox'
import { needsDeviceName } from './catalog'
import { DirectoryList } from './directoryList'
import { matchesTerms, searchTerms } from './filters'
import { FocusablePressable as Pressable } from './gestures'
import { mobile, type Bot, type Host } from '../core'
import { resourceKey } from '../core/devices'
import { TopSyncBar } from './chatLoading'
import { pluralEn } from './motion'
import {
  Avatar,
  Button,
  Empty,
  FilterPill,
  Header,
  IconButton,
  ListPaneWidth,
  Logo,
  ProjectBadge,
  Row,
  SearchBar,
  SearchToggle,
  Section,
  Sheet,
  SurfaceCard,
  Txt,
  animateLayout,
  styles,
  touch,
  useKit,
  useLayoutMetrics,
  usePresence,
  usePress,
  useReadingExtraPad,
  useScalePress,
  useTabReselect,
  type Translate,
} from './kit'
import {
  ConnectionStatus,
  RunStatus,
  deviceStatus,
  freshness,
  join,
  machine,
  source,
  stamp,
  useAction,
  useDirectory,
  useFlow,
} from './flow'
import {
  arrangePreview,
  decisionSource,
  directoryFeed,
  needsAuth,
  previewOrder,
  recentResults,
  resultHeading,
  type Entry,
  type PreviewOrder,
  type ResultGroup,
  type SectionName,
} from './feed'
import { Outstanding } from './recovery'
import { Welcome } from './welcome'
import { setupOnly } from './connectionState'
import { isTransientSyncError } from './localStability'
import { useOptimisticHosts, useStabilizedConnections } from './useLocalStability'

export function useRefresh() {
  const { busy, run } = useAction()
  const { c } = useKit()
  return (
    <RefreshControl
      colors={[c.accent]}
      tintColor={c.accent}
      refreshing={busy}
      onRefresh={() => run(() => mobile.refresh())}
    />
  )
}

export function resolveBotColor(bot: Bot, hosts: Host[]) {
  let color = bot.color
  if (
    (!bot.avatar || bot.avatar === 'seahorse') &&
    (!color || color.toLowerCase() === '#1d6bf0') &&
    hosts.length > 1
  ) {
    const i = hosts.findIndex((host) => host.bots.includes(bot))
    if (
      i > 0 &&
      hosts
        .slice(0, i)
        .some((h) =>
          h.bots.some(
            (b) =>
              (!b.avatar || b.avatar === 'seahorse') && (!b.color || b.color.toLowerCase() === '#1d6bf0'),
          ),
        )
    ) {
      color = ['#1d6bf0', '#0b947d', '#8056cf', '#c34170'][i % 4]
    }
  }
  return color
}

export const BotFace = memo(function BotFace({ bot, size = 40 }: { bot: Bot; size?: number }) {
  const { hosts } = useDirectory()
  const color = useMemo(() => resolveBotColor(bot, hosts), [bot, hosts])
  if (bot.avatar?.startsWith('data:image/'))
    return (
      <Image
        source={{ uri: bot.avatar }}
        style={{ width: size, height: size, borderRadius: size / 2, flexShrink: 0 }}
      />
    )
  if (bot.avatar && /[^\x00-\x7F]/.test(bot.avatar) && bot.avatar.length <= 8)
    return (
      <View style={[styles.centered, { width: size, height: size, flexShrink: 0 }]}>
        <Txt style={{ fontSize: Math.round(size * 0.72), lineHeight: size, textAlign: 'center' }}>
          {bot.avatar}
        </Txt>
      </View>
    )
  return <Avatar id={bot.avatar || bot.id} color={color} size={size} />
})

export function resolveEntryBot(
  h: Host,
  { bot, thread, cid }: { bot?: Bot; thread?: { id?: string; botId?: string }; cid?: string },
): Bot | undefined {
  if (bot) return bot
  const targetCid = cid || thread?.id
  const botId = thread?.botId || (targetCid ? h.chats[targetCid]?.botId : undefined)
  if (botId) {
    const matched = h.bots.find((item) => item.id === botId)
    if (matched) return matched
  }
  if (targetCid) {
    return h.bots.find((item) => item.homeConversationId === targetCid)
  }
  return undefined
}

export function useOpenBot() {
  const flow = useFlow()
  const { run, busy } = useAction()
  return {
    busy,
    show: (h: Host, b: Bot) =>
      run(async () => {
        if (!b.homeConversationId && !h.writable) {
          flow.open({ name: 'bot', id: b.id, hostId: h.key })
          return
        }
        const id = b.homeConversationId || (await mobile.botChat(h.key, b.id))
        if (flow.isVisible()) flow.open({ name: 'chat', hostId: h.key, conversationId: id })
      }),
  }
}

function StatusDotTag({ color, label }: { color: string; label: string }) {
  return (
    <View style={[styles.row, { gap: 5 }]}>
      <View style={{ width: 6, height: 6, borderRadius: 3, backgroundColor: color }} />
      <Txt kind="meta" numberOfLines={1} style={{ color, fontWeight: '500' }}>
        {label}
      </Txt>
    </View>
  )
}

const ResultPreview = memo(function ResultPreview({
  group,
  multi,
  compact,
  staleText,
}: {
  group: ResultGroup
  multi: boolean
  compact: boolean
  staleText?: string
}) {
  const [expanded, expand] = useState(false)
  const { t, feedback, reduceMotion } = useKit()
  const { open } = useFlow()
  const { latest, earlier, unread } = group
  return (
    <>
      <TriageRow
        entry={latest}
        settled
        fullTime={expanded}
        multi={multi}
        compact={compact}
        staleText={staleText}
        group={
          earlier.length
            ? {
                count: earlier.length + 1,
                unread,
                expanded,
                toggle: () => {
                  feedback('select')
                  animateLayout(reduceMotion)
                  expand(!expanded)
                },
              }
            : undefined
        }
      />
      {expanded &&
        earlier
          .slice(0, 4)
          .map((entry) => (
            <TriageRow
              key={entry.key}
              entry={entry}
              settled
              multi={multi}
              compact={compact}
              staleText={staleText}
              fullTime
            />
          ))}
      {expanded && earlier.length > 4 && (
        <View style={{ paddingHorizontal: 20, paddingVertical: 4 }}>
          <Button
            variant="plain"
            label={t('查看全部运行结果', 'View all results')}
            onPress={() => open({ name: 'feed', section: 'results' })}
          />
        </View>
      )}
    </>
  )
})

const TriageRow = memo(function TriageRow({
  entry,
  multi,
  settled = false,
  compact = false,
  fullTime = false,
  staleText,
  group,
}: {
  entry: Entry
  multi: boolean
  settled?: boolean
  compact?: boolean
  fullTime?: boolean
  staleText?: string
  group?: { count: number; unread: number; expanded: boolean; toggle: () => void }
}) {
  const { c, t } = useKit()
  const { open, selection, isVisible } = useFlow()
  const { run } = useAction()
  const { host: h, thread: x, bot: b, request: p, notice: n, items } = entry
  const { hosts } = useDirectory()
  const owner = x && source(h, x)
  const result = n && n.kind !== 'question' && n.kind !== 'approval' && resultHeading(n, x?.title)
  const title = (result && result.title) || b?.name || x?.title || owner || n?.title || h.label
  const event =
    n &&
    {
      failed: t('执行失败，查看原因', 'Failed · Review details'),
      interrupted: t('执行中断', 'Interrupted'),
      question: t('收到提问', 'Question'),
      approval: t('收到确认请求', 'Approval requested'),
      completed: group
        ? t('连续完成 ' + group.count + ' 次', group.count + ' completed')
        : result && result.hasStatus
          ? ''
          : '',
    }[n.kind]
  const prompt = p?.questions?.[0]?.prompt?.trim() || p?.title?.trim()
  const action = p
    ? prompt ||
      (p.kind === 'input'
        ? t('等待你答复', 'Waiting for your answer')
        : t('等待你确认', 'Waiting for your decision'))
    : b
      ? t(items + ' 个事项等待答复', items === 1 ? '1 item needs an answer' : items + ' items need an answer')
      : n
        ? join(event, !result && n.title !== title && n.title)
        : entry.device
          ? h.status === 'approval'
            ? t('查看验证码，在电脑上批准', 'View code and approve on computer')
            : deviceStatus(h, t)
          : x?.agent
  const duplicate =
    multi &&
    needsDeviceName(h, hosts, (other) =>
      b
        ? other.bots.some((bot) => bot.name === title)
        : other.threads.some((thread) => thread.title.trim() === title.trim()) ||
          (!!p &&
            !!prompt &&
            other.pending.some((item) => (item.questions?.[0]?.prompt || item.title)?.trim() === prompt)) ||
          (!!n && other.notices.some((notice) => notice.title?.trim() === title.trim())),
    )
  const deviceName = (duplicate || multi) && h.label !== title && h.label
  const summary = p
    ? decisionSource(action || title, title, owner, deviceName || undefined, compact)
    : result
      ? join(
          action,
          group?.unread ? t(group.unread + ' 条未读', group.unread + ' unread') : '',
          owner && owner !== title && owner,
          deviceName,
        )
      : join(!b && owner !== title && owner, deviceName, action)
  const stale = entry.device ? '' : staleText !== undefined ? staleText : freshness(h, t)
  const unread = group && !group.expanded ? !!group.unread : n ? !n.read : !!x?.unread
  const failed = n?.kind === 'failed' || entry.device
  const isSlimSettled = settled && !failed && !unread
  const selected =
    selection?.name === 'chat' &&
    selection.hostId === h.key &&
    (n
      ? selection.notificationId === n.id
      : p
        ? selection.interactionId === p.interactionId
        : !selection.notificationId && !selection.interactionId && selection.conversationId === x?.id)
  const cid = p?.conversationId || n?.conversationId || x?.id
  const { show: openBot } = useOpenBot()

  const isInteractivePrompt = Boolean(p || n?.kind === 'question' || n?.kind === 'approval')

  function visit() {
    if (entry.device) return open({ name: 'device', hostId: h.key })
    if (b) {
      if (b.homeConversationId || h.writable) return openBot(h, b)
      return open({ name: 'bot', hostId: h.key, id: b.id })
    }
    if (!cid) return
    // Non-interactive conversations (settled results, running threads) and offline taps
    // navigate immediately in 0ms from local cache without blocking on `refreshInbox`.
    if (!isInteractivePrompt || h.status !== 'online') {
      return open({
        name: 'chat',
        hostId: h.key,
        conversationId: cid,
        ...(h.status === 'online' && n && !isInteractivePrompt
          ? {
              notificationId: n.id,
              messageId: n.messageId,
              runId: n.runId,
            }
          : {}),
      })
    }
    void run(async () => {
      await mobile.refreshInbox(h.key)
      if (!isVisible()) return
      const current = mobile.snapshot().hosts.find((item) => item.key === h.key)
      if (!currentInboxEntry(current, h, n, p)) {
        // Prompt was already answered on desktop — open the conversation cleanly instead of erroring.
        open({ name: 'chat', hostId: h.key, conversationId: cid })
        return
      }
      open({
        name: 'chat',
        hostId: h.key,
        conversationId: cid,
        interactionId: p?.interactionId || n?.interactionId,
        notificationId: n?.id,
        messageId: n?.messageId,
        fromEvent: true,
        runId: p?.runId || n?.runId,
      })
    })
  }

  const intent = cid && h.status === 'online' ? () => mobile.prefetch(h.key, cid) : undefined
  const tap = usePress(visit, intent)
  const toggle = usePress(group?.toggle)

  const resolvedBot = resolveEntryBot(h, { bot: b, thread: x, cid })
  const fallbackBotId = x?.botId || (cid ? h.chats[cid]?.botId : undefined)
  const fadedBadge = settled && !failed && !unread
  const badge = (
    <View style={[styles.centered, { width: 22, height: 22 }]}>
      {entry.device ? (
        <ProjectBadge
          name={h.label}
          size={20}
          round
          icon={CloudOff}
          tintColor={c.danger}
          tintBg={c.dangerSoft}
        />
      ) : resolvedBot ? (
        <View style={{ opacity: fadedBadge ? 0.52 : 1 }}>
          <BotFace bot={resolvedBot} size={24} />
        </View>
      ) : fallbackBotId ? (
        <View style={{ opacity: fadedBadge ? 0.52 : 1 }}>
          <Avatar id={fallbackBotId} size={24} />
        </View>
      ) : (
        <ProjectBadge name={owner || title} size={20} faded={fadedBadge} />
      )}
    </View>
  )

  const isApproval = p?.kind === 'approval' || p?.kind === 'consent' || n?.kind === 'approval'
  const isNeedsYou = !!p || (!!b && !!items) || n?.kind === 'question' || isApproval
  const isWorking = !isNeedsYou && !n && !entry.device && x?.status === 'running'

  const statusNode = entry.device ? (
    <StatusDotTag color={c.danger} label={t('需处理', 'Check')} />
  ) : isApproval ? (
    <StatusDotTag color={c.warning} label={t('待批准', 'Approve')} />
  ) : isNeedsYou ? (
    <StatusDotTag color={c.indigo} label={t('需要你', 'Needs you')} />
  ) : isWorking ? (
    <RunStatus value="Working" since={x?.updatedAt} />
  ) : failed ? (
    <StatusDotTag color={c.danger} label={t('失败', 'Failed')} />
  ) : (
    <View style={[styles.row, { gap: 5 }]}>
      {unread && <View style={{ width: 6, height: 6, borderRadius: 3, backgroundColor: c.accent }} />}
      <Txt
        kind="meta"
        style={{
          color: unread ? c.text : c.muted,
          fontWeight: unread ? '600' : '400',
          opacity: settled && !unread ? 0.72 : 1,
        }}
      >
        {stamp(entry.time, fullTime)}
      </Txt>
    </View>
  )

  const headline = p ? action || title : title
  const metaLine = join(summary, stale)

  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        backgroundColor: selected ? c.surface : undefined,
      }}
    >
      {selected && (
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            start: 0,
            top: 9,
            bottom: 9,
            width: 3,
            borderTopEndRadius: 3,
            borderBottomEndRadius: 3,
            backgroundColor: c.prominent,
          }}
        />
      )}
      <Pressable
        {...tap}
        android_ripple={Platform.OS === 'android' ? { color: c.hover } : undefined}
        accessibilityRole="button"
        accessibilityState={{ selected }}
        accessibilityLabel={join(
          headline,
          metaLine,
          isWorking ? t('工作中', 'Working') : isNeedsYou ? t('需要你', 'Needs you') : stamp(entry.time, true),
          unread && t('未读', 'Unread'),
        )}
        style={({ pressed }) => ({
          flex: 1,
          paddingStart: 20,
          paddingEnd: group ? 4 : 20,
          paddingVertical: isSlimSettled ? 10 : 11,
          minHeight: isSlimSettled ? 44 : 56,
          justifyContent: 'center',
          gap: 3,
          backgroundColor: pressed && Platform.OS !== 'android' ? c.hover : undefined,
        })}
      >
        <View style={[styles.row, { gap: 8, alignItems: 'center' }]}>
          {badge}
          <Txt
            numberOfLines={settled ? 1 : 2}
            style={{
              flex: 1,
              fontSize: settled && !failed ? 14 : 14.5,
              lineHeight: 20,
              fontWeight: unread || isNeedsYou ? '600' : settled && !failed ? '400' : '500',
              color: settled && !failed && !unread ? c.secondary : c.text,
            }}
          >
            {headline}
          </Txt>
          <View style={{ flexShrink: 0, paddingStart: 6 }}>{statusNode}</View>
        </View>
        {!isSlimSettled && !!metaLine && (
          <Txt
            kind="meta"
            numberOfLines={1}
            ellipsizeMode="middle"
            style={{ paddingStart: 30, color: c.muted }}
          >
            {metaLine}
          </Txt>
        )}
      </Pressable>
      {group && (
        <Pressable
          {...toggle}
          accessibilityRole="button"
          accessibilityState={{ expanded: group.expanded }}
          accessibilityLabel={
            group.expanded
              ? t('收起较早的结果', 'Collapse earlier results')
              : t('展开较早的结果', 'Show earlier results')
          }
          style={({ pressed }) => [
            styles.centered,
            {
              width: touch - 4,
              height: touch - 4,
              marginEnd: 8,
              borderRadius: (touch - 4) / 2,
              backgroundColor: pressed && Platform.OS !== 'android' ? c.hover : undefined,
            },
          ]}
        >
          {group.expanded ? (
            <ChevronUp size={17} strokeWidth={1.75} color={c.muted} />
          ) : (
            <ChevronDown size={17} strokeWidth={1.75} color={c.muted} />
          )}
        </Pressable>
      )}
      <View
        pointerEvents="none"
        style={{
          position: 'absolute',
          height: StyleSheet.hairlineWidth,
          backgroundColor: c.border,
          start: 50,
          end: 20,
          bottom: 0,
        }}
      />
    </View>
  )
})

function FeedRow({
  entry,
  multi,
  compact = false,
  fullTime = false,
  staleText,
}: {
  entry: Entry
  multi: boolean
  compact?: boolean
  fullTime?: boolean
  staleText?: string
}) {
  const { c, t } = useKit()
  const { open, selection, isVisible } = useFlow()
  const { run } = useAction()
  const { host: h, thread: x, bot: b, request: p, notice: n, items } = entry
  const { hosts } = useDirectory()
  const owner = x && source(h, x)
  const result = n && n.kind !== 'question' && n.kind !== 'approval' && resultHeading(n, x?.title)
  const title = (result && result.title) || b?.name || x?.title || owner || n?.title || h.label
  const event =
    n &&
    {
      failed: t('执行失败，查看原因', 'Failed · Review details'),
      interrupted: t('执行中断', 'Interrupted'),
      question: t('收到提问', 'Question'),
      approval: t('收到确认请求', 'Approval requested'),
      completed: result && result.hasStatus ? '' : t('已完成', 'Completed'),
    }[n.kind]
  const prompt = p?.questions?.[0]?.prompt?.trim() || p?.title?.trim()
  const action = p
    ? prompt ||
      (p.kind === 'input'
        ? t('等待你答复', 'Waiting for your answer')
        : t('等待你确认', 'Waiting for your decision'))
    : b
      ? t(items + ' 个事项等待答复', items === 1 ? '1 item needs an answer' : items + ' items need an answer')
      : n
        ? join(event, !result && n.title !== title && n.title)
        : entry.device
          ? h.status === 'approval'
            ? t('查看验证码，在电脑上批准', 'View code and approve on computer')
            : deviceStatus(h, t)
          : x?.agent
  const isQuestion = !!p || n?.kind === 'question' || n?.kind === 'approval'
  const icon = isQuestion
    ? MessageCircleQuestion
    : entry.device
      ? CloudOff
      : n?.kind === 'completed'
        ? CircleCheck
        : n?.kind === 'failed'
          ? CircleAlert
          : n?.kind === 'interrupted'
            ? CirclePause
            : undefined
  const color =
    n?.kind === 'completed'
      ? c.success
      : n?.kind === 'failed' || entry.device
        ? c.danger
        : n?.kind === 'interrupted'
          ? c.muted
          : c.indigo
  const duplicate =
    multi &&
    needsDeviceName(h, hosts, (other) =>
      b
        ? other.bots.some((bot) => bot.name === title)
        : other.threads.some((thread) => thread.title.trim() === title.trim()),
    )
  const deviceName = (duplicate || multi) && h.label !== title && h.label
  const summary = join(!p && !b && owner !== title && owner, !p && deviceName, action)
  const stale = entry.device ? '' : staleText !== undefined ? staleText : freshness(h, t)
  const unread = !!n && !n.read
  const selected =
    selection?.name === 'chat' &&
    selection.hostId === h.key &&
    (n
      ? selection.notificationId === n.id
      : p
        ? selection.interactionId === p.interactionId
        : !selection.notificationId && !selection.interactionId && selection.conversationId === x?.id)
  const cid = p?.conversationId || n?.conversationId || x?.id
  const resolvedBot = resolveEntryBot(h, { bot: b, thread: x, cid })
  const fallbackBotId = x?.botId || (cid ? h.chats[cid]?.botId : undefined)
  function visit() {
    if (entry.device) return open({ name: 'device', hostId: h.key })
    if (b) return open({ name: 'bot', hostId: h.key, id: b.id })
    if (!cid) return
    if (!isQuestion || h.status !== 'online') {
      return open({
        name: 'chat',
        hostId: h.key,
        conversationId: cid,
        ...(h.status === 'online' && n && !isQuestion
          ? {
              notificationId: n.id,
              messageId: n.messageId,
              runId: n.runId,
            }
          : {}),
      })
    }
    void run(async () => {
      await mobile.refreshInbox(h.key)
      if (!isVisible()) return
      const current = mobile.snapshot().hosts.find((item) => item.key === h.key)
      if (!currentInboxEntry(current, h, n, p)) {
        open({ name: 'chat', hostId: h.key, conversationId: cid })
        return
      }
      open({
        name: 'chat',
        hostId: h.key,
        conversationId: cid,
        interactionId: p?.interactionId || n?.interactionId,
        notificationId: n?.id,
        messageId: n?.messageId,
        fromEvent: true,
        runId: p?.runId || n?.runId,
      })
    })
  }
  const intent = cid && h.status === 'online' ? () => mobile.prefetch(h.key, cid) : undefined
  return (
    <Row
      title={p ? action || title : title}
      selected={selected || undefined}
      titleLines={2}
      subtitle={
        p
          ? join(decisionSource(action || title, title, owner, deviceName || undefined, compact), stale)
          : join(summary, stale)
      }
      unread={unread}
      accessibilityLabel={join(
        title,
        (p || !deviceName) && h.label !== title && h.label,
        summary,
        !!n && stamp(entry.time, true),
        unread && t('未读', 'Unread'),
        stale,
      )}
      leading={
        resolvedBot ? (
          <BotFace bot={resolvedBot} size={36} />
        ) : fallbackBotId ? (
          <Avatar id={fallbackBotId} size={36} />
        ) : !icon ? (
          <ProjectBadge name={owner || title} size={22} />
        ) : undefined
      }
      icon={resolvedBot || fallbackBotId ? undefined : icon}
      iconColor={color}
      right={
        n ? (
          <Txt kind="meta" style={n.kind === 'failed' ? { color: c.danger, fontWeight: '500' } : undefined}>
            {stamp(entry.time, fullTime)}
          </Txt>
        ) : x && !p ? (
          <RunStatus value="Working" since={x.updatedAt} />
        ) : undefined
      }
      onIntent={intent}
      onPress={visit}
    />
  )
}

const headings = (t: Translate) => ({
  pending: t('需要你', 'Needs you'),
  running: t('工作中', 'Working'),
  results: t('已完成', 'Settled'),
  inbox: t('收件箱', 'Inbox'),
})

export function FeedList({ section }: { section: SectionName }) {
  const { hosts: rawHosts } = useDirectory()
  const hosts = useOptimisticHosts(rawHosts)
  const conn = useStabilizedConnections(hosts)
  const { t } = useKit()
  const { back } = useFlow()
  const [search, set] = useState<string | null>(null)
  const { width, fontScale } = useWindowDimensions()
  const compact = (useContext(ListPaneWidth) ?? width) / fontScale < 310
  const extraPad = useReadingExtraPad()
  const deferred = useDeferredValue(search?.trim())
  const query = search === null ? '' : deferred || ''
  const all = directoryFeed(hosts)[section]
  const data = useMemo(() => {
    const terms = searchTerms(query)
    if (!terms.length) return all
    return all.filter(({ host, thread, request, notice, bot }) =>
      matchesTerms(
        terms,
        host.label,
        thread?.title,
        thread && source(host, thread),
        request?.title,
        request?.questions?.[0]?.prompt,
        notice?.title,
        bot?.name,
      ),
    )
  }, [query, all])
  const refresh = useRefresh()
  return (
    <>
      <Header
        title={headings(t)[section]}
        onBack={back}
        right={<SearchToggle value={search} change={set} />}
      />
      {search !== null && (
        <SearchBar
          autoFocus
          value={search}
          onChange={set}
          placeholder={t('搜索标题、提问或电脑', 'Search titles, questions or computers')}
        />
      )}
      <DirectoryList
        filter={query}
        refreshControl={refresh}
        contentContainerStyle={{ paddingHorizontal: extraPad, paddingBottom: 28 }}
        data={data}
        keyExtractor={(e) => e.key}
        renderItem={({ item }) => (
          <FeedRow
            entry={item}
            multi={hosts.length > 1}
            compact={compact}
            fullTime={section === 'results'}
            staleText={item.device ? '' : conn.quietFreshness(item.host, t)}
          />
        )}
        ListEmptyComponent={
          query ? (
            <Empty icon={Search} title={t('没有匹配结果', 'No matches')}>
              <Button variant="plain" label={t('清空搜索', 'Clear search')} onPress={() => set('')} />
            </Empty>
          ) : (
            <Empty icon={Inbox} title={t('暂无记录', 'No entries yet')} />
          )
        }
      />
    </>
  )
}

export function Home() {
  const state = useDirectory()
  const { t, c, feedback, reduceMotion } = useKit()
  const insets = useSafeAreaInsets()
  const flow = useFlow()
  const refresh = useRefresh()
  const { fontScale, width } = useWindowDimensions()
  const { rail } = useLayoutMetrics()
  const pane = useContext(ListPaneWidth) ?? width
  const setup = setupOnly(state.hosts)
  const compact = pane / fontScale < 310
  const showProjectsPill = !rail && pane / fontScale >= 390
  const list = useRef<React.ElementRef<typeof ScrollView>>(null)

  const [hostFilter, setHostFilter] = useState<string | null>(null)
  const [hostSheet, setHostSheet] = useState(false)
  const [search, setSearch] = useState<string | null>(null)
  const [collapsed, setCollapsed] = useState<{ pending?: boolean; running?: boolean; results?: boolean }>({})
  useTabReselect('Home', () => {
    hold(undefined)
    if (search === '') {
      setSearch(null)
    }
    list.current?.scrollTo({ y: 0, animated: !reduceMotion })
  })
  const deferredSearch = useDeferredValue(search?.trim())
  const query = search === null ? '' : deferredSearch || ''

  const optimisticHosts = useOptimisticHosts(state.hosts)
  const conn = useStabilizedConnections(optimisticHosts)

  const selectedHost = useMemo(
    () => (hostFilter ? optimisticHosts.find((h) => h.key === hostFilter) : undefined),
    [optimisticHosts, hostFilter],
  )
  const scopedHosts = useMemo(
    () => (selectedHost ? [selectedHost] : optimisticHosts),
    [optimisticHosts, selectedHost],
  )

  const live = directoryFeed(scopedHosts)
  const [held, hold] = useState<PreviewOrder>()
  const { data, changed } = useMemo(() => arrangePreview(live, held), [live, held])
  const results = useMemo(() => recentResults(data, 8), [data])
  const multi = state.hosts.length > 1

  // Include recent settled project/set threads that don't already have an active run or notice row.
  const settledThreads = useMemo(() => {
    const seen = new Set<string>()
    for (const e of data.pending) if (e.thread) seen.add(`${e.host.key}:${e.thread.id}`)
    for (const e of data.running) if (e.thread) seen.add(`${e.host.key}:${e.thread.id}`)
    for (const g of results) {
      const cid = g.latest.notice?.conversationId || g.latest.thread?.id
      if (cid) seen.add(`${g.latest.host.key}:${cid}`)
    }
    const items: Entry[] = []
    for (const h of scopedHosts) {
      if (needsAuth(h)) continue
      for (const x of h.threads) {
        if (x.botId || x.status === 'running') continue
        const key = `${h.key}:${x.id}`
        if (seen.has(key)) continue
        seen.add(key)
        items.push({
          key: resourceKey(h, 'thread', x.id),
          host: h,
          thread: x,
          time: x.updatedAt,
          unread: x.unread,
        })
      }
    }
    return items.sort((a, b) => b.time - a.time).slice(0, 12)
  }, [data.pending, data.running, results, scopedHosts])

  const terms = useMemo(() => searchTerms(query), [query])
  const matchEntry = (e: Entry) =>
    !terms.length ||
    matchesTerms(
      terms,
      e.host.label,
      e.thread?.title,
      e.thread && source(e.host, e.thread),
      e.request?.title,
      e.request?.questions?.[0]?.prompt,
      e.notice?.title,
      e.bot?.name,
    )

  const pendingEntries = useMemo(() => data.pending.filter(matchEntry), [data.pending, terms])
  const runningEntries = useMemo(() => data.running.filter(matchEntry), [data.running, terms])
  const filteredResults = useMemo(
    () => results.filter((g) => matchEntry(g.latest)),
    [results, terms],
  )
  const filteredSettledThreads = useMemo(
    () => settledThreads.filter(matchEntry),
    [settledThreads, terms],
  )

  const pendingCount = useMemo(
    () => pendingEntries.reduce((sum, e) => sum + (e.items || 1), 0),
    [pendingEntries],
  )
  const settledTotal = filteredResults.length + filteredSettledThreads.length
  const unreadInbox = state.hosts.reduce((n, h) => n + h.unread, 0)
  // Stabilize transient wakeup / handoff transitions so sub-2.6s reconnects never flash banners or sync bars.
  const bannerHosts = scopedHosts.filter((h) => conn.displayFor(h).showOfflineBanner)
  const showDirectoryError =
    Boolean(state.error) && (!isTransientSyncError(state.error) || bannerHosts.length > 0)
  const changedVisible = !setup && changed
  const changedPill = usePresence(changedVisible, reduceMotion)
  const changedSpring = useScalePress(reduceMotion, 0.97)

  const toggleSection = (key: 'pending' | 'running' | 'results') =>
    setCollapsed((prev) => ({ ...prev, [key]: !prev[key] }))

  const hostLabel = selectedHost
    ? selectedHost.label
    : multi
      ? t('全部电脑', 'All Macs')
      : state.hosts[0]?.label || t('电脑', 'Mac')

  return (
    <>
      <Header
        title={setup ? 'Kivio' : t('对话', 'Chats')}
        left={
          setup ? (
            <View style={{ marginEnd: 8 }}>
              <Logo size={28} />
            </View>
          ) : undefined
        }
        right={
          setup ? (
            <IconButton
              icon={Settings}
              label={t('设置', 'Settings')}
              onPress={() => flow.tab('Settings')}
            />
          ) : (
            <View style={[styles.row, { gap: 6, flexShrink: 1 }]}>
              {!!state.hosts.length && (
                <FilterPill
                  icon={selectedHost ? machine(selectedHost) : Laptop}
                  label={hostLabel}
                  active={!!selectedHost}
                  onPress={() => setHostSheet(true)}
                />
              )}
              {showProjectsPill && !!state.hosts.length && (
                <FilterPill
                  icon={Folder}
                  chevron={false}
                  label={t('项目', 'Projects')}
                  onPress={() => flow.tab('Workspace')}
                />
              )}
              <SearchToggle value={search} change={setSearch} />
            </View>
          )
        }
      />
      <TopSyncBar inline visible={!setup && conn.anySyncBar} />
      {!setup && search !== null && (
        <SearchBar
          autoFocus
          value={search}
          onChange={setSearch}
          placeholder={t('搜索对话、项目、提问或电脑', 'Search chats, projects, questions or Macs')}
        />
      )}
      <View style={{ flex: 1 }}>
        {changedPill.mounted && (
          <Animated.View
            pointerEvents={changedVisible ? 'box-none' : 'none'}
            style={{
              position: 'absolute',
              top: 8,
              left: 0,
              right: 0,
              zIndex: 15,
              alignItems: 'center',
              opacity: changedPill.progress,
              transform: [
                {
                  translateY: changedPill.progress.interpolate({
                    inputRange: [0, 1],
                    outputRange: [-8, 0],
                  }),
                },
                {
                  scale: Animated.multiply(
                    changedPill.progress.interpolate({
                      inputRange: [0, 1],
                      outputRange: [0.96, 1],
                    }),
                    changedSpring.scale,
                  ),
                },
              ],
            }}
          >
            <Pressable
              accessibilityRole="button"
              hitSlop={{ top: 6, bottom: 6, left: 6, right: 6 }}
              accessibilityLabel={t('有新动态，点击刷新排序', 'New activity · Tap to sort')}
              onPressIn={changedSpring.onPressIn}
              onPressOut={changedSpring.onPressOut}
              onPress={() => {
                feedback('select')
                hold(undefined)
                list.current?.scrollTo({ y: 0, animated: !reduceMotion })
              }}
              style={({ pressed }) => [
                styles.row,
                {
                  height: 34,
                  paddingHorizontal: 14,
                  gap: 6,
                  borderRadius: 999,
                  borderCurve: 'continuous',
                  backgroundColor: pressed ? c.hover : c.elevated,
                  borderWidth: StyleSheet.hairlineWidth,
                  borderColor: c.border,
                  boxShadow: `0 6px 18px -6px ${c.shadowStrong}, 0 1px 3px ${c.shadow}`,
                },
              ]}
            >
              <RefreshCw size={12.5} strokeWidth={2} color={c.accent} />
              <Txt kind="meta" style={{ fontSize: 12.5, fontWeight: '600', color: c.accent }}>
                {t('有新动态，点击刷新排序', 'New activity · Tap to sort')}
              </Txt>
            </Pressable>
          </Animated.View>
        )}
        <ScrollView
        ref={list}
        contentContainerStyle={{ paddingBottom: (rail ? 24 : 96) + insets.bottom, flexGrow: 1 }}
        refreshControl={refresh}
        directionalLockEnabled
        scrollEventThrottle={80}
        onScroll={(e) => {
          const y = e.nativeEvent.contentOffset.y
          if (!held && y > 64) hold(previewOrder(live))
          else if (held && y < 16) hold(undefined)
        }}
      >
        {setup ? (
          <Welcome />
        ) : (
          <>
            {showDirectoryError && (
              <SurfaceCard style={{ marginHorizontal: 20, marginTop: 6, marginBottom: 4 }}>
                <Row
                  inset={false}
                  hideBorder
                  icon={CloudOff}
                  iconColor={c.warning}
                  title={t('同步未完成', 'Sync incomplete')}
                  subtitle={t('下拉刷新，或检查设备授权。', 'Pull to refresh or check access.')}
                  onPress={() => flow.tab('Settings')}
                />
              </SurfaceCard>
            )}
            {bannerHosts.length > 0 && (
              <SurfaceCard style={{ marginHorizontal: 20, marginTop: 6, marginBottom: 4 }}>
                {bannerHosts.map((h, i) => {
                  const upgrade = h.status === 'upgrade'
                  return (
                    <Row
                      key={h.key}
                      inset={false}
                      hideBorder={i === bannerHosts.length - 1}
                      icon={upgrade ? CircleAlert : CloudOff}
                      iconColor={upgrade ? c.warning : c.muted}
                      title={h.label}
                      subtitle={freshness(h, t) || deviceStatus(h, t)}
                      chevron={h.status !== 'offline'}
                      right={
                        h.status === 'offline' ? (
                          <Pressable
                            accessibilityRole="button"
                            accessibilityLabel={join(t('重连', 'Reconnect'), h.label)}
                            hitSlop={10}
                            onPress={() => void mobile.retry(h.key).catch(() => {})}
                            style={({ pressed }) => [
                              styles.row,
                              {
                                gap: 4,
                                paddingHorizontal: 10,
                                paddingVertical: 5,
                                borderRadius: 999,
                                borderCurve: 'continuous',
                                backgroundColor: pressed ? c.hover : c.surface,
                                borderWidth: StyleSheet.hairlineWidth,
                                borderColor: c.border,
                                transform: pressed ? [{ scale: 0.96 }] : undefined,
                              },
                            ]}
                          >
                            <RefreshCw size={12} strokeWidth={1.85} color={c.accent} />
                            <Txt kind="meta" style={{ color: c.accent, fontWeight: '600', fontSize: 12 }}>
                              {t('重连', 'Retry')}
                            </Txt>
                          </Pressable>
                        ) : undefined
                      }
                      onPress={() => flow.open({ name: 'device', hostId: h.key })}
                    />
                  )
                })}
              </SurfaceCard>
            )}
            <Outstanding />

            {pendingEntries.length > 0 && (
              <>
                <Section
                  title={headings(t).pending}
                  count={pendingCount}
                  highlight
                  collapsed={!!collapsed.pending}
                  onToggle={() => toggleSection('pending')}
                  action={
                    !query && pendingEntries.length > 5
                      ? {
                          label: t('全部', 'All'),
                          compactIcon: ChevronRight,
                          onPress: () => flow.open({ name: 'feed', section: 'pending' }),
                        }
                      : undefined
                  }
                />
                {!collapsed.pending &&
                  pendingEntries
                    .slice(0, query ? 20 : 5)
                    .map((e) => (
                      <TriageRow
                        key={e.key}
                        entry={e}
                        multi={multi}
                        compact={compact}
                        staleText={e.device ? '' : conn.quietFreshness(e.host, t)}
                      />
                    ))}
              </>
            )}

            {runningEntries.length > 0 && (
              <>
                <Section
                  title={headings(t).running}
                  count={runningEntries.length}
                  collapsed={!!collapsed.running}
                  onToggle={() => toggleSection('running')}
                  action={
                    !query && runningEntries.length > 6
                      ? {
                          label: t('全部', 'All'),
                          compactIcon: ChevronRight,
                          onPress: () => flow.open({ name: 'feed', section: 'running' }),
                        }
                      : undefined
                  }
                />
                {!collapsed.running &&
                  runningEntries
                    .slice(0, query ? 20 : 6)
                    .map((e) => (
                      <TriageRow
                        key={e.key}
                        entry={e}
                        multi={multi}
                        compact={compact}
                        staleText={e.device ? '' : conn.quietFreshness(e.host, t)}
                      />
                    ))}
              </>
            )}

            {settledTotal > 0 && (
              <>
                <Section
                  title={headings(t).results}
                  count={settledTotal}
                  collapsed={!!collapsed.results}
                  onToggle={() => toggleSection('results')}
                  action={{
                    label: t('按项目浏览', 'By project'),
                    compactIcon: Folder,
                    onPress: () => flow.tab('Workspace'),
                  }}
                />
                {!collapsed.results && (
                  <>
                    {filteredResults.map((group) => (
                      <ResultPreview
                        key={group.latest.key}
                        group={group}
                        multi={multi}
                        compact={compact}
                        staleText={conn.quietFreshness(group.latest.host, t)}
                      />
                    ))}
                    {filteredSettledThreads.map((e) => (
                      <TriageRow
                        key={e.key}
                        entry={e}
                        settled
                        multi={multi}
                        compact={compact}
                        staleText={conn.quietFreshness(e.host, t)}
                      />
                    ))}
                  </>
                )}
              </>
            )}

            {!!query && !pendingEntries.length && !runningEntries.length && !settledTotal && (
              <Empty icon={Search} title={t('没有匹配的对话', 'No matching chats')}>
                <Button variant="plain" label={t('清空搜索', 'Clear search')} onPress={() => setSearch('')} />
              </Empty>
            )}

            {!query &&
              state.hosts.some((h) => h.status === 'online') &&
              !pendingEntries.length &&
              !runningEntries.length &&
              !settledTotal && (
                <Empty
                  icon={MessagesSquare}
                  title={t('一切就绪', 'All clear')}
                  body={t(
                    '当前没有待你处理或正在运行的对话。点击右下角新建，或按项目浏览。',
                    'No active or pending threads right now. Start a new chat or browse projects.',
                  )}
                >
                  <Button
                    icon={Folder}
                    label={t('按项目与集浏览', 'Browse projects & sets')}
                    onPress={() => flow.tab('Workspace')}
                  />
                  {!!data.bots.length && (
                    <Button
                      label={t('查看 Bots 同事', 'Open Bots')}
                      variant="plain"
                      onPress={() => flow.tab('Bots')}
                    />
                  )}
                </Empty>
              )}
          </>
        )}
        </ScrollView>
      </View>

      {hostSheet && (
        <Sheet title={t('电脑与视图', 'Computers & views')} close={() => setHostSheet(false)}>
          <Row
            icon={Laptop}
            title={t('全部电脑', 'All computers')}
            subtitle={t(`${state.hosts.length} 台设备`, pluralEn(state.hosts.length, 'computer'))}
            selected={!selectedHost}
            chevron={false}
            right={!selectedHost && <Check size={18} strokeWidth={1.85} color={c.accent} />}
            onPress={() => {
              if (selectedHost) feedback('select')
              setHostFilter(null)
              setHostSheet(false)
            }}
          />
          {state.hosts.map((h) => (
            <Row
              key={h.key}
              icon={machine(h)}
              iconColor={
                h.status === 'online'
                  ? c.success
                  : h.status === 'connecting' || h.status === 'approval'
                    ? c.sky
                    : c.muted
              }
              title={h.label}
              subtitle={freshness(h, t) || undefined}
              selected={selectedHost?.key === h.key}
              chevron={false}
              right={
                <View style={[styles.row, { gap: 8 }]}>
                  <ConnectionStatus host={h} />
                  {selectedHost?.key === h.key && <Check size={18} strokeWidth={1.85} color={c.accent} />}
                </View>
              }
              onPress={() => {
                if (selectedHost?.key !== h.key) feedback('select')
                setHostFilter(h.key)
                setHostSheet(false)
              }}
            />
          ))}
          <Section title={t('更多视图', 'More views')} />
          <Row
            icon={Folder}
            title={t('按项目与集浏览', 'Browse by project & set')}
            subtitle={t('查看完整目录树与历史对话', 'Full project tree and conversation history')}
            onPress={() => {
              setHostSheet(false)
              flow.tab('Workspace')
            }}
          />
          <Row
            icon={Inbox}
            title={t('通知收件箱', 'Notification inbox')}
            subtitle={
              unreadInbox
                ? t(`${unreadInbox} 条未读通知`, pluralEn(unreadInbox, 'unread notification'))
                : t('查看所有历史运行通知', 'All past run notifications')
            }
            unread={!!unreadInbox}
            onPress={() => {
              setHostSheet(false)
              flow.open({ name: 'feed', section: 'inbox' })
            }}
          />
        </Sheet>
      )}
    </>
  )
}
