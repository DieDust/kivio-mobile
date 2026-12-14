import React, { useContext, useDeferredValue, useMemo, useRef, useState } from 'react'
import { Image, RefreshControl, ScrollView, View, useWindowDimensions } from 'react-native'
import {
  Activity,
  ArrowUpRight,
  Bell,
  ChevronDown,
  ChevronRight,
  ChevronUp,
  CircleAlert,
  CircleCheck,
  CirclePause,
  CloudOff,
  Inbox,
  MessageCircleQuestion,
  MessagesSquare,
  Settings,
  Search,
} from 'lucide-react-native'
import Svg, { Path } from 'react-native-svg'
import { currentInboxEntry } from './inbox'
import { needsDeviceName } from './catalog'
import { DirectoryList } from './directoryList'
import { matchesTerms, searchTerms } from './filters'
import { CommandButton } from './commands'
import { FocusablePressable as Pressable } from './gestures'
import { botPreview } from './botTurn'
import { mobile, type Bot, type Host } from '../core'
import {
  Avatar,
  Button,
  Empty,
  Header,
  IconButton,
  Logo,
  ListPaneWidth,
  touch,
  usePress,
  Row,
  SearchBar,
  SearchToggle,
  Section,
  Txt,
  styles,
  useKit,
  type Translate,
} from './kit'
import {
  Device,
  RunStatus,
  deviceStatus,
  machine,
  freshness,
  join,
  source,
  stamp,
  useAction,
  useFlow,
  useDirectory,
} from './flow'
import {
  arrangePreview,
  decisionSource,
  directoryFeed,
  previewOrder,
  recentResults,
  resultHeading,
  type Entry,
  type PreviewOrder,
  type ResultGroup,
  type SectionName,
} from './feed'
import { showingChat } from './routes'
import { Outstanding } from './recovery'
import { Welcome } from './welcome'
import { setupOnly } from './connectionState'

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
export function BotFace({ bot, size = 40 }: { bot: Bot; size?: number }) {
  const { hosts } = useDirectory()
  if (bot.avatar?.startsWith('data:image/'))
    return (
      <Image source={{ uri: bot.avatar }} style={{ width: size, height: size, borderRadius: size / 2 }} />
    )
  if (bot.avatar && /[^\x00-\x7F]/.test(bot.avatar) && bot.avatar.length <= 8)
    return <Txt style={{ fontSize: size * 0.72, lineHeight: size }}>{bot.avatar}</Txt>
  // Newly created hosts share the same starter mascot. Keep its silhouette
  // and distinguish matching defaults in the aggregate directory.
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
  return <Avatar id={bot.avatar || bot.id} color={color} size={size} />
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

// One soft surface for the current decisions. The fine contour is decorative
// and stays at the edge of the header, away from question and source text.
function DecisionGroup({ entries, total, multi }: { entries: Entry[]; total: number; multi: boolean }) {
  const { c, t } = useKit()
  const { open } = useFlow()
  const { width, fontScale } = useWindowDimensions()
  const compact = (useContext(ListPaneWidth) ?? width) / fontScale < 310
  const showAll = () => open({ name: 'feed', section: 'pending' })
  const more = usePress(showAll)
  return (
    <View
      style={{
        marginHorizontal: 20,
        marginTop: 10,
        backgroundColor: c.soft,
        borderRadius: 22,
        overflow: 'hidden',
      }}
    >
      {!compact && entries.length <= 3 && (
        <View pointerEvents="none" accessible={false} style={{ position: 'absolute', end: -2, top: 0 }}>
          <Svg width={126} height={54} viewBox="0 0 126 54" accessible={false}>
            {Array.from({ length: 9 }, (_, i) => (
              <Path
                key={i}
                d={`M0 -6 C37 ${2 + i * 3}, 46 ${54 - i * 4}, 84 ${23 - i * 3} S119 ${-6 + i * 4}, 134 ${14 + i * 4}`}
                stroke={c.accent}
                strokeWidth={1.15}
                opacity={0.06 + i * 0.014}
                fill="none"
              />
            ))}
          </Svg>
        </View>
      )}
      <View style={[styles.row, { paddingStart: 16, paddingEnd: 8, minHeight: touch, paddingTop: 4 }]}>
        {!compact && <MessageCircleQuestion size={18} color={c.accent} strokeWidth={1.9} />}
        <Txt
          accessibilityRole="header"
          style={{ flex: 1, fontSize: 14, lineHeight: 20, fontWeight: '600', color: c.accent }}
        >
          {(compact ? t('待处理', 'Needs you') : t('需要你处理', 'Needs you')) +
            (total > 1 ? '  ' + total : '')}
        </Txt>
        {entries.length > 3 &&
          (compact ? (
            <IconButton
              icon={ChevronRight}
              label={t('查看全部待办', 'View all requests')}
              onPress={showAll}
              color={c.accent}
            />
          ) : (
            <Pressable
              accessibilityRole="button"
              {...more}
              style={[
                styles.row,
                { minHeight: touch, paddingHorizontal: 8, maxWidth: '44%', gap: 1, backgroundColor: c.soft },
              ]}
            >
              <Txt kind="meta" style={{ flexShrink: 1, color: c.accent }}>
                {t('查看全部', 'View all')}
              </Txt>
              <ChevronRight size={15} color={c.accent} />
            </Pressable>
          ))}
      </View>
      {entries.slice(0, 3).map((e, i) => (
        <View key={e.key} style={{ borderTopColor: c.border, borderTopWidth: i ? 1 : 0 }}>
          <FeedRow entry={e} multi={multi} decision compact={compact} />
        </View>
      ))}
    </View>
  )
}

function ResultPreview({ group, multi, compact }: { group: ResultGroup; multi: boolean; compact: boolean }) {
  const [expanded, expand] = useState(false)
  const { t } = useKit()
  const { open } = useFlow()
  const { latest, earlier, unread } = group
  return (
    <>
      <FeedRow
        entry={latest}
        fullTime={expanded}
        multi={multi}
        compact={compact}
        group={
          earlier.length
            ? { count: earlier.length + 1, unread, expanded, toggle: () => expand(!expanded) }
            : undefined
        }
      />
      {expanded &&
        earlier
          .slice(0, 4)
          .map((entry) => <FeedRow key={entry.key} entry={entry} multi={multi} compact={compact} fullTime />)}
      {expanded && earlier.length > 4 && (
        <Button
          variant="plain"
          label={t('查看全部运行结果', 'View all results')}
          onPress={() => open({ name: 'feed', section: 'results' })}
        />
      )}
    </>
  )
}

function FeedRow({
  entry,
  multi,
  decision,
  compact = false,
  fullTime = false,
  group,
}: {
  entry: Entry
  multi: boolean
  decision?: boolean
  compact?: boolean
  fullTime?: boolean
  group?: { count: number; unread: number; expanded: boolean; toggle: () => void }
}) {
  const { c, t } = useKit(),
    { open, selection, isVisible } = useFlow()
  const { run } = useAction()
  const { host: h, thread: x, bot: b, request: p, notice: n, items } = entry
  const { hosts } = useDirectory()
  const owner = x && source(h, x)
  const result = n && n.kind !== 'question' && n.kind !== 'approval' && resultHeading(n, x?.title)
  // Only a notification title describes this particular run. A conversation
  // preview can already be several turns ahead, especially in the inbox.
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
          : t('已完成', 'Completed'),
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
            : Activity
  const color =
    n?.kind === 'completed'
      ? c.success
      : n?.kind === 'failed' || entry.device
        ? c.danger
        : n?.kind === 'interrupted'
          ? c.muted
          : c.accent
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
  const deviceName = duplicate && h.label !== title && h.label
  const summary = result
    ? join(
        action,
        group?.unread ? t(group.unread + ' 条未读', group.unread + ' unread') : '',
        deviceName || (!compact && x?.title && !title.includes(x.title.trim()) && x.title),
      )
    : join(!p && !b && owner !== title && owner, !p && deviceName, action)
  const stale = entry.device ? '' : freshness(h, t)
  const unread = group && !group.expanded ? !!group.unread : !!n && !n.read
  const selected =
    selection?.name === 'chat' &&
    selection.hostId === h.key &&
    (n
      ? selection.notificationId === n.id
      : p
        ? selection.interactionId === p.interactionId
        : !selection.notificationId && !selection.interactionId && selection.conversationId === x?.id)
  const cid = p?.conversationId || n?.conversationId || x?.id
  function visit() {
    if (entry.device) return open({ name: 'device', hostId: h.key })
    if (b) return open({ name: 'bot', hostId: h.key, id: b.id })
    if (!cid) return
    if (!p && !n) return open({ name: 'chat', hostId: h.key, conversationId: cid })
    void run(async () => {
      await mobile.refreshInbox(h.key)
      if (!isVisible()) return
      const current = mobile.snapshot().hosts.find((item) => item.key === h.key)
      if (!currentInboxEntry(current, h, n, p)) throw Error('STALE')
      open({
        name: 'chat',
        hostId: h.key,
        conversationId: cid,
        interactionId: p?.interactionId || n?.interactionId,
        notificationId: n?.id,
        messageId: n?.messageId,
        fromEvent: !!p || n?.kind === 'question' || n?.kind === 'approval',
        runId: p?.runId || n?.runId,
      })
    })
  }
  const intent = cid && !p && !n ? () => mobile.prefetch(h.key, cid) : undefined
  const tap = usePress(visit, intent)
  const toggle = usePress(group?.toggle)
  if (decision) {
    const headline = action || title
    const attribution = decisionSource(headline, title, owner, deviceName || undefined, compact)
    const context = [...new Set([headline, title, owner, h.label, stale].filter(Boolean))].join(' · ')
    return (
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          paddingEnd: multi ? 4 : 0,
          backgroundColor: selected ? c.hover : undefined,
        }}
      >
        <Pressable
          {...tap}
          accessibilityRole="button"
          accessibilityLabel={context}
          accessibilityState={{ selected }}
          style={({ pressed }) => ({
            flex: 1,
            paddingStart: 16,
            paddingEnd: multi ? 0 : 16,
            minHeight: touch,
            paddingBottom: 14,
            paddingTop: 8,
            gap: 6,
            opacity: pressed ? 0.55 : 1,
          })}
        >
          <Txt
            kind="title"
            numberOfLines={compact ? 4 : 3}
            style={compact ? undefined : { fontSize: 18, lineHeight: 26 }}
          >
            {headline}
          </Txt>
          {!!(attribution || (stale && !entry.device)) && (
            <View style={[styles.row, { gap: 4 }]}>
              <Txt
                kind="meta"
                numberOfLines={compact ? 1 : 2}
                ellipsizeMode="middle"
                style={{ flexShrink: 1, color: c.secondary }}
              >
                {compact
                  ? join(!entry.device && !!stale && deviceStatus(h, t), attribution)
                  : join(attribution, !entry.device && stale)}
              </Txt>
              {!multi && <ArrowUpRight color={c.secondary} size={15} strokeWidth={1.7} />}
            </View>
          )}
        </Pressable>
        {multi && <Device host={h} />}
      </View>
    )
  }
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
        p && owner !== title && owner,
        summary,
        !!n && stamp(entry.time, true),
        unread && (!group || group.expanded) && t('未读', 'Unread'),
        stale,
      )}
      leading={
        b ? (
          <BotFace bot={b} />
        ) : isQuestion ? (
          <View
            style={[styles.centered, { width: 36, height: 36, borderRadius: 18, backgroundColor: c.soft }]}
          >
            <MessageCircleQuestion size={20} color={c.accent} />
          </View>
        ) : undefined
      }
      icon={icon}
      iconColor={color}
      right={
        n ? (
          <Txt kind="meta" style={n.kind === 'failed' ? { color: c.danger } : undefined}>
            {stamp(entry.time, fullTime)}
          </Txt>
        ) : x && !p ? (
          <RunStatus value="Working" />
        ) : undefined
      }
      secondary={
        group ? (
          <View style={{ flexDirection: compact ? 'column' : 'row' }}>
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
                  width: touch,
                  height: touch,
                  borderRadius: touch / 2,
                  backgroundColor: pressed ? c.hover : undefined,
                },
              ]}
            >
              {group.expanded ? (
                <ChevronUp size={19} color={c.secondary} />
              ) : (
                <ChevronDown size={19} color={c.secondary} />
              )}
            </Pressable>
            {multi && <Device host={h} />}
          </View>
        ) : multi ? (
          <Device host={h} />
        ) : undefined
      }
      onIntent={intent}
      onPress={visit}
    />
  )
}

