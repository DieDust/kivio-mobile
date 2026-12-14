import { routesOf } from '../core/devices'
import { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  AccessibilityInfo,
  Alert,
  FlatList,
  Keyboard,
  ScrollView,
  TextInput,
  View,
  useWindowDimensions,
} from 'react-native'
import { FocusablePressable as Pressable } from './gestures'
import { useFocusEffect, useIsFocused } from '@react-navigation/native'
import * as Clipboard from 'expo-clipboard'
import {
  ArrowDown,
  ChevronDown,
  ChevronRight,
  Copy,
  Ellipsis,
  FileDiff,
  Files,
  FolderGit2,
  Info,
  MessageCircle,
  Paperclip,
  RefreshCw,
  Square,
  Terminal,
  Globe,
  Wrench,
  type LucideIcon,
} from 'lucide-react-native'
import { BotGlyph as Bot } from './glyphs'
import { mobile, type Host, type Message, type Subagent, type Delivery, type Pending } from '../core'
import { canUseDock, workspaceAccess } from '../development/diff'
import { stage } from '../stage'
import {
  Button,
  DelayedSpinner,
  Empty,
  Header,
  IconButton,
  Row,
  Sheet,
  Txt,
  styles,
  touch,
  useKit,
  usePress,
} from './kit'
import {
  HostAction,
  Loading,
  useLoad,
  RunStatus,
  freshness,
  join,
  problem,
  source,
  stamp,
  useAction,
  useFlow,
  type Page,
} from './flow'
import { relevantQuestions } from './routes'
import { followThreshold } from './timeline'
import { useTimeline } from './timelineView'
import { botTurn } from './botTurn'
import { Reply } from './reply'
import { Question } from './interaction'
import { formKey, messageGap, requestKey, requestSelection, toolLabel, toolSteps } from './conversationLayout'
import { Receipt, ReceiptActions } from './recovery'
import { Composer } from './composer'
import { draftText } from './draft'
import { conversationTickets } from './composition'
import { BotFace } from './home'

type ChatPage = Extract<Page, { name: 'chat' }>

function Disclosure({
  icon: Icon,
  title,
  expanded,
  toggle,
  warning,
}: {
  icon: LucideIcon
  title: string
  expanded: boolean
  toggle: () => void
  warning?: boolean
}) {
  const { c } = useKit()
  const press = usePress(toggle)
  const Chevron = expanded ? ChevronDown : ChevronRight
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ expanded }}
      {...press}
      style={({ pressed }) => [
        styles.row,
        {
          alignSelf: 'flex-start',
          minHeight: touch,
          maxWidth: '100%',
          paddingRight: 8,
          gap: 6,
          opacity: pressed ? 0.65 : 1,
        },
      ]}
    >
      <Icon size={16} strokeWidth={1.7} color={warning ? c.danger : c.muted} />
      <Txt
        kind="meta"
        style={{
          color: warning ? c.danger : c.muted,
          fontSize: 14,
          lineHeight: 20,
          fontWeight: '500',
          flexShrink: 1,
        }}
      >
        {title}
      </Txt>
      <Chevron size={14} strokeWidth={1.75} color={c.muted} />
    </Pressable>
  )
}

const bubble = {
  alignSelf: 'flex-end',
  maxWidth: '85%',
  borderRadius: 21,
  paddingHorizontal: 16,
  paddingVertical: 10,
} as const

