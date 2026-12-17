import { routesOf } from '../core/devices'
import { memo, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import {
  AccessibilityInfo,
  Alert,
  Animated,
  FlatList,
  Keyboard,
  Platform,
  StyleSheet,
  TextInput,
  View,
  useWindowDimensions,
} from 'react-native'
import { FocusablePressable as Pressable } from './gestures'
import { useFocusEffect, useIsFocused } from '@react-navigation/native'
import * as Clipboard from 'expo-clipboard'
import {
  ArrowDown,
  Check,
  ChevronRight,
  Copy,
  Cpu,
  Ellipsis,
  FileDiff,
  FileText,
  Files,
  Folder,
  FolderGit2,
  Globe,
  Info,
  MessageCircle,
  MessageSquareQuote,
  RefreshCw,
  Square,
  Terminal,
  type LucideIcon,
} from 'lucide-react-native'
import { BotGlyph as BotIcon } from './glyphs'
import {
  mobile,
  type Artifact,
  type Bot,
  type CompactionMarker,
  type Delivery,
  type Host,
  type HtmlRenderRef,
  type Message,
  type Pending,
  type Subagent,
} from '../core'
import { canUseDock, workspaceAccess } from '../development/diff'
import { stage } from '../stage'
import {
  Button,
  DelayedSpinner,
  Empty,
  Header,
  HeaderActionPill,
  IconButton,
  ProjectBadge,
  Row,
  Section,
  Sheet,
  SurfaceCard,
  Txt,
  animateLayout,
  botTint,
  styles,
  touch,
  useKit,
  useLayoutMetrics,
  usePresence,
  usePress,
  useReadingExtraPad,
  useRotation,
  useScalePress,
} from './kit'
import {
  HostAction,
  Loading,
  RunStatus,
  freshness,
  join,
  problem,
  source,
  stamp,
  useAction,
  useDirectory,
  useElapsed,
  useFlow,
  useLoad,
  type Page,
} from './flow'
import { relevantQuestions } from './routes'
import { followThreshold } from './timeline'
import { useTimeline } from './timelineView'
import { botTurn } from './botTurn'
import { Reply, ReplyFileHandlerContext, ReplyImageContext } from './reply'
import { FilePreviewSheet } from './filePreviewSheet'
import { ArtifactStrip, AttachmentImageTile, InlineHtmlRenderCard, isImageName } from './richMedia'
import { CompactionDivider, ContextUsageCard, RuntimePickerSheet, WorkProgressStrip } from './conversationWorkState'
import type { FileLink } from './markdown'
import { Question } from './interaction'
import { formKey, messageGap, requestKey, requestSelection } from './conversationLayout'
import { Receipt, ReceiptActions } from './recovery'
import { Composer, ComposerPopoverContext } from './composer'
import { segmentUserMessageTokens } from './composerTokens'
import { draftText } from './draft'
import { conversationTickets } from './composition'
import { BotFace, resolveBotColor } from './home'
import {
  StreamPacer,
  deriveTurnActivity,
  isToolActive,
  shouldLoadOlderHistory,
  type TurnActivity,
} from './streamMotion'
import {
  ChatSkeleton,
  FirstTokenHandoff,
  LiveTurnIndicator,
  OlderHistorySkeleton,
  ShimmerLabel,
  StreamEntryMotion,
  ThinkingOrb,
  TopSyncBar,
  useMotionActive,
} from './chatLoading'
import { TurnWorkLog } from './turnWorkLog'

type ChatPage = Extract<Page, { name: 'chat' }>

// T3 Turn-Fold style compact expandable pill row with elastic press & smooth chevron rotation.
function TurnFold({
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
  const { c, feedback, reduceMotion } = useKit()
  const chevronStyle = useRotation(expanded, reduceMotion, '0deg', '90deg')
  const springPress = useScalePress(reduceMotion, 0.968)
  const press = usePress(() => {
    feedback('select')
    animateLayout(reduceMotion)
    toggle()
  })
  return (
    <Animated.View style={{ alignSelf: 'flex-start', maxWidth: '100%', transform: [{ scale: springPress.scale }] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityState={{ expanded }}
        hitSlop={{ top: 7, bottom: 7, left: 4, right: 4 }}
        {...press}
        onPressIn={() => {
          press.onPressIn?.()
          springPress.onPressIn()
        }}
        onPressOut={springPress.onPressOut}
        style={({ pressed }) => [
          styles.row,
          {
            minHeight: 28,
            maxWidth: '100%',
            paddingHorizontal: 4,
            paddingVertical: 3,
            marginHorizontal: -4,
            borderRadius: 6,
            backgroundColor: pressed ? c.surface : 'transparent',
            gap: 6,
          },
        ]}
      >
        <Icon size={13.5} strokeWidth={1.75} color={warning ? c.danger : c.muted} />
        <Txt
          kind="meta"
          numberOfLines={1}
          style={{
            color: warning ? c.danger : c.muted,
            fontSize: 13.5,
            lineHeight: 19,
            fontWeight: '500',
            flexShrink: 1,
          }}
        >
          {title}
        </Txt>
        <Animated.View style={chevronStyle}>
          <ChevronRight size={13.5} strokeWidth={2} color={c.muted} />
        </Animated.View>
      </Pressable>
    </Animated.View>
  )
}

function DeliverableDiffCard({ onPress }: { onPress: () => void }) {
  const { c, t, feedback, reduceMotion } = useKit()
  const springPress = useScalePress(reduceMotion, 0.975)
  const press = usePress(() => {
    feedback('select')
    onPress()
  })
  return (
    <Animated.View style={{ transform: [{ scale: springPress.scale }] }}>
      <Pressable
        {...press}
        onPressIn={() => {
          press.onPressIn?.()
          springPress.onPressIn()
        }}
        onPressOut={springPress.onPressOut}
        accessibilityRole="button"
        accessibilityLabel={t('查看本轮代码改动', 'View changes for this turn')}
        style={({ pressed }) => [
          styles.row,
          {
            gap: 10,
            padding: 10,
            borderRadius: 14,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.surface : c.card,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
          },
        ]}
      >
        <View
          style={[
            styles.centered,
            {
              width: 32,
              height: 32,
              borderRadius: 8,
              borderCurve: 'continuous',
              backgroundColor: c.surface,
            },
          ]}
        >
          <FileDiff size={16} strokeWidth={1.75} color={c.secondary} />
        </View>
        <View style={{ flex: 1, gap: 1 }}>
          <Txt kind="label" style={{ fontSize: 13.5, lineHeight: 18 }}>
            {t('查看本轮改动', 'View turn changes')}
          </Txt>
          <Txt kind="meta" style={{ fontSize: 11.5, lineHeight: 15 }}>
            {t('打开代码差异对比视图', 'Open code diff viewer')}
          </Txt>
        </View>
        <ChevronRight size={15} strokeWidth={1.75} color={c.muted} />
      </Pressable>
    </Animated.View>
  )
}

function CopyFeedbackButton({ text, label }: { text: string; label: string }) {
  const { c, t, feedback, notice } = useKit()
  const [copied, setCopied] = useState(false)
  useEffect(() => {
    if (!copied) return
    const timer = setTimeout(() => setCopied(false), 1600)
    return () => clearTimeout(timer)
  }, [copied])
  return (
    <IconButton
      icon={copied ? Check : Copy}
      size={14}
      compact
      color={copied ? c.success : c.muted}
      label={label}
      onPress={() => {
        Clipboard.setStringAsync(text)
          .then(() => {
            setCopied(true)
            feedback('confirm')
            notice(t('已复制', 'Copied'))
          })
          .catch(() => notice(t('复制失败', 'Could not copy')))
      }}
    />
  )
}

const bubble = {
  alignSelf: 'flex-end',
  maxWidth: '86%',
  borderRadius: 18,
  borderBottomEndRadius: 6,
  borderCurve: 'continuous',
  paddingHorizontal: 15,
  paddingVertical: 10,
} as const

/**
 * Smoothly paces live streaming assistant deltas using StreamPacer while
 * keeping historical (non-streaming) messages completely zero-overhead.
 */
function usePacedText(content: string, streaming: boolean): string {
  const active = useMotionActive(streaming)
  const pacerRef = useRef<StreamPacer | null>(null)
  const targetRef = useRef(content)
  targetRef.current = content
  const [shown, setShown] = useState(content)
  const shownRef = useRef(shown)
  shownRef.current = shown
  const rafIdRef = useRef(0)
  const lastTickRef = useRef(0)
  const lastEmitRef = useRef(0)

  const stopLoop = useCallback(() => {
    if (rafIdRef.current) {
      cancelAnimationFrame(rafIdRef.current)
      rafIdRef.current = 0
    }
  }, [])

  // Stop & flush whenever streaming finishes, motion pauses, or component unmounts.
  useEffect(() => {
    if (!streaming || !active) {
      stopLoop()
      pacerRef.current?.flush(targetRef.current)
      pacerRef.current = null
      if (shownRef.current !== targetRef.current) {
        shownRef.current = targetRef.current
        setShown(targetRef.current)
      }
    }
    return stopLoop
  }, [streaming, active, stopLoop])

  // Drive pacing on incoming deltas without cancelling an already-running rAF loop.
  useEffect(() => {
    if (!streaming || !active) return
    if (!pacerRef.current) {
      // If opening a thread already mid-stream, start from the already-present buffer
      // so we only pace newly arriving chunks instead of replaying old text.
      pacerRef.current = new StreamPacer(content.length)
      if (shownRef.current !== content) {
        shownRef.current = content
        setShown(content)
      }
      return
    }
    if (content.length < shownRef.current.length) {
      stopLoop()
      const snapped = pacerRef.current.flush(content)
      shownRef.current = snapped
      setShown(snapped)
      return
    }
    if (pacerRef.current.caughtUp(content)) {
      if (shownRef.current !== content) {
        shownRef.current = content
        setShown(content)
      }
      return
    }
    if (rafIdRef.current !== 0) return

    lastTickRef.current = Date.now()
    lastEmitRef.current = 0
    const step = () => {
      rafIdRef.current = 0
      const pacer = pacerRef.current
      if (!pacer) return
      const now = Date.now()
      const target = targetRef.current
      if (now - lastEmitRef.current >= 30 || pacer.caughtUp(target)) {
        const dt = Math.max(0.008, (now - lastTickRef.current) / 1000)
        lastTickRef.current = now
        lastEmitRef.current = now
        const next = pacer.advance(target, dt)
        if (shownRef.current !== next) {
          shownRef.current = next
          setShown(next)
        }
      }
      if (!pacer.caughtUp(targetRef.current)) {
        rafIdRef.current = requestAnimationFrame(step)
      }
    }
    rafIdRef.current = requestAnimationFrame(step)
  }, [content, streaming, active, stopLoop])

  return streaming && active ? shown : content
}

const MessageRow = memo(function MessageRow({
  m,
  highlight,
  hostId,
  id,
  online,
  bot,
  botInk,
  isBot,
  receipt,
  compaction,
  showProgress,
  liveActivity,
  gap,
  animateEntry,
  onOpenFile,
  onOpenMemoryAttachment,
  onSendPrompt,
  onQuote,
}: {
  m: Message
  highlight: boolean
  hostId: string
  id: string
  online: boolean
  bot?: Bot
  botInk?: string
  isBot: boolean
  receipt?: Delivery
  compaction?: CompactionMarker
  showProgress: boolean
  liveActivity?: TurnActivity
  gap: number
  animateEntry: boolean
  onOpenFile: (link: FileLink) => void
  onOpenMemoryAttachment?: (att: { name: string; content: string }) => void
  onSendPrompt?: (prompt: string) => void
  onQuote?: (content: string) => void
}) {
  const { c, t, feedback } = useKit()
  const { detailWidth } = useLayoutMetrics()
  const { open } = useFlow()
  const [expanded, expand] = useState(false)
  const userToggledRef = useRef(false)
  const wasStreamingRef = useRef(!!m.streaming)
  const hadWaitingPhaseRef = useRef(Boolean(m.role !== 'user' && m.streaming && !m.content))
  const activeTools = useMemo(() => (m.tools ?? []).filter(isToolActive), [m.tools])
  const htmlRenders = useMemo(() => {
    const seen = new Set<string>()
    const out: HtmlRenderRef[] = []
    for (const tool of m.tools ?? []) {
      const hr = tool.htmlRender
      if (hr && !seen.has(hr.attachmentId)) {
        seen.add(hr.attachmentId)
        out.push(hr)
      }
    }
    return out
  }, [m.tools])
  const allArtifacts = useMemo(() => {
    const seen = new Set<string>()
    const out: Artifact[] = []
    const push = (list?: Artifact[]) => {
      for (const a of list ?? []) {
        const key = a.id || a.path || a.name
        if (seen.has(key)) continue
        seen.add(key)
        out.push(a)
      }
    }
    push(m.artifacts)
    for (const tool of m.tools ?? []) push(tool.artifacts)
    return out
  }, [m.artifacts, m.tools])
  const user = m.role === 'user'
  const pacedContent = usePacedText(m.content, !user && !!m.streaming)
  const event = useMemo(
    () => (user && (isBot || m.content.includes('<external_message')) ? botTurn(m.content, t) : undefined),
    [m.content, isBot, user, t],
  )

  // Auto-collapse tool details once a live streaming turn finishes (unless the
  // user explicitly tapped to inspect them). Avoid global LayoutAnimation here
  // so inverted FlatList cells never jump or overshoot mid-stream.
  useEffect(() => {
    const prev = wasStreamingRef.current
    wasStreamingRef.current = !!m.streaming
    if (prev && !m.streaming && !userToggledRef.current) {
      expand(false)
    }
  }, [m.streaming])

  const toggleTools = useCallback(() => {
    userToggledRef.current = true
    expand((v) => !v)
  }, [])

  if (event)
    return (
      <StreamEntryMotion animate={animateEntry} fromUser>
        <View
          style={{
            paddingHorizontal: 20,
            paddingTop: gap,
            gap: 6,
            backgroundColor: highlight ? c.soft : undefined,
          }}
        >
          <TurnFold
            icon={BotIcon}
            title={event.title}
            expanded={expanded}
            toggle={() => expand(!expanded)}
          />
          {!!event.body && !expanded && <Txt selectable>{event.body}</Txt>}
          {expanded && (
            <Txt kind="meta" selectable>
              {m.content}
            </Txt>
          )}
          {receipt && <Receipt d={receipt} />}
        </View>
      </StreamEntryMotion>
    )

  const totalTools = m.tools?.length ?? 0
  const hasReasoning = Boolean(!user && m.reasoning?.trim())
  const specialPhase =
    liveActivity &&
    (liveActivity.phase === 'retry' ||
      liveActivity.phase === 'compacting' ||
      liveActivity.phase === 'connecting')
  const waitingForFirstToken =
    !user && !!m.streaming && !pacedContent && totalTools === 0 && (!hasReasoning || !!specialPhase)
  const waitingAfterTools =
    !user && !!m.streaming && !pacedContent && totalTools > 0 && activeTools.length === 0
  const waitColor =
    liveActivity?.phase === 'retry'
      ? c.warning
      : liveActivity?.phase === 'compacting' || liveActivity?.phase === 'connecting'
        ? c.indigo
        : (botInk ?? c.accent)
  const waitLabel = specialPhase ? liveActivity!.label : t('正在思考', 'Thinking')

  return (
    <StreamEntryMotion animate={animateEntry} fromUser={user}>
      <View
        style={{
          paddingHorizontal: 20,
          paddingTop: gap,
          backgroundColor: highlight ? c.soft : undefined,
        }}
      >
        {/* Naked Momo colleague marker on Bot assistant replies */}
        {!user && bot && gap >= 16 && (
          <View style={[styles.row, { gap: 7, paddingBottom: 6 }]}>
            <BotFace bot={bot} size={22} />
            <Txt kind="meta" style={{ fontWeight: '600', color: c.secondary }}>
              {bot.name}
            </Txt>
          </View>
        )}
        <View
          style={[
            { gap: 8 },
            user && bubble,
            user && detailWidth > 620 && { maxWidth: 540 },
            user && {
              backgroundColor: highlight ? c.bg : c.bubble,
              borderWidth: StyleSheet.hairlineWidth,
              borderColor: c.border,
            },
          ]}
        >
          {(hasReasoning || totalTools > 0) && (
            <TurnWorkLog
              reasoning={user ? undefined : m.reasoning}
              tools={m.tools}
              streaming={!!m.streaming}
              hasReplyBody={Boolean(pacedContent)}
              createdAt={m.createdAt}
              color={botInk ?? c.accent}
              expanded={expanded}
              onToggle={toggleTools}
            />
          )}
          {waitingForFirstToken && (
            <LiveTurnIndicator
              label={waitLabel}
              detail={specialPhase ? liveActivity?.detail : undefined}
              since={m.createdAt}
              retryAtMs={specialPhase ? liveActivity?.retryAtMs : undefined}
              color={waitColor}
            />
          )}
          {waitingAfterTools && (
            <LiveTurnIndicator
              label={specialPhase ? liveActivity!.label : t('正在整理回复', 'Composing reply')}
              detail={specialPhase ? liveActivity?.detail : undefined}
              since={m.createdAt}
              retryAtMs={specialPhase ? liveActivity?.retryAtMs : undefined}
              color={waitColor}
              compact
            />
          )}
          {!!pacedContent &&
            (user ? (
              <UserMessageBody
                content={m.content}
                onOpenFiles={
                  stage >= 2 ? () => open({ name: 'tools', id, hostId, initial: 'files' }) : undefined
                }
              />
            ) : (
              <FirstTokenHandoff animate={hadWaitingPhaseRef.current}>
                <Reply body={pacedContent} streaming={!!m.streaming} />
              </FirstTokenHandoff>
            ))}
          {!user &&
            htmlRenders.map((hr) => (
              <InlineHtmlRenderCard
                key={hr.attachmentId}
                hostId={hostId}
                conversationId={id}
                reference={hr}
                online={online}
                onSendPrompt={onSendPrompt}
              />
            ))}
          {allArtifacts.length > 0 && (
            <ArtifactStrip
              hostId={hostId}
              conversationId={id}
              artifacts={allArtifacts}
              online={online}
              onOpenFile={onOpenFile}
            />
          )}
          {!!m.attachments?.length && (() => {
            const imgAtts = m.attachments.filter(
              (f) => isImageName(f.name, f.mimeType) && !!f.path && !f.path.startsWith('memory://'),
            )
            const fileAtts = m.attachments.filter(
              (f) => !(isImageName(f.name, f.mimeType) && !!f.path && !f.path.startsWith('memory://')),
            )
            return (
              <View style={{ gap: 6 }}>
                {imgAtts.length > 0 && (
                  <View style={[styles.wrap, { gap: 8 }]}>
                    {imgAtts.map((f, i) => (
                      <AttachmentImageTile
                        key={`${f.path || f.name}-${i}`}
                        hostId={hostId}
                        conversationId={id}
                        name={f.name}
                        path={f.path}
                        online={online}
                        size={imgAtts.length === 1 ? 168 : 112}
                      />
                    ))}
                  </View>
                )}
                {fileAtts.map((f, i) => {
                  const isMemory = Boolean(f.path?.startsWith('memory://'))
                  const canOpenMemory = isMemory && Boolean(f.content && onOpenMemoryAttachment)
                  const canOpenDisk = !isMemory && Boolean(f.path)
                  const clickable = canOpenMemory || canOpenDisk
                  return (
                    <Pressable
                      key={`${f.path || f.name}-${i}`}
                      disabled={!clickable}
                      accessibilityRole={clickable ? 'button' : 'text'}
                      onPress={() => {
                        if (canOpenMemory && f.content) {
                          feedback('select')
                          onOpenMemoryAttachment?.({ name: f.name, content: f.content })
                          return
                        }
                        if (!canOpenDisk || !f.path) return
                        feedback('select')
                        onOpenFile({
                          label: f.name,
                          path: f.path,
                          displayName: f.name,
                          isDir: f.mimeType === 'folder',
                          rawTarget: f.path,
                        })
                      }}
                      style={({ pressed }) => [
                        styles.row,
                        {
                          alignSelf: 'flex-start',
                          gap: 6,
                          paddingVertical: 3,
                          opacity: pressed ? 0.6 : 1,
                        },
                      ]}
                    >
                      {f.mimeType === 'folder' ? (
                        <Folder size={15.5} strokeWidth={1.85} color={clickable ? c.accent : c.muted} />
                      ) : (
                        <FileText size={15.5} strokeWidth={1.85} color={clickable ? c.accent : c.muted} />
                      )}
                      <Txt
                        kind="label"
                        selectable={!clickable}
                        numberOfLines={1}
                        style={{
                          flexShrink: 1,
                          color: clickable ? c.accent : c.muted,
                          fontWeight: '500',
                        }}
                      >
                        {f.name}
                      </Txt>
                    </Pressable>
                  )
                })}
              </View>
            )
          })()}
          {m.error && (
            <Txt selectable style={{ color: c.danger }}>
              {m.error}
            </Txt>
          )}
          {stage >= 2 && !!m.diffId && (
            <DeliverableDiffCard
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
          <View style={[styles.row, { gap: 4, paddingTop: 4, minHeight: 28 }]}>
            {m.streaming ? (
              <RunStatus value="Working" since={m.createdAt} />
            ) : (
              <Txt kind="meta" style={{ fontSize: 12, marginRight: 2 }}>
                {stamp(m.createdAt)}
              </Txt>
            )}
            {!m.streaming && !!m.content && (
              <CopyFeedbackButton text={m.content} label={t('复制回复', 'Copy response')} />
            )}
            {!m.streaming && !!m.content && !!onQuote && (
              <IconButton
                icon={MessageSquareQuote}
                size={14}
                compact
                color={c.muted}
                label={t('引用到输入框', 'Quote to input')}
                onPress={() => onQuote(m.content)}
              />
            )}
          </View>
        )}
      </View>
      {compaction && <CompactionDivider marker={compaction} />}
    </StreamEntryMotion>
  )
})

function UserMessageBody({
  content,
  onOpenFiles,
}: {
  content: string
  onOpenFiles?: () => void
}) {
  const { c, feedback } = useKit()
  const segments = useMemo(() => segmentUserMessageTokens(content), [content])
  if (segments.length === 1 && segments[0]?.kind === 'text') {
    return <Txt selectable>{content}</Txt>
  }
  return (
    <Txt selectable>
      {segments.map((seg, idx) => {
        if (seg.kind === 'text') return seg.text
        if (seg.kind === 'mention') {
          const tappable = !!seg.filePath && !!onOpenFiles
          return (
            <Txt
              key={idx}
              kind="mono"
              onPress={
                tappable
                  ? () => {
                      feedback('select')
                      onOpenFiles()
                    }
                  : undefined
              }
              style={{
                fontSize: 13.5,
                fontWeight: '600',
                color: c.accent,
                backgroundColor: c.soft,
              }}
            >
              {` ${seg.display} `}
            </Txt>
          )
        }
        return (
          <Txt
            key={idx}
            kind="mono"
            style={{
              fontSize: 13.5,
              fontWeight: '600',
              color: seg.kind === 'skill' ? c.accent : c.text,
              backgroundColor: seg.kind === 'skill' ? c.soft : c.hover,
            }}
          >
            {` ${seg.text} `}
          </Txt>
        )
      })}
    </Txt>
  )
}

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
  const { detailWidth } = useLayoutMetrics()
  return (
    <StreamEntryMotion animate={!mirrored} fromUser>
      <View style={{ marginHorizontal: 20, paddingTop: 18, gap: 4 }}>
        {!mirrored && !!d.text && (
          <View style={[bubble, detailWidth > 620 && { maxWidth: 540 }, { backgroundColor: c.bubble }]}>
            <Txt selectable>{d.text}</Txt>
          </View>
        )}
        <Receipt d={d} />
        <View style={[styles.wrap, { justifyContent: 'flex-end' }]}>
          <ReceiptActions hostKey={hostKey} writable={writable} d={d} />
        </View>
      </View>
    </StreamEntryMotion>
  )
})

function useTurnControls(
  h: Host,
  id: string,
  runId: string | undefined,
  since: number | undefined,
  messages: Message[],
  pending: Pending[],
  hasDraftContent: boolean,
  runMeta: {
    statusNote?: string
    retryStatus?: Host['chats'][string]['retryStatus']
    compacting?: boolean
    cliConnectingAgent?: string
  },
  details: () => void,
) {
  const { t, c, notice, reduceMotion } = useKit()
  const { busy, run } = useAction()
  const [stopped, mark] = useState<string>()
  const stopping = busy || stopped === runId
  const press = usePress(details)
  const barSpring = useScalePress(reduceMotion, 0.97)
  const stopSpring = useScalePress(reduceMotion, 0.96)
  const canStop = Boolean(runId && h.canStop && h.writable && h.status === 'online' && !stopping)
  const triggerStop = useCallback(() => {
    if (!runId || !canStop) return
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
  }, [runId, canStop, run, h.key, id, notice, t])
  const stopPress = usePress(triggerStop)
  const activity = useMemo(
    () =>
      deriveTurnActivity({
        runId,
        messages,
        pending,
        stopping,
        statusNote: runMeta.statusNote,
        retryStatus: runMeta.retryStatus,
        compacting: runMeta.compacting,
        cliConnectingAgent: runMeta.cliConnectingAgent,
        t,
      }),
    [
      runId,
      messages,
      pending,
      stopping,
      runMeta.statusNote,
      runMeta.retryStatus,
      runMeta.compacting,
      runMeta.cliConnectingAgent,
      t,
    ],
  )
  const isWaiting = activity.phase === 'approval' || activity.phase === 'question'
  const isLive = Boolean(runId) && !isWaiting && activity.phase !== 'idle'
  const elapsed = useElapsed(since, isLive)

  if (!runId) return { activity }

  const phaseColor =
    activity.phase === 'stopping'
      ? c.danger
      : isWaiting || activity.phase === 'retry'
        ? c.warning
        : activity.phase === 'tool'
          ? c.sky
          : activity.phase === 'compacting' || activity.phase === 'connecting'
            ? c.indigo
            : c.accent

  function inlineStopButton(submitting = false) {
    const disabled = !canStop || submitting
    return (
      <Animated.View style={{ transform: [{ scale: stopSpring.scale }], flexShrink: 0 }}>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={stopping ? t('正在请求停止', 'Stopping') : t('停止本轮', 'Stop turn')}
          accessibilityState={{ busy, disabled }}
          hitSlop={{ top: 6, bottom: 6, left: 4, right: 4 }}
          disabled={disabled}
          {...stopPress}
          onPressIn={() => {
            stopPress.onPressIn?.()
            if (!disabled) stopSpring.onPressIn()
          }}
          onPressOut={stopSpring.onPressOut}
          style={({ pressed }) => [
            styles.row,
            {
              gap: 5,
              minHeight: touch - 8,
              paddingHorizontal: 10,
              borderRadius: 999,
              borderCurve: 'continuous',
              backgroundColor: c.dangerSoft,
              opacity: pressed ? 0.76 : 1,
            },
          ]}
        >
          {stopping ? (
            <DelayedSpinner size="small" color={c.danger} />
          ) : (
            <Square size={10} strokeWidth={2.3} color={c.danger} fill={c.danger} />
          )}
          <Txt kind="meta" style={{ fontWeight: '600', color: c.danger }}>
            {stopping ? t('停止中', 'Stopping') : t('停止', 'Stop')}
          </Txt>
        </Pressable>
      </Animated.View>
    )
  }

  return {
    activity,
    stopping,
    canStop,
    triggerStop,
    stop: h.canStop && h.writable ? (submitting: boolean) => inlineStopButton(submitting) : undefined,
    bar: (
      <View
        style={[
          styles.row,
          { paddingHorizontal: 16, paddingTop: 4, paddingBottom: 2, justifyContent: 'space-between' },
        ]}
      >
        <Animated.View style={{ flexShrink: 1, transform: [{ scale: barSpring.scale }] }}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={join(activity.label || t('工作中', 'Working'), t('查看本轮详情', 'View turn details'))}
            hitSlop={{ top: 7, bottom: 7, left: 3, right: 3 }}
            {...press}
            onPressIn={() => {
              press.onPressIn?.()
              barSpring.onPressIn()
            }}
            onPressOut={barSpring.onPressOut}
            style={({ pressed }) => [
              styles.row,
              {
                flexShrink: 1,
                minHeight: 30,
                paddingHorizontal: 11,
                paddingVertical: 5,
                borderRadius: 999,
                borderCurve: 'continuous',
                backgroundColor: pressed ? c.hover : c.surface,
                borderWidth: StyleSheet.hairlineWidth,
                borderColor: activity.phase === 'tool' ? c.softLine : c.border,
                gap: 6,
              },
            ]}
          >
          {isWaiting ? (
            <View style={{ width: 7, height: 7, borderRadius: 3.5, backgroundColor: phaseColor }} />
          ) : (
            <ThinkingOrb size={14} color={phaseColor} />
          )}
          {isLive && activity.phase !== 'stopping' ? (
            <ShimmerLabel
              text={activity.label}
              fontSize={12.5}
              lineHeight={17}
              color={c.secondary}
              highlightColor={c.text}
            />
          ) : (
            <Txt kind="meta" numberOfLines={1} style={{ fontWeight: '500', color: phaseColor, flexShrink: 1 }}>
              {activity.label}
            </Txt>
          )}
          {isLive && !!elapsed && (
            <Txt kind="meta" style={{ color: c.muted, fontSize: 12, fontVariant: ['tabular-nums'] }}>
              {elapsed}
            </Txt>
          )}
          <ChevronRight size={13} strokeWidth={1.85} color={c.muted} />
          {h.status === 'online' && !h.canStop && (
            <Txt kind="meta" numberOfLines={1} style={{ flexShrink: 1 }}>
              {'· ' + t('更新电脑端可停止', 'Update Mac to stop')}
            </Txt>
          )}
          </Pressable>
        </Animated.View>
        {hasDraftContent && h.canStop && h.writable && inlineStopButton(false)}
      </View>
    ),
  }
}

function Delegation({ host: h, id, agent: x }: { host: Host; id: string; agent: Subagent }) {
  const { open } = useFlow()
  const { t } = useKit()
  const { busy, run } = useAction()
  const task = x.currentTaskId
  function confirm() {
    if (!task) return
    Alert.alert(
      t('取消这次委派？', 'Cancel delegation?'),
      join(h.label, x.name) +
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
    <SurfaceCard style={{ marginHorizontal: 20, marginTop: 8 }}>
      <Row
        inset={false}
        hideBorder={!(stage >= 2 && h.writable && x.cancellable && !!task)}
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
        <View style={{ alignItems: 'flex-end', padding: 10 }}>
          <Button
            variant="danger"
            icon={Square}
            label={t('取消委派', 'Cancel delegation')}
            busy={busy}
            onPress={confirm}
          />
        </View>
      )}
    </SurfaceCard>
  )
}

function RequestNotice({ h, page, answered }: { h: Host; page: ChatPage; answered?: string }) {
  const { t, c } = useKit()
  const { replace } = useFlow()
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
  const { t, c, dark, feedback, reduceMotion, notice } = useKit()
  const { hosts } = useDirectory()
  const flow = useFlow()
  const { width, height, fontScale } = useWindowDimensions()
  const extraPad = useReadingExtraPad()
  const [viewport, resize] = useState(height)
  const [controlHeight, measureControls] = useState(0)
  const [answered, acknowledge] = useState<string>()
  const [folded, remember] = useState<string>()
  const [recording, setRecording] = useState(false)
  const [composerPopover, setComposerPopover] = useState<ReactNode>(null)
  const [previewFile, setPreviewFile] = useState<FileLink | null>(null)
  const [memoryAttachment, setMemoryAttachment] = useState<{ name: string; content: string } | null>(null)
  const [runtimeOpen, setRuntimeOpen] = useState(false)
  const [keyboard, setKeyboard] = useState(Keyboard.isVisible())
  useFocusEffect(
    useCallback(() => {
      setKeyboard(Keyboard.isVisible())
      const showEvent = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow'
      const hideEvent = Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide'
      const shown = Keyboard.addListener(showEvent, () => setKeyboard(true))
      const hidden = Keyboard.addListener(hideEvent, () => setKeyboard(false))
      return () => {
        shown.remove()
        hidden.remove()
      }
    }, []),
  )
  const id = page.conversationId
  const chat = h.chats[id]
  const thread = useMemo(() => h.threads.find((x) => x.id === id), [h.threads, id])
  const botId = chat?.botId || thread?.botId
  const bot = useMemo(() => (botId ? h.bots.find((b) => b.id === botId) : undefined), [h.bots, botId])
  const tint = useMemo(
    () => (bot ? botTint(resolveBotColor(bot, hosts), bot.avatar || bot.id, dark) : undefined),
    [bot, hosts, dark],
  )
  const anchor = page.messageId
  const [error, fail] = useState('')
  const [olderError, setOlderError] = useState('')
  const [loading, load] = useState(true)
  const [menu, show] = useState(false)
  const readSeq = useRef(0)
  const contentHeightRef = useRef(0)
  const ticketedIdsRef = useRef(new Set<string>())
  const older = useAction()
  const scope = useMemo(() => JSON.stringify([h.key, h.environmentId, id]), [h.key, h.environmentId, id])
  const messages = useMemo(() => chat?.messages.slice().reverse() || [], [chat?.messages])
  const knownIdsRef = useRef<{ scope: string; seeded: boolean; ids: Set<string>; live: Map<string, number> }>({
    scope,
    seeded: false,
    ids: new Set(),
    live: new Map(),
  })
  if (knownIdsRef.current.scope !== scope) {
    knownIdsRef.current = { scope, seeded: false, ids: new Set(), live: new Map() }
  }
  useEffect(() => {
    setOlderError('')
    contentHeightRef.current = 0
    ticketedIdsRef.current.clear()
  }, [scope])
  // Seed initial loaded or cached messages so cold-open never plays entry motion,
  // while newly sent user turns and newly arrived live replies animate once only
  // (TTL prevents FlatList cell recycling from replaying entrance motion later).
  const nowMs = Date.now()
  if (!knownIdsRef.current.seeded && (!!chat || !loading)) {
    knownIdsRef.current.seeded = true
    for (const m of messages) knownIdsRef.current.ids.add(m.id)
  } else if (knownIdsRef.current.seeded) {
    for (const [liveId, ts] of knownIdsRef.current.live) {
      if (nowMs - ts > 2500) knownIdsRef.current.live.delete(liveId)
    }
    for (let i = 0; i < messages.length; i++) {
      const m = messages[i]!
      if (!knownIdsRef.current.ids.has(m.id)) {
        knownIdsRef.current.ids.add(m.id)
        if (i <= 1) knownIdsRef.current.live.set(m.id, nowMs)
      }
    }
  }
  const loadOlder = useCallback(() => {
    if (!chat?.hasMore || older.busy || h.status !== 'online') return
    setOlderError('')
    void older.run(
      () => mobile.older(h.key, id),
      (msg) => setOlderError(msg),
    )
  }, [chat?.hasMore, older, h.status, h.key, id])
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
    scope,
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
  const hasDraftContent = !!h.uploads[id]?.length || !!draftText(h, id).trim()
  const hasDraft = useCallback(() => !!h.uploads[id]?.length || !!draftText(h, id), [h, id])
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
    feedback('select')
    animateLayout(reduceMotion)
    Keyboard.dismiss()
    remember(key)
    activate((current) => (key === current ? undefined : key))
  }
  const { expanded: answering, selected, next } = requestSelection(keys, activeRequest, folded)
  const activePending = useMemo(
    () => relevant.find((_, i) => keys[i] === activeRequest),
    [relevant, keys, activeRequest],
  )
  // T3 Prompt Contract: structured questions replace the composer when open;
  // approvals stay stacked directly above the composer so steering remains live.
  const answeringInput = answering && activePending?.kind === 'input'
  const approvalActive = answering && !!activePending && activePending.kind !== 'input'

  const openMenu = useCallback(() => {
    Keyboard.dismiss()
    show(true)
  }, [])
  const checkAutoLoadOlder = useCallback(
    (offset: number, contentHeight: number, viewportHeight: number) => {
      if (
        shouldLoadOlderHistory({
          offset,
          contentHeight: contentHeight || contentHeightRef.current,
          viewportHeight,
          hasMore: !!chat?.hasMore,
          loading: older.busy || loading || !!olderError,
          online: h.status === 'online',
        })
      ) {
        loadOlder()
      }
    },
    [chat?.hasMore, older.busy, loading, olderError, h.status, loadOlder],
  )
  const turn = useTurnControls(
    h,
    id,
    chat?.runId,
    thread?.updatedAt || chat?.updatedAt,
    messages,
    pending,
    hasDraftContent,
    {
      statusNote: chat?.statusNote,
      retryStatus: chat?.retryStatus,
      compacting: chat?.compacting,
      cliConnectingAgent: chat?.cliConnectingAgent,
    },
    openMenu,
  )
  const visible = useMemo(
    () => conversationTickets(h, id),
    [h.key, h.deliveries, id, chat?.id, chat?.messages],
  )
  const accepted = useMemo(() => {
    const d = visible.find(({ delivery }) => delivery.state === 'accepted' && !delivery.error)?.delivery
    return d?.messageId && messages.find((m) => m.role === 'user')?.id === d.messageId ? d : undefined
  }, [visible, messages])
  // Track optimistic Ticket messageIds so when a Ticket transitions into a
  // committed MessageRow it doesn't replay a second entrance pop.
  for (const { delivery: d, mirrored } of visible) {
    if (d.messageId && !mirrored) ticketedIdsRef.current.add(d.messageId)
  }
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
  const stale = freshness(h, t)
  const narrowHeading = width < 360 || fontScale > 1.25
  const sub = narrowHeading
    ? join(h.label, stale)
    : join(owner !== title && owner, h.label, stale || (agent !== 'Kivio Agent' && agent))
  const tools = (initial: 'files' | 'diff' | 'terminal' | 'output' | 'preview') => {
    show(false)
    flow.open({ name: 'tools', hostId: h.key, id, initial })
  }
  const jumpPillVisible = Boolean(mark && !keyboard)
  const jumpFabVisible = Boolean(mark && keyboard && !answeringInput)
  const jumpPill = usePresence(jumpPillVisible, reduceMotion)
  const jumpFab = usePresence(jumpFabVisible, reduceMotion)
  const missedPill = usePresence(Boolean(missed), reduceMotion)
  const jumpPillSpring = useScalePress(reduceMotion, 0.97)
  const missedPillSpring = useScalePress(reduceMotion, 0.97)

  const replyImageCtx = useMemo(
    () => ({ hostId: h.key, conversationId: id, online: h.status === 'online' }),
    [h.key, id, h.status],
  )
  const compactionByMessageId = useMemo(() => {
    const map = new Map<string, CompactionMarker>()
    for (const marker of chat?.compactions ?? []) {
      if (marker.afterMessageId) map.set(marker.afterMessageId, marker)
    }
    return map
  }, [chat?.compactions])
  const hostRef = useRef(h)
  hostRef.current = h
  const timelineRef = useRef(timeline)
  timelineRef.current = timeline
  const archivedRef = useRef(Boolean(chat?.archived))
  archivedRef.current = Boolean(chat?.archived)
  const runIdRef = useRef(chat?.runId)
  runIdRef.current = chat?.runId

  const handleSendPrompt = useCallback(
    (prompt: string) => {
      const clean = prompt.trim()
      if (!clean) return
      const currentHost = hostRef.current
      if (currentHost.status === 'online' && currentHost.writable && !archivedRef.current && !runIdRef.current) {
        feedback('confirm')
        timelineRef.current.jumpLatest(!reduceMotion)
        void mobile.send(currentHost.key, id, clean).catch((e) => notice(problem(e, t)))
        return
      }
      feedback('select')
      const current = draftText(currentHost, id)
      const next = current.trim() ? `${current.trimEnd()}\n\n${clean}` : clean
      void mobile.draft(currentHost.key, id, next).catch(() => {})
      notice(t('已填入输入框', 'Added to input'))
    },
    [h.key, id, feedback, reduceMotion, notice, t],
  )
  const handleQuote = useCallback(
    (content: string) => {
      const cleaned = content.replace(/\r\n?/g, '\n').trim()
      if (!cleaned) return
      const rawLines = cleaned.split('\n')
      let excerpt = rawLines.slice(0, 5).join('\n')
      if (excerpt.length > 260) excerpt = excerpt.slice(0, 257).trimEnd() + '…'
      else if (rawLines.length > 5) excerpt += '\n…'
      const quoted = excerpt
        .split('\n')
        .map((line) => `> ${line}`)
        .join('\n')
      const currentHost = hostRef.current
      const current = draftText(currentHost, id)
      const next = current.trim() ? `${current.trimEnd()}\n\n${quoted}\n\n` : `${quoted}\n\n`
      feedback('select')
      void mobile.draft(currentHost.key, id, next).catch(() => {})
      notice(t('已引用到输入框', 'Quoted to input'))
    },
    [h.key, id, feedback, notice, t],
  )

  const item = useCallback(
    ({ item: m, index }: { item: Message; index: number }) => {
      const enteredAt = knownIdsRef.current.live.get(m.id)
      const animateEntry =
        enteredAt != null &&
        Date.now() - enteredAt < 1200 &&
        !(m.role === 'user' && ticketedIdsRef.current.has(m.id))
      return (
        <MessageRow
          m={m}
          gap={messageGap(m.role, messages[index + 1]?.role)}
          id={id}
          online={h.status === 'online'}
          bot={bot}
          botInk={tint?.ink}
          isBot={!!botId}
          hostId={h.key}
          highlight={highlight && anchor === m.id}
          receipt={m.role === 'user' && m.id === accepted?.messageId ? accepted : undefined}
          compaction={compactionByMessageId.get(m.id)}
          showProgress={!!m.streaming && !chat?.runId}
          liveActivity={m.streaming ? turn.activity : undefined}
          animateEntry={animateEntry}
          onOpenFile={setPreviewFile}
          onOpenMemoryAttachment={setMemoryAttachment}
          onSendPrompt={handleSendPrompt}
          onQuote={!chat?.archived ? handleQuote : undefined}
        />
      )
    },
    [
      id,
      h.key,
      h.status,
      anchor,
      highlight,
      bot,
      tint?.ink,
      botId,
      accepted,
      compactionByMessageId,
      chat?.runId,
      chat?.archived,
      turn.activity,
      messages,
      handleSendPrompt,
      handleQuote,
    ],
  )
  // Avoid stacking a duplicate floating status pill right below an already-visible
  // in-stream Thinking / ActiveTool / Retry / Compacting indicator at the bottom.
  const inlineIndicatorVisible =
    !mark &&
    !hasDraftContent &&
    h.canStop &&
    (turn.activity.phase === 'thinking' ||
      turn.activity.phase === 'tool' ||
      turn.activity.phase === 'retry' ||
      turn.activity.phase === 'compacting' ||
      turn.activity.phase === 'connecting')

  const headerLeading = bot ? (
    <View
      style={[
        styles.centered,
        {
          width: 30,
          height: 30,
          borderRadius: 10,
          borderCurve: 'continuous',
          backgroundColor: tint?.halo ?? c.surface,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
        },
      ]}
    >
      <BotFace bot={bot} size={20} />
    </View>
  ) : owner && owner !== title ? (
    <ProjectBadge name={owner} size={26} />
  ) : undefined
  const statusDot =
    h.status === 'online'
      ? c.success
      : h.status === 'connecting' || h.status === 'approval'
        ? c.sky
        : h.status === 'offline'
          ? c.muted
          : c.danger

  return (
    <>
      <Header
        title={title}
        subtitle={sub}
        subtitleDot={statusDot}
        subtitleEllipsizeMode={narrowHeading ? 'middle' : 'tail'}
        leading={headerLeading}
        onBack={flow.back}
        onTitle={botId ? () => flow.open({ name: 'bot', hostId: h.key, id: botId }) : openMenu}
        right={
          <HeaderActionPill>
            <HostAction host={h} compact />
            <IconButton icon={Ellipsis} size={18} compact color={c.text} label={t('更多', 'More')} onPress={openMenu} />
          </HeaderActionPill>
        }
      />
      {!!error && (
        <View style={{ paddingHorizontal: 20 + extraPad, paddingVertical: 6 }}>
          <Button label={error + ' · ' + t('重试', 'Retry')} variant="secondary" onPress={read} />
        </View>
      )}
      <View style={{ flex: 1 }} onLayout={(e) => resize(e.nativeEvent.layout.height)}>
        <View style={{ flex: 1 }}>
          <TopSyncBar visible={loading && !!chat} />
          {missedPill.mounted && (
            <Animated.View
              pointerEvents={missed ? 'box-none' : 'none'}
              style={{
                position: 'absolute',
                top: 8,
                left: 0,
                right: 0,
                zIndex: 14,
                alignItems: 'center',
                opacity: missedPill.progress,
                transform: [
                  {
                    translateY: missedPill.progress.interpolate({
                      inputRange: [0, 1],
                      outputRange: [-8, 0],
                    }),
                  },
                  {
                    scale: Animated.multiply(
                      missedPill.progress.interpolate({
                        inputRange: [0, 1],
                        outputRange: [0.96, 1],
                      }),
                      missedPillSpring.scale,
                    ),
                  },
                ],
              }}
            >
              <Pressable
                accessibilityRole="button"
                hitSlop={{ top: 6, bottom: 6, left: 6, right: 6 }}
                accessibilityLabel={
                  anchor
                    ? t('重新定位原消息', 'Locate original message')
                    : t('恢复上次阅读位置', 'Restore reading position')
                }
                onPressIn={missedPillSpring.onPressIn}
                onPressOut={missedPillSpring.onPressOut}
                onPress={() => {
                  feedback('select')
                  timeline.retry()
                }}
                style={({ pressed }) => [
                  styles.row,
                  {
                    height: 34,
                    paddingHorizontal: 14,
                    borderRadius: 999,
                    borderCurve: 'continuous',
                    backgroundColor: pressed ? c.hover : c.elevated,
                    borderWidth: StyleSheet.hairlineWidth,
                    borderColor: c.border,
                    boxShadow: `0 6px 18px -6px ${c.shadowStrong}, 0 1px 3px ${c.shadow}`,
                  },
                ]}
              >
                <Txt kind="meta" style={{ fontSize: 12.5, fontWeight: '600', color: c.accent }}>
                  {anchor
                    ? t('重新定位原消息', 'Locate original message')
                    : t('恢复上次阅读位置', 'Restore reading position')}
                </Txt>
              </Pressable>
            </Animated.View>
          )}
          <ReplyFileHandlerContext.Provider value={setPreviewFile}>
            <ReplyImageContext.Provider value={replyImageCtx}>
              <FlatList
              ref={ref}
            inverted
            style={{ flex: 1, opacity: timeline.settling ? 0 : 1 }}
            contentContainerStyle={{
              flexGrow: 1,
              justifyContent: 'flex-end',
              paddingVertical: 10,
              paddingHorizontal: extraPad,
            }}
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
            onScrollEndDrag={({ nativeEvent }) => {
              timeline.moving.current = false
              checkAutoLoadOlder(
                nativeEvent.contentOffset.y,
                nativeEvent.contentSize.height,
                nativeEvent.layoutMeasurement.height,
              )
            }}
            onMomentumScrollBegin={() => {
              timeline.moving.current = true
            }}
            onMomentumScrollEnd={({ nativeEvent }) => {
              timeline.moving.current = false
              checkAutoLoadOlder(
                nativeEvent.contentOffset.y,
                nativeEvent.contentSize.height,
                nativeEvent.layoutMeasurement.height,
              )
            }}
            maxToRenderPerBatch={6}
            updateCellsBatchingPeriod={40}
            initialNumToRender={10}
            windowSize={7}
            keyboardShouldPersistTaps="handled"
            keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
            contentInsetAdjustmentBehavior="never"
            automaticallyAdjustKeyboardInsets={false}
            onContentSizeChange={(_, nextHeight) => {
              contentHeightRef.current = nextHeight
            }}
            onScroll={({ nativeEvent }) => {
              timeline.scroll(nativeEvent.contentOffset.y, nativeEvent.layoutMeasurement.height)
              checkAutoLoadOlder(
                nativeEvent.contentOffset.y,
                nativeEvent.contentSize.height,
                nativeEvent.layoutMeasurement.height,
              )
            }}
            scrollEventThrottle={64}
            ListFooterComponent={
              <>
                {chat?.warning && (
                  <Txt style={{ color: c.danger, paddingHorizontal: 20, paddingVertical: 12 }}>
                    {chat.warning}
                  </Txt>
                )}
                {older.busy && <OlderHistorySkeleton />}
                {!older.busy && chat?.hasMore && (
                  <View style={{ paddingHorizontal: 20, paddingVertical: 8 }}>
                    <Button
                      label={
                        olderError
                          ? olderError + ' · ' + t('重试', 'Retry')
                          : t('查看更早的消息', 'Load older messages')
                      }
                      variant={olderError ? 'secondary' : 'plain'}
                      disabled={h.status !== 'online'}
                      onPress={loadOlder}
                    />
                  </View>
                )}
              </>
            }
            ListHeaderComponent={
              <>
                {loading && !chat && <ChatSkeleton />}
                {!loading && !chat && h.status === 'offline' && !pending.length && (
                  <Empty
                    icon={MessageCircle}
                    title={t('本机暂无对话记录', 'No local history')}
                    body={t('可以先写草稿，重新连接后继续。', 'You can draft a message while offline.')}
                  />
                )}
                {chat && !messages.length && !loading && !pending.length && !chat.runId && !visible.length && (
                  <Empty icon={MessageCircle} title={t('开始对话', 'Start a conversation')} />
                )}
                {visible.map(
                  ({ delivery: d, mirrored }) =>
                    d !== accepted && (
                      <Ticket key={d.id} hostKey={h.key} writable={h.writable} d={d} mirrored={mirrored} />
                    ),
                )}
                {chat?.subagents.map((x) => (
                  <Delegation key={JSON.stringify([x.id, x.currentTaskId])} host={h} id={id} agent={x} />
                ))}
                {turn.activity.needsHeaderIndicator && (
                  <View style={{ paddingHorizontal: 20, paddingTop: 12, paddingBottom: 4 }}>
                    <LiveTurnIndicator
                      label={turn.activity.label}
                      detail={turn.activity.detail}
                      since={thread?.updatedAt || chat?.updatedAt}
                      retryAtMs={turn.activity.retryAtMs}
                      color={
                        turn.activity.phase === 'retry'
                          ? c.warning
                          : turn.activity.phase === 'compacting' || turn.activity.phase === 'connecting'
                            ? c.indigo
                            : (tint?.ink ?? c.accent)
                      }
                    />
                  </View>
                )}
                {(!!page.fromEvent || !!page.interactionId) && !relevant.length && (
                  <RequestNotice h={h} page={page} answered={answered} />
                )}
                {!!anchor && !requestVisible && !loading && !exists && (
                  <Txt kind="meta" style={{ paddingHorizontal: 20, paddingVertical: 12 }}>
                    {t(
                      '原消息已删除或不在当前窗口。',
                      'The original message was removed or is outside this window.',
                    )}
                  </Txt>
                )}
              </>
            }
            />
            </ReplyImageContext.Provider>
          </ReplyFileHandlerContext.Provider>
          {jumpFab.mounted && (
            <Animated.View
              pointerEvents={jumpFabVisible ? 'box-none' : 'none'}
              style={{
                position: 'absolute',
                bottom: 6,
                end: 16 + extraPad,
                opacity: jumpFab.progress,
                transform: [
                  {
                    translateY: jumpFab.progress.interpolate({
                      inputRange: [0, 1],
                      outputRange: [10, 0],
                    }),
                  },
                  {
                    scale: jumpFab.progress.interpolate({
                      inputRange: [0, 1],
                      outputRange: [0.94, 1],
                    }),
                  },
                ],
              }}
            >
              <IconButton
                icon={ArrowDown}
                fill={c.surface}
                label={jumpLabel}
                onPress={() => {
                  feedback('select')
                  timeline.jumpLatest(!reduceMotion)
                }}
              />
            </Animated.View>
          )}
          {jumpPill.mounted && (
            <Animated.View
              pointerEvents={jumpPillVisible ? 'box-none' : 'none'}
              style={{
                position: 'absolute',
                bottom: 10,
                alignSelf: 'center',
                maxWidth: '90%',
                opacity: jumpPill.progress,
                transform: [
                  {
                    translateY: jumpPill.progress.interpolate({
                      inputRange: [0, 1],
                      outputRange: [10, 0],
                    }),
                  },
                  {
                    scale: Animated.multiply(
                      jumpPill.progress.interpolate({
                        inputRange: [0, 1],
                        outputRange: [0.95, 1],
                      }),
                      jumpPillSpring.scale,
                    ),
                  },
                ],
              }}
            >
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={jumpLabel}
                hitSlop={{ top: 6, bottom: 6, left: 6, right: 6 }}
                onPressIn={jumpPillSpring.onPressIn}
                onPressOut={jumpPillSpring.onPressOut}
                onPress={() => {
                  feedback('select')
                  timeline.jumpLatest(!reduceMotion)
                }}
                style={({ pressed }) => [
                  styles.row,
                  {
                    height: 34,
                    paddingHorizontal: 13,
                    borderRadius: 17,
                    borderCurve: 'continuous',
                    gap: 5,
                    backgroundColor: pressed ? c.hover : c.card,
                    borderWidth: StyleSheet.hairlineWidth,
                    borderColor: c.border,
                    boxShadow: `0 8px 22px -8px ${c.shadowStrong}, 0 1px 4px ${c.shadow}`,
                  },
                ]}
              >
                <ArrowDown size={14} strokeWidth={2.1} color={c.text} />
                <Txt kind="meta" style={{ color: c.text, fontSize: 12.5, fontWeight: '600' }}>
                  {jumpLabel}
                </Txt>
              </Pressable>
            </Animated.View>
          )}
          {composerPopover && (
            <View
              pointerEvents="box-none"
              style={{
                position: 'absolute',
                left: 16 + extraPad,
                right: 16 + extraPad,
                bottom: 6,
                zIndex: 20,
              }}
            >
              {composerPopover}
            </View>
          )}
        </View>
        <View
          style={{ paddingHorizontal: extraPad }}
          onLayout={(event) => measureControls(event.nativeEvent.layout.height)}
        >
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
          {!relevant.length && (
            <WorkProgressStrip todos={chat?.todos} plan={chat?.plan} goal={chat?.goal} />
          )}
          {!relevant.length && !inlineIndicatorVisible && turn.bar}
        </View>
        <View style={answeringInput ? { display: 'none' } : undefined}>
          <ComposerPopoverContext.Provider value={setComposerPopover}>
            <Composer
              host={h}
              id={id}
              viewport={answeringInput ? viewport : Math.max(0, viewport - controlHeight)}
              recording={recording}
              onRecordingChange={setRecording}
              onStop={turn.triggerStop}
              canStop={turn.canStop}
              stopping={!!turn.stopping}
              approvalActive={approvalActive}
              onOpenInfo={openMenu}
              onSent={() => timeline.jumpLatest(!reduceMotion)}
            />
          </ComposerPopoverContext.Provider>
        </View>
      </View>
      {menu && (
        <Sheet title={title} close={() => show(false)}>
          <View style={styles.pad}>
            <SurfaceCard style={{ padding: 14, gap: 10 }}>
              <View style={{ gap: 2 }}>
                <Txt kind="meta">{t('对话来源', 'Conversation source')}</Txt>
                <Txt kind="label" selectable>
                  {join(owner !== title && owner, h.label, agent, chat?.model, chat?.reasoningEffort)}
                </Txt>
              </View>
              {chat?.contextUsage && <ContextUsageCard usage={chat.contextUsage} />}
              {!!chat?.runId && (
                <View style={[styles.row, { justifyContent: 'space-between', paddingTop: 4 }]}>
                  <Txt kind="meta">{t('当前状态', 'Current status')}</Txt>
                  {turn.activity.phase !== 'idle' && turn.activity.phase !== 'approval' && turn.activity.phase !== 'question' ? (
                    <LiveTurnIndicator
                      label={turn.activity.label}
                      since={thread?.updatedAt || chat?.updatedAt}
                      color={turn.activity.phase === 'tool' ? c.sky : c.accent}
                      compact
                    />
                  ) : (
                    <RunStatus
                      value={pending.length ? 'Waiting' : 'Working'}
                      since={pending.length ? undefined : thread?.updatedAt || chat?.updatedAt}
                    />
                  )}
                </View>
              )}
              {!!chat?.cwd && (
                <View style={{ gap: 2, paddingTop: 2 }}>
                  <Txt kind="meta">{t('工作目录', 'Working directory')}</Txt>
                  <Txt kind="mono" selectable style={{ color: c.secondary }}>
                    {chat.cwd}
                  </Txt>
                </View>
              )}
            </SurfaceCard>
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
              <Section title={t('开发与文件', 'Workspace tools')} />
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
          <Section title={t('会话操作', 'Actions')} />
          {!botId && !chat?.archived && h.status === 'online' && h.writable && !!mobile.setRuntime && (
            <Row
              icon={Cpu}
              title={t('切换代理与模型', 'Switch agent & model')}
              subtitle={join(
                agent,
                chat?.model,
                chat?.reasoningEffort,
                chat?.runId ? t('运行中', 'Running') : undefined,
              )}
              onPress={() => {
                show(false)
                setRuntimeOpen(true)
              }}
            />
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
      {runtimeOpen && (
        <RuntimePickerSheet
          host={h}
          conversationId={id}
          projectId={chat?.projectId || thread?.projectId}
          currentAgentId={chat?.agentId}
          currentAgentName={agent}
          currentModel={chat?.model}
          currentReasoning={chat?.reasoningEffort}
          runtimeLocked={chat?.runtimeLocked}
          running={Boolean(chat?.runId)}
          close={() => setRuntimeOpen(false)}
        />
      )}
      {memoryAttachment && (
        <Sheet title={memoryAttachment.name} close={() => setMemoryAttachment(null)}>
          <View style={[styles.pad, { gap: 12 }]}>
            <View style={[styles.row, { justifyContent: 'flex-end' }]}>
              <Button
                variant="secondary"
                icon={Copy}
                label={t('复制内容', 'Copy text')}
                onPress={() => {
                  Clipboard.setStringAsync(memoryAttachment.content)
                    .then(() => {
                      feedback('confirm')
                      notice(t('已复制内容', 'Content copied'))
                    })
                    .catch(() => notice(t('复制失败', 'Could not copy')))
                }}
              />
            </View>
            <SurfaceCard style={{ padding: 14 }}>
              <Txt selectable style={{ lineHeight: 21 }}>
                {memoryAttachment.content}
              </Txt>
            </SurfaceCard>
          </View>
        </Sheet>
      )}
      {previewFile && (
        <FilePreviewSheet
          host={h}
          conversationId={id}
          initialLink={previewFile}
          onClose={() => setPreviewFile(null)}
          onOpenInTools={({ filePath, folderPath }) =>
            flow.open({
              name: 'tools',
              hostId: h.key,
              id,
              initial: 'files',
              initialPath: filePath,
              initialFolder: folderPath,
            })
          }
        />
      )}
    </>
  )
}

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
      <Txt kind="meta" style={{ paddingHorizontal: 20, paddingVertical: 8 }}>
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