const headings = (t: Translate) => ({
  pending: t('需要你处理', 'Needs you'),
  running: t('正在工作', 'Working'),
  results: t('最近结果', 'Recent results'),
  inbox: t('收件箱', 'Inbox'),
})
export function FeedList({ section }: { section: SectionName }) {
  const { hosts } = useDirectory(),
    { t } = useKit(),
    { back } = useFlow()
  const [search, set] = useState<string | null>(null)
  const { width, fontScale } = useWindowDimensions()
  const compact = (useContext(ListPaneWidth) ?? width) / fontScale < 310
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
        data={data}
        keyExtractor={(e) => e.key}
        renderItem={({ item }) => (
          <FeedRow entry={item} multi={hosts.length > 1} compact={compact} fullTime={section === 'results'} />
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
function QuickBot({
  entry,
  multi,
  duplicate,
  asRow,
}: {
  entry: Entry
  multi: boolean
  duplicate: boolean
  asRow: boolean
}) {
  const { show, busy } = useOpenBot()
  const { selection } = useFlow()
  const { host: h, bot: b } = entry
  const { c, t } = useKit()
  const home = b?.homeConversationId
  const intent = home ? () => mobile.prefetch(h.key, home) : undefined
  const tap = usePress(() => b && show(h, b), intent)
  if (!b) return null
  const name = b.name
  const selected =
    showingChat(selection, h.key, b.homeConversationId) &&
    selection?.name === 'chat' &&
    !selection.notificationId &&
    !selection.interactionId
  const availability = join(
    duplicate && h.label,
    h.status !== 'online' ? deviceStatus(h, t) : b.paused && t('已暂停', 'Paused'),
  )
  const state = join(b.paused && t('已暂停', 'Paused'), entry.unread && t('未读', 'Unread'))
  const label = join(name, h.label, state, freshness(h, t))
  if (asRow)
    return (
      <Row
        directory="recent"
        title={name}
        selected={selected || undefined}
        context={availability}
        unread={entry.unread}
        preview={botPreview(b.preview, t)?.trim().replace(/\s+/g, ' ') || b.agent}
        previewLines={1}
        titleLines={2}
        accessibilityLabel={join(label, botPreview(b.preview, t) || b.agent)}
        leading={<BotFace bot={b} />}
        secondary={multi && <Device host={h} />}
        disabled={busy}
        onIntent={intent}
        onPress={() => show(h, b)}
      />
    )
  return (
    <View style={{ flex: 1, maxWidth: multi ? 140 : '50%', flexDirection: 'row', justifyContent: 'center' }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={label}
        accessibilityState={{ selected, disabled: busy }}
        disabled={busy}
        {...tap}
        style={({ pressed }) => [
          styles.centered,
          {
            flex: 1,
            minWidth: touch,
            justifyContent: 'flex-start',
            gap: 6,
            paddingBottom: 8,
            paddingTop: 6,
            borderRadius: 16,
            backgroundColor: pressed ? c.surface : selected ? c.soft : undefined,
          },
        ]}
      >
        <View
          style={{
            height: 48,
            alignSelf: 'stretch',
            alignItems: multi ? 'flex-end' : 'center',
            paddingEnd: multi ? touch : 0,
          }}
        >
          <BotFace bot={b} size={48} />
        </View>
        <View style={{ alignSelf: 'stretch', paddingHorizontal: 4, gap: 2 }}>
          <Txt
            numberOfLines={2}
            style={{
              textAlign: 'center',
              fontWeight: entry.unread ? '700' : '500',
              fontSize: 15,
              lineHeight: 21,
            }}
          >
            {name}
          </Txt>
          {!!availability && (
            <Txt kind="meta" numberOfLines={2} style={{ textAlign: 'center' }}>
              {availability}
            </Txt>
          )}
        </View>
      </Pressable>
      {multi && <BotDevice host={h} />}
    </View>
  )
}

function BotDevice({ host }: { host: Host }) {
  const { open } = useFlow()
  const { c, t } = useKit()
  const Icon = machine(host)
  const tap = usePress(() => open({ name: 'device', hostId: host.key }))
  return (
    <Pressable
      {...tap}
      accessibilityRole="button"
      accessibilityLabel={join(host.label, deviceStatus(host, t), t('查看电脑', 'Computer details'))}
      style={({ pressed }) => ({
        position: 'absolute',
        top: 10,
        end: 0,
        width: touch,
        height: touch,
        justifyContent: 'flex-end',
        opacity: pressed ? 0.6 : 1,
      })}
    >
      <View style={[styles.centered, { width: 25, height: 25, backgroundColor: c.bg, borderRadius: 13 }]}>
        <Icon size={16} strokeWidth={1.8} color={host.status === 'online' ? c.muted : c.danger} />
      </View>
    </Pressable>
  )
}

export function Home() {
  const state = useDirectory()
  const { t, c } = useKit(),
    flow = useFlow(),
    refresh = useRefresh()
  const { fontScale, width } = useWindowDimensions()
  const pane = useContext(ListPaneWidth) ?? width
  const setup = setupOnly(state.hosts)
  const titleSpace = pane - 28 - touch * (setup ? 1 : 3)
  const list = useRef<React.ElementRef<typeof ScrollView>>(null)
  const live = directoryFeed(state.hosts)
  const [held, hold] = useState<PreviewOrder>()
  const { data, changed } = useMemo(() => arrangePreview(live, held), [live, held])
  const results = useMemo(() => recentResults(data), [data])
  const multi = state.hosts.length > 1
  const compact = pane / fontScale < 310
  const botRows =
    fontScale > 1.25 ||
    data.bots.length === 1 ||
    (pane - 40) / Math.min(data.bots.length, 3) < Math.max(multi ? touch + 48 : 0, 90 * fontScale)
  const unread = state.hosts.reduce((n, h) => n + h.unread, 0)
  function section(k: SectionName, cap: number) {
    const entries = data[k]
    if (!entries.length) return null
    const n = k === 'pending' ? live[k].reduce((sum, e) => sum + (e.items || 1), 0) : live[k].length
    if (k === 'pending') return <DecisionGroup entries={entries} total={n} multi={multi} />
    return (
      <>
        <Section
          title={headings(t)[k]}
          count={k === 'results' ? undefined : n}
          action={
            entries.length > (k === 'results' ? results.length : cap)
              ? {
                  label: t('查看全部', 'View all'),
                  compactIcon: ChevronRight,
                  onPress: () => flow.open({ name: 'feed', section: k }),
                }
              : undefined
          }
        />
        {k === 'results'
          ? results.map((group) => (
              <ResultPreview key={group.latest.key} group={group} multi={multi} compact={compact} />
            ))
          : entries
              .slice(0, cap)
              .map((e) => <FeedRow key={e.key} entry={e} multi={multi} compact={compact} />)}
      </>
    )
  }
  return (
    <>
      <Header
        title="Kivio"
        compact={titleSpace < 76 * fontScale}
        left={
          titleSpace >= 40 + 76 * fontScale && (
            <View style={{ marginEnd: 8 }}>
              <Logo size={32} />
            </View>
          )
        }
        right={
          <>
            {!setup && <CommandButton />}
            {!setup && (
              <View>
                <IconButton
                  label={t('收件箱，未读 ' + unread, 'Inbox, ' + unread + ' unread')}
                  icon={Bell}
                  onPress={() => flow.open({ name: 'feed', section: 'inbox' })}
                />
                {!!unread && (
                  <View
                    pointerEvents="none"
                    style={{
                      position: 'absolute',
                      top: 9,
                      right: 9,
                      borderColor: c.bg,
                      borderWidth: 1.5,
                      backgroundColor: c.accent,
                      width: 10,
                      height: 10,
                      borderRadius: 5,
                    }}
                  />
                )}
              </View>
            )}
            <IconButton
              icon={Settings}
              label={t('设置', 'Settings')}
              onPress={() => flow.open({ name: 'settings' })}
            />
          </>
        }
      />
      {changed && (
        <Button
          variant="secondary"
          label={t('有新动态', 'Show new activity')}
          onPress={() => {
            hold(undefined)
            list.current?.scrollTo({ y: 0, animated: false })
          }}
        />
      )}
      <ScrollView
        ref={list}
        contentContainerStyle={{ paddingBottom: 24, flexGrow: 1 }}
        refreshControl={refresh}
        directionalLockEnabled
        scrollEventThrottle={80}
        onScroll={(e) => {
          const y = e.nativeEvent.contentOffset.y
          if (!held && y > 64) hold(previewOrder(live))
          else if (held && y < 16) hold(undefined)
        }}
      >
        {!!state.error && !setup && (
          <Row
            icon={CloudOff}
            title={t('同步未完成', 'Sync incomplete')}
            subtitle={t('下拉刷新，或检查设备授权。', 'Pull to refresh or check access.')}
            onPress={() => flow.open({ name: 'settings' })}
          />
        )}
        {setup ? (
          <Welcome />
        ) : (
          <>
            {state.hosts
              .filter((h) => h.status === 'offline' || h.status === 'connecting' || h.status === 'upgrade')
              .map((h) => (
                <Row
                  key={h.key}
                  icon={CloudOff}
                  title={h.label}
                  subtitle={freshness(h, t)}
                  onPress={() => flow.open({ name: 'device', hostId: h.key })}
                />
              ))}
            <Outstanding />
            {section('pending', 3)}
            {!!data.bots.length && (
              <>
                <Section
                  title={t('常用 Bot', 'Recent Bots')}
                  action={{
                    compactIcon: ChevronRight,
                    label: t('全部', 'All Bots'),
                    onPress: () => flow.tab('Bots'),
                  }}
                />
                <View
                  style={{
                    flexDirection: botRows ? 'column' : 'row',
                    justifyContent: botRows ? 'flex-start' : 'space-evenly',
                    paddingHorizontal: botRows ? 0 : 20,
                  }}
                >
                  {data.bots.slice(0, 3).map((e) => (
                    <QuickBot
                      key={e.key}
                      entry={e}
                      asRow={botRows}
                      multi={multi}
                      duplicate={needsDeviceName(e.host, state.hosts, (other) =>
                        other.bots.some((b) => b.name === e.bot?.name),
                      )}
                    />
                  ))}
                </View>
              </>
            )}
            {section('running', 3)}
            {section('results', 5)}
            {state.hosts.some((h) => h.status === 'online') &&
              !data.bots.length &&
              !data.pending.length &&
              !data.results.length &&
              !data.running.length && (
                <Empty icon={MessagesSquare} title={t('选择一项工作', 'Start working')}>
                  <Button label={t('打开项目', 'Open project')} onPress={() => flow.tab('Workspace')} />
                  <Button
                    label={t('找一个 Bot', 'Find a Bot')}
                    variant="plain"
                    onPress={() => flow.tab('Bots')}
                  />
                </Empty>
              )}
          </>
        )}
      </ScrollView>
    </>
  )
}