const MessageRow = memo(function MessageRow({
  m,
  highlight,
  hostId,
  id,
  isBot,
  receipt,
  showProgress,
  gap,
}: {
  m: Message
  highlight: boolean
  hostId: string
  id: string
  isBot: boolean
  receipt?: Delivery
  showProgress: boolean
  gap: number
}) {
  const { c, t, notice } = useKit(),
    { open } = useFlow()
  const [expanded, expand] = useState(false)
  const steps = useMemo(() => toolSteps(m.tools ?? []), [m.tools])
  const user = m.role === 'user'
  const event = useMemo(
    () => (isBot && user ? botTurn(m.content, t) : undefined),
    [m.content, isBot, user, t],
  )
  const copy = (text: string) =>
    Clipboard.setStringAsync(text)
      .then(() => notice(t('已复制', 'Copied')))
      .catch(() => notice(t('复制失败', 'Could not copy')))
  if (event)
    return (
      <View
        style={{
          paddingHorizontal: 20,
          paddingTop: gap,
          gap: 4,
          backgroundColor: highlight ? c.soft : undefined,
        }}
      >
        <Disclosure icon={Bot} title={event.title} expanded={expanded} toggle={() => expand(!expanded)} />
        {!!event.body && !expanded && <Txt selectable>{event.body}</Txt>}
        {expanded && (
          <Txt kind="meta" selectable>
            {m.content}
          </Txt>
        )}
        {receipt && <Receipt d={receipt} />}
      </View>
    )
  return (
    <View
      style={{
        paddingHorizontal: 20,
        paddingTop: gap,
        backgroundColor: highlight ? c.soft : undefined,
      }}
    >
      <View style={[{ gap: 8 }, user && bubble, user && { backgroundColor: highlight ? c.bg : c.surface }]}>
        {!!m.tools?.length && (
          <>
            <Disclosure
              icon={Wrench}
              warning={steps.failures > 0}
              title={toolLabel(m.tools.length, steps, t)}
              expanded={expanded}
              toggle={() => expand(!expanded)}
            />
            {expanded &&
              m.tools.map((tool, index) => (
                <View
                  key={tool.id}
                  style={{ backgroundColor: c.surface, gap: 8, padding: 12, borderRadius: 14 }}
                >
                  <View style={[styles.wrap, { justifyContent: 'space-between' }]}>
                    <Txt kind="label" selectable style={{ flexShrink: 1 }}>
                      {index + 1}. {tool.name}
                    </Txt>
                    <RunStatus value={tool.status} />
                  </View>
                  <Txt kind="mono" selectable style={{ color: c.muted }}>
                    {tool.id}
                  </Txt>
                  {!!tool.arguments && (
                    <Txt kind="mono" selectable>
                      {tool.arguments}
                    </Txt>
                  )}
                  {!!tool.output && (
                    <>
                      <View style={[styles.row, { borderTopColor: c.border, borderTopWidth: 1 }]}>
                        <Txt kind="meta" style={{ flex: 1 }}>
                          {join(
                            t('只读输出摘要，可能截断', 'Read-only excerpt, may be truncated'),
                            stamp(m.createdAt, true),
                          )}
                        </Txt>
                        <IconButton
                          icon={Copy}
                          color={c.muted}
                          label={t('复制输出', 'Copy output')}
                          onPress={() => copy(tool.output!)}
                        />
                      </View>
                      <ScrollView nestedScrollEnabled style={{ maxHeight: 280 }}>
                        <Txt selectable kind="mono">
                          {tool.output}
                        </Txt>
                      </ScrollView>
                    </>
                  )}
                  {!!tool.error && (
                    <Txt selectable style={{ color: c.danger }}>
                      {tool.error}
                    </Txt>
                  )}
                </View>
              ))}
          </>
        )}
        {!!m.content && (user ? <Txt selectable>{m.content}</Txt> : <Reply body={m.content} />)}
        {m.attachments?.map((f, i) => (
          <View key={i} style={styles.row}>
            <Paperclip size={16} color={c.muted} />
            <Txt kind="meta" selectable style={{ flexShrink: 1 }}>
              {f.name}
            </Txt>
          </View>
        ))}
        {m.error && (
          <Txt selectable style={{ color: c.danger }}>
            {m.error}
          </Txt>
        )}
        {stage >= 2 && !!m.diffId && (
          <Button
            variant="secondary"
            icon={FileDiff}
            label={t('查看本轮改动', 'View changes for this turn')}
            onPress={() => open({ name: 'tools', id, hostId, initial: 'diff', diffId: m.diffId })}
          />
        )}
      </View>
      {receipt && (
        <View style={{ paddingTop: 4 }}>
          <Receipt d={receipt} />
        </View>
      )}
      {!user && (!m.streaming || showProgress) && (!!m.content || !m.tools?.length || showProgress) && (
        <View style={[styles.row, { gap: 0, paddingTop: 4 }]}>
          {m.streaming ? <RunStatus value="Working" /> : <Txt kind="meta">{stamp(m.createdAt)}</Txt>}
          {!m.streaming && !!m.content && (
            <IconButton
              icon={Copy}
              size={16}
              color={c.muted}
              label={t('复制回复', 'Copy response')}
              onPress={() => copy(m.content)}
            />
          )}
        </View>
      )}
    </View>
  )
})

const Ticket = memo(function Ticket({
  hostKey,
  writable,
  d,
  mirrored,
}: {
  hostKey: string
  writable: boolean
  d: Delivery
  mirrored: boolean
}) {
  const { c } = useKit()
  return (
    <View style={{ marginHorizontal: 20, paddingTop: 20, gap: 4 }}>
      {!mirrored && !!d.text && (
        <View style={[bubble, { backgroundColor: c.surface }]}>
          <Txt selectable>{d.text}</Txt>
        </View>
      )}
      <Receipt d={d} />
      <View style={[styles.wrap, { justifyContent: 'flex-end' }]}>
        <ReceiptActions hostKey={hostKey} writable={writable} d={d} />
      </View>
    </View>
  )
})
function useTurnControls(
  h: Host,
  id: string,
  runId: string | undefined,
  waiting: boolean,
  details: () => void,
) {
  const { t, c, notice } = useKit()
  const { busy, run } = useAction()
  const { width, fontScale } = useWindowDimensions()
  const narrow = width / fontScale < 260
  const [stopped, mark] = useState<string>()
  const stopping = busy || stopped === runId
  const press = usePress(details)
  const disabled = !h.canStop || !h.writable || h.status !== 'online' || stopping
  const stop = usePress(() => {
    if (!runId || disabled) return
    run(async () => {
      const warning = await mobile.stopRun(h.key, id, runId)
      mark(runId)
      if (warning)
        notice(
          t(
            '已停止，请在电脑上核对停止标记和目标状态。',
            'Stopped. Check the stop marker and goal on your computer.',
          ),
        )
    })
  })
  if (!runId) return {}
  function stopButton(compact: boolean, submitting = false) {
    const label = stopping
      ? t('停止中', 'Stopping')
      : compact || narrow
        ? t('停止', 'Stop')
        : t('停止本轮', 'Stop turn')
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={stopping ? t('正在请求停止', 'Stopping') : t('停止本轮', 'Stop turn')}
        accessibilityState={{ busy, disabled: disabled || submitting }}
        disabled={disabled || submitting}
        {...stop}
        style={({ pressed }) => [
          styles.row,
          {
            gap: 6,
            minHeight: touch,
            minWidth: touch,
            maxWidth: compact ? '34%' : '55%',
            justifyContent: compact && narrow ? 'center' : 'flex-end',
            opacity: pressed ? 0.6 : 1,
          },
        ]}
      >
        {stopping ? (
          <DelayedSpinner size="small" color={c.muted} />
        ) : (
          <Square
            size={compact && narrow ? 14 : 11}
            strokeWidth={2.3}
            color={disabled ? c.muted : c.text}
            fill={disabled ? c.muted : c.text}
          />
        )}
        {(!compact || !narrow) && (
          <Txt kind="meta" style={{ flexShrink: 1, fontWeight: '500', color: disabled ? c.muted : c.text }}>
            {label}
          </Txt>
        )}
      </Pressable>
    )
  }
  return {
    stopping,
    stop: h.canStop && h.writable ? (submitting: boolean) => stopButton(true, submitting) : undefined,
    bar: (
      <View style={[styles.row, { paddingHorizontal: 20 }]}>
        <View style={{ flex: 1 }}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={join(
              waiting ? t('等待中', 'Waiting') : t('执行中', 'Working'),
              t('查看本轮详情', 'View turn details'),
            )}
            {...press}
            style={({ pressed }) => [
              styles.row,
              { minHeight: touch, gap: 4, alignSelf: 'flex-start', opacity: pressed ? 0.65 : 1 },
            ]}
          >
            <RunStatus value={waiting ? 'Waiting' : 'Working'} />
            <ChevronRight size={16} color={c.muted} />
          </Pressable>
          {h.status === 'online' && !h.canStop && (
            <Txt kind="meta">{t('按轮次停止需更新电脑端', 'Update computer for safe stop')}</Txt>
          )}
        </View>
        {stopButton(false)}
      </View>
    ),
  }
}
function Delegation({ host: h, id, agent: x }: { host: Host; id: string; agent: Subagent }) {
  const { open } = useFlow(),
    { t } = useKit()
  const { busy, run } = useAction()
  const task = x.currentTaskId
  function confirm() {
    if (!task) return
    Alert.alert(
      t('取消这次委派？', 'Cancel delegation?'),
      join(h.label, x.name, task) +
        '\n' +
        t(
          '将取消这次委派和它的子任务。其他电脑上的协作仍可能继续。',
          'This cancels the delegation and its subtasks. Collaboration on other computers may continue.',
        ),
      [
        { text: t('返回', 'Back'), style: 'cancel' },
        {
          text: t('取消委派', 'Cancel delegation'),
          style: 'destructive',
          onPress: () => run(() => mobile.cancelDelegation(h.key, id, task)),
        },
      ],
    )
  }
  return (
    <View>
      <Row
        title={x.name}
        subtitle={join(x.waitingForInput && t('需要回答', 'Needs you'), x.activity, x.runtime, x.model)}
        onPress={
          x.threadId && x.threadId !== id
            ? () => open({ name: 'chat', hostId: h.key, conversationId: x.threadId! })
            : undefined
        }
        right={<RunStatus value={x.status} />}
      />
      {stage >= 2 && h.writable && x.cancellable && !!task && (
        <View style={{ alignItems: 'flex-end', paddingHorizontal: 16 }}>
          <Button
            variant="danger"
            icon={Square}
            label={t('取消委派', 'Cancel delegation')}
            busy={busy}
            onPress={confirm}
          />
        </View>
      )}
    </View>
  )
}

function RequestNotice({ h, page, answered }: { h: Host; page: ChatPage; answered?: string }) {
  const { t, c } = useKit(),
    { replace } = useFlow()
  return (
    <View style={{ paddingHorizontal: 20, paddingVertical: 12, gap: 8 }}>
      <Txt style={{ color: c.muted }}>
        {answered && answered === page.interactionId
          ? t('已提交回答，请查看电脑返回的结果。', 'Answer submitted. Check the computer’s response.')
          : h.status !== 'online'
            ? t('连接后核对原问题', 'Reconnect to verify this request')
            : !h.inboxReady
              ? t('正在核对原问题', 'Checking the original request')
              : page.interactionId
                ? t('原请求已处理或不再有效', 'The original request was handled or has expired.')
                : t(
                    '此提醒缺少原问题编号，请核对当前话题。',
                    'This notification does not identify the question. Review the conversation.',
                  )}
      </Txt>
      {(!answered || h.pending.some((p) => p.conversationId === page.conversationId)) && (
        <Button
          label={t('查看当前话题', 'View current conversation')}
          variant="plain"
          onPress={() => replace({ name: 'chat', hostId: h.key, conversationId: page.conversationId })}
        />
      )}
    </View>
  )
}

export function Conversation({ host: h, page }: { host: Host; page: ChatPage }) {
  const { t, c, reduceMotion, notice } = useKit(),
    flow = useFlow()
  const { width, height, fontScale } = useWindowDimensions()
  const [viewport, resize] = useState(height)
  const [controlHeight, measureControls] = useState(0)
  const [answered, acknowledge] = useState<string>()
  const [folded, remember] = useState<string>()
  const [recording, setRecording] = useState(false)
  const [keyboard, setKeyboard] = useState(Keyboard.isVisible())
  useFocusEffect(
    useCallback(() => {
      setKeyboard(Keyboard.isVisible())
      const shown = Keyboard.addListener('keyboardDidShow', () => setKeyboard(true))
      const hidden = Keyboard.addListener('keyboardDidHide', () => setKeyboard(false))
      return () => {
        shown.remove()
        hidden.remove()
      }
    }, []),
  )
  const id = page.conversationId,
    chat = h.chats[id],
    thread = useMemo(() => h.threads.find((x) => x.id === id), [h.threads, id])
  const botId = chat?.botId || thread?.botId,
    bot = useMemo(() => (botId ? h.bots.find((b) => b.id === botId) : undefined), [h.bots, botId])
  const anchor = page.messageId
  const [error, fail] = useState(''),
    [loading, load] = useState(true)
  const [menu, show] = useState(false)
  const readSeq = useRef(0)
  const { busy, run } = useAction()
  const messages = useMemo(() => chat?.messages.slice().reverse() || [], [chat?.messages])
  const focused = useIsFocused()
  const finished = useMemo(() => messages.find((m) => m.role === 'assistant' && !m.streaming)?.id, [messages])
  const lastReply = useRef<{ id?: string } | undefined>(undefined)
  useEffect(() => {
    if (!focused || loading) {
      lastReply.current = undefined
      return
    }
    if (finished && lastReply.current && lastReply.current.id !== finished && messages[0]?.id === finished) {
      AccessibilityInfo.announceForAccessibility(t('收到新回复', 'New response received'))
    }
    lastReply.current = { id: finished }
  }, [focused, loading, finished, t])
  const pending = useMemo(() => h.pending.filter((p) => p.conversationId === id), [h.pending, id])
  const relevant = useMemo(() => relevantQuestions(pending, page), [pending, page])
  const requestVisible = !!page.interactionId && relevant.length > 0
  const keys = useMemo(() => relevant.map((p) => requestKey(h, p)), [h.key, h.environmentId, relevant])
  const forms = useMemo(() => relevant.map((p, i) => formKey(keys[i], p)), [keys, relevant])
  const timeline = useTimeline(
    messages,
    JSON.stringify([h.key, h.environmentId, id]),
    requestVisible ? undefined : anchor,
    !anchor && !page.fromEvent && !page.notificationId && !page.interactionId && !pending.length,
    loading,
  )
  const { ref, mark, missed, highlight, exists, resumeId } = timeline
  const added = mark ? messages.findIndex((m) => m.id === mark.id) : 0
  const grew = mark && added === 0 && messages[0]?.content.length > mark.size
  const jumpLabel = join(
    t('回到最新', 'Jump to latest'),
    added > 0 ? t(added + ' 条新消息', added + ' new') : grew && t('有新内容', 'Updated'),
  )
  const hasDraft = useCallback(() => !!h.uploads[id]?.length || !!draftText(h, id), [h, id])
  // Decide once when a request arrives. A keyboard dismissal or draft write must
  // never reopen a folded request or hide an answer the user is editing.
  const seen = useRef(keys)
  const [activeRequest, activate] = useState<string | undefined>(() =>
    requestVisible || (!hasDraft() && !keyboard) ? keys[0] : undefined,
  )
  useEffect(() => {
    const arrived = keys.find((key) => !seen.current.includes(key))
    seen.current = keys
    if (activeRequest && keys.includes(activeRequest)) return
    const composing = hasDraft() || !!TextInput.State.currentlyFocusedInput()
    if (arrived && !recording && (requestVisible || (!mark && !composing))) activate(arrived)
    else if (activeRequest) activate(undefined)
  }, [keys, activeRequest, requestVisible, hasDraft, recording, mark])
  function toggleRequest(key: string) {
    if (recording) {
      notice(
        t('请等待听写结束，或点方块取消听写。', 'Wait for dictation to finish or tap the square to cancel.'),
      )
      return
    }
    Keyboard.dismiss()
    remember(key)
    activate((current) => (key === current ? undefined : key))
  }
  const { expanded: answering, selected, next } = requestSelection(keys, activeRequest, folded)
  const turn = useTurnControls(h, id, chat?.runId, !!pending.length, () => show(true))
  const visible = useMemo(
    () => conversationTickets(h, id),
    [h.key, h.deliveries, id, chat?.id, chat?.messages],
  )
  // Keep actionable or unmatched receipts within reach. Only move a confirmed
  // receipt onto its exact user message, never onto a reply that followed it.
  const accepted = useMemo(() => {
    const d = visible.find(({ delivery }) => delivery.state === 'accepted' && !delivery.error)?.delivery
    return d?.messageId && messages.find((m) => m.role === 'user')?.id === d.messageId ? d : undefined
  }, [visible, messages])
  const read = useCallback(async () => {
    const seq = ++readSeq.current
    fail('')
    load(true)
    try {
      const before = routesOf(mobile.snapshot()).find((x) => x.key === h.key)
      const reading = before?.pending.some((p) => p.conversationId === id) ? undefined : resumeId()
      await mobile.open(h.key, id, anchor || reading)
      if (seq !== readSeq.current) return
      const current = routesOf(mobile.snapshot()).find((x) => x.key === h.key)
      const n = current?.notices.find(
        (n) =>
          n.id === page.notificationId &&
          n.conversationId === id &&
          n.runId === page.runId &&
          n.interactionId === page.interactionId &&
          n.messageId === page.messageId,
      )
      if (n && !n.read && current?.writable) void mobile.markRead(h.key, n.id).catch(() => {})
    } catch (e) {
      if (seq === readSeq.current) fail(problem(e, t))
    } finally {
      if (seq === readSeq.current) load(false)
    }
  }, [id, h.key, anchor, page.notificationId, page.runId, page.interactionId, page.messageId, resumeId, t])
  useFocusEffect(
    useCallback(() => {
      if (h.status === 'online') void read()
      else {
        fail('')
        load(false)
      }
      return () => {
        ++readSeq.current
      }
    }, [read, h.status]),
  )
  const title = bot?.name || chat?.title || thread?.title || t('对话', 'Conversation')
  const owner = bot ? chat?.title : thread && source(h, thread)
  const agent = chat?.agent || thread?.agent
  const narrowHeading = width < 360 || fontScale > 1.25
  const sub = narrowHeading
    ? h.label
    : join(owner !== title && owner, h.label, agent !== 'Kivio Agent' && agent)
  const tools = (initial: 'files' | 'diff' | 'terminal' | 'output' | 'preview') => {
    show(false)
    flow.open({ name: 'tools', hostId: h.key, id, initial })
  }
  const item = useCallback(
    ({ item: m, index }: { item: Message; index: number }) => (
      <MessageRow
        m={m}
        gap={messageGap(m.role, messages[index + 1]?.role)}
        id={id}
        isBot={!!botId}
        hostId={h.key}
        highlight={highlight && anchor === m.id}
        receipt={m.role === 'user' && m.id === accepted?.messageId ? accepted : undefined}
        showProgress={!!m.streaming && !chat?.runId}
      />
    ),
    [id, h.key, anchor, highlight, botId, accepted, chat?.runId, messages],
  )
  return (
    <>
      <Header
        title={title}
        subtitle={sub}
        subtitleEllipsizeMode={narrowHeading ? 'middle' : 'tail'}
        left={
          !!bot &&
          width >= 370 &&
          fontScale <= 1.2 && (
            <View style={{ marginRight: 8 }}>
              <BotFace bot={bot} />
            </View>
          )
        }
        onBack={flow.back}
        onTitle={botId ? () => flow.open({ name: 'bot', hostId: h.key, id: botId }) : () => show(true)}
        right={
          <>
            <HostAction host={h} />
            <IconButton icon={Ellipsis} label={t('更多', 'More')} onPress={() => show(true)} />
          </>
        }
      />
      {!!freshness(h, t) && (
        <Txt kind="meta" style={{ paddingHorizontal: 16 }}>
          {freshness(h, t)}
        </Txt>
      )}
      {!!error && <Button label={error + ' ' + t('重试', 'Retry')} variant="secondary" onPress={read} />}
      {missed && (
        <Button
          label={
            anchor
              ? t('重新定位原消息', 'Locate original message')
              : t('恢复上次阅读位置', 'Restore reading position')
          }
          variant="plain"
          onPress={timeline.retry}
        />
      )}
      <View style={{ flex: 1 }} onLayout={(e) => resize(e.nativeEvent.layout.height)}>
        <View style={{ flex: 1 }}>
          <FlatList
            ref={ref}
            inverted
            style={{ flex: 1 }}
            contentContainerStyle={{ flexGrow: 1, justifyContent: 'flex-end', paddingVertical: 8 }}
            data={messages}
            keyExtractor={(m) => m.id}
            renderItem={item}
            CellRendererComponent={timeline.Cell}
            maintainVisibleContentPosition={
              reduceMotion
                ? { minIndexForVisible: 0 }
                : { minIndexForVisible: 0, autoscrollToTopThreshold: followThreshold }
            }
            directionalLockEnabled
            onLayout={(event) => {
              timeline.viewport.current = event.nativeEvent.layout.height
            }}
            onScrollToIndexFailed={timeline.failed}
            onScrollBeginDrag={timeline.drag}
            onScrollEndDrag={() => {
              timeline.moving.current = false
            }}
            onMomentumScrollBegin={() => {
              timeline.moving.current = true
            }}
            onMomentumScrollEnd={() => {
              timeline.moving.current = false
            }}
            maxToRenderPerBatch={6}
            initialNumToRender={10}
            windowSize={7}
            keyboardShouldPersistTaps="handled"
            onScroll={({ nativeEvent }) =>
              timeline.scroll(nativeEvent.contentOffset.y, nativeEvent.layoutMeasurement.height)
            }
            scrollEventThrottle={64}
            ListFooterComponent={
              <>
                {chat?.warning && <Txt style={{ color: c.danger, padding: 16 }}>{chat.warning}</Txt>}
                {chat?.hasMore && (
                  <Button
                    label={t('查看更早的消息', 'Load older messages')}
                    variant="plain"
                    busy={busy}
                    disabled={h.status !== 'online'}
                    onPress={() => run(() => mobile.older(h.key, id))}
                  />
                )}
              </>
            }
            ListHeaderComponent={
              <>
                {loading && !chat && <DelayedSpinner style={{ padding: 24 }} color={c.accent} />}
                {!loading && !chat && h.status === 'offline' && !pending.length && (
                  <Empty
                    icon={MessageCircle}
                    title={t('本机暂无对话记录', 'No local history')}
                    body={t('可以先写草稿，重新连接后继续。', 'You can draft a message while offline.')}
                  />
                )}
                {chat && !messages.length && !loading && !pending.length && (
                  <Empty icon={MessageCircle} title={t('开始对话', 'Start a conversation')} />
                )}
                {chat?.subagents.map((x) => (
                  <Delegation key={JSON.stringify([x.id, x.currentTaskId])} host={h} id={id} agent={x} />
                ))}
                {visible.map(
                  ({ delivery: d, mirrored }) =>
                    d !== accepted && (
                      <Ticket key={d.id} hostKey={h.key} writable={h.writable} d={d} mirrored={mirrored} />
                    ),
                )}
                {(!!page.fromEvent || !!page.interactionId) && !relevant.length && (
                  <RequestNotice h={h} page={page} answered={answered} />
                )}
                {!!anchor && !requestVisible && !loading && !exists && (
                  <Txt kind="meta" style={{ padding: 16 }}>
                    {t(
                      '原消息已删除或不在当前窗口。',
                      'The original message was removed or is outside this window.',
                    )}
                  </Txt>
                )}
              </>
            }
          />
          {mark && keyboard && !answering && (
            <View style={{ position: 'absolute', bottom: 4, end: 8 }}>
              <IconButton
                icon={ArrowDown}
                fill={c.surface}
                label={jumpLabel}
                onPress={() => timeline.jumpLatest(!reduceMotion)}
              />
            </View>
          )}
          {mark && !keyboard && (
            <View style={{ position: 'absolute', bottom: 8, alignSelf: 'center', maxWidth: '90%' }}>
              <Button
                icon={ArrowDown}
                variant="secondary"
                label={jumpLabel}
                onPress={() => timeline.jumpLatest(!reduceMotion)}
              />
            </View>
          )}
        </View>
        <View onLayout={(event) => measureControls(event.nativeEvent.layout.height)}>
          {/* Forms stay mounted by request, outside the virtualized/inverted history.
              Changing the visible form does not discard another pending answer. */}
          {relevant.map((p, i) => (
            <Question
              key={forms[i]}
              host={h}
              p={p}
              visible={keys[i] === selected}
              expanded={answering && keys[i] === activeRequest}
              toggle={() => toggleRequest(keys[i])}
              next={next ? () => toggleRequest(next) : undefined}
              index={i}
              count={keys.length}
              viewport={viewport}
              keyboard={keyboard}
              stop={chat?.runId === p.runId ? turn.stop : undefined}
              stopping={chat?.runId === p.runId && !!turn.stopping}
              complete={() => acknowledge(p.interactionId)}
            />
          ))}
          {!relevant.length && turn.bar}
        </View>
        <View style={answering ? { display: 'none' } : undefined}>
          <Composer
            host={h}
            id={id}
            viewport={answering ? viewport : Math.max(0, viewport - controlHeight)}
            recording={recording}
            onRecordingChange={setRecording}
          />
        </View>
      </View>
      {menu && (
        <Sheet title={title} close={() => show(false)}>
          <View style={styles.pad}>
            <View style={{ gap: 4 }}>
              <Txt kind="meta">{t('对话来源', 'Conversation source')}</Txt>
              <Txt selectable>{join(owner !== title && owner, h.label, agent, chat?.model)}</Txt>
            </View>
            {!!chat?.runId && (
              <View style={{ gap: 4 }}>
                <Txt kind="meta">{t('当前轮次', 'Current turn')}</Txt>
                <Txt kind="mono" selectable>
                  {chat.runId}
                </Txt>
              </View>
            )}
            {!!chat?.cwd && (
              <View style={{ gap: 4 }}>
                <Txt kind="meta">{t('工作目录', 'Working directory')}</Txt>
                <Txt kind="mono" selectable>
                  {chat.cwd}
                </Txt>
              </View>
            )}
          </View>
          {botId && (
            <Row
              icon={Info}
              title={t('Bot 资料与话题', 'Bot profile and topics')}
              onPress={() => {
                show(false)
                flow.open({ name: 'bot', hostId: h.key, id: botId })
              }}
            />
          )}
          {stage >= 2 && (
            <>
              <Row icon={Files} title={t('项目文件', 'Project files')} onPress={() => tools('files')} />
              <Row icon={FolderGit2} title={t('当前改动', 'Current changes')} onPress={() => tools('diff')} />
              <Row
                icon={Terminal}
                title={t('只读输出', 'Read-only output')}
                onPress={() => tools('output')}
              />
              {stage >= 3 && <WorkspaceTools host={h} id={id} open={tools} />}
            </>
          )}
          <Row
            icon={RefreshCw}
            title={t('刷新对话', 'Refresh conversation')}
            onPress={() => {
              show(false)
              void read()
            }}
          />
        </Sheet>
      )}
    </>
  )
}

// Resolve the exact workspace when the sheet opens. The destination verifies
// access again before attaching a terminal or requesting a preview.
function WorkspaceTools({
  host,
  id,
  open,
}: {
  host: Host
  id: string
  open: (mode: 'terminal' | 'preview') => void
}) {
  const { t } = useKit()
  const permitted = host.status === 'online' && host.full && host.writable
  const state = useLoad(
    () => workspaceAccess(mobile.development, host.key, id),
    [host.key, id, host.chats[id]?.cwd, permitted],
    permitted,
  )
  if (permitted && (state.busy || state.failure)) return <Loading state={state} />
  const terminal = canUseDock('terminal', state.data?.cap ?? {}, stage, permitted)
  const preview = canUseDock('preview', state.data?.cap ?? {}, stage, permitted)
  if (!terminal && !preview)
    return (
      <Txt kind="meta" style={{ padding: 16 }}>
        {host.status === 'online'
          ? t('电脑未授权交互终端或开发预览。', 'This computer has not granted terminal or preview access.')
          : t('重新连接后可检查更多开发工具。', 'Reconnect to check for more development tools.')}
      </Txt>
    )
  return (
    <>
      {terminal && <Row icon={Terminal} title={t('交互终端', 'Terminal')} onPress={() => open('terminal')} />}
      {preview && (
        <Row icon={Globe} title={t('开发预览', 'Project preview')} onPress={() => open('preview')} />
      )}
    </>
  )
}
