import { corners } from './corners'
import { memo, useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { ActivityIndicator, Animated, Easing, StyleSheet, View } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeftRight,
  ArrowRight,
  ArrowUpRight,
  Check,
  ChevronRight,
  Clock,
  Copy,
  FileSearch,
  GitBranch,
  GitFork,
  Globe,
  Info,
  Link2,
  ListChecks,
  MessageCircle,
  MessageSquarePlus,
  SlidersHorizontal,
  StopCircle,
  Webhook,
  Zap,
  type LucideIcon,
} from 'lucide-react-native'
import { mobile } from '../core'
import { formatAgentName } from '../core/decode'
import type {
  AgentHandoff,
  AgentIdentity,
  Bot,
  Collaboration,
  ConversationLinkOrigin,
  ConversationMovedTo,
  DegradedAnswer,
  ForkOrigin,
  Host,
  TurnModelTransition,
} from '../core/types'
import {
  isRawCollaborationPurpose,
  isRemoteBotConversationId,
  resolveBotAcrossHosts,
  resolveBotCallPillModel,
  resolveBotTurnPillModel,
  resolveBotWorkReplyPillModel,
  resolveHostByEnvironmentId,
} from './delegationUi'
import { formatTurnModelDelta, shortModelLabel } from './conversationLayout'
import type { ParsedBotTurn } from './botTurn'
import type {
  BotCallReceiptData,
  BotWorkReplyReceiptData,
  McpActionReceiptData,
  ScheduleReceiptData,
  ScheduleReceiptPhase,
  ScheduleTimelineAction,
} from './mcpReceipts'
import { FocusablePressable as Pressable } from './gestures'
import { BotGlyph as BotIcon } from './glyphs'
import { BotFace } from './home'
import { ThinkingOrb, useMotionActive } from './chatLoading'
import { sanitizeStatusText } from './streamMotion'
import { Button, Sheet, SurfaceCard, Txt, styles, useKit, useScalePress } from './kit'
import { RunStatus, stamp } from './flow'
import { Reply } from './reply'

const HIT_SLOP_PILL = { top: 8, bottom: 8, left: 8, right: 8 } as const

const centeredStyles = StyleSheet.create({
  outer: {
    width: '100%',
    alignItems: 'center',
    paddingHorizontal: 16,
  },
  outerStandalone: {
    paddingVertical: 6,
  },
  outerStacked: {
    paddingVertical: 2.5,
  },
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 5,
    minHeight: 25,
    maxWidth: '94%',
    paddingVertical: 3,
    paddingHorizontal: 10,
    borderRadius: corners.pill,
    borderCurve: 'continuous',
  },
  pillText: {
    fontSize: 12,
    lineHeight: 18,
    fontWeight: '500',
    flexShrink: 1,
    minWidth: 0,
  },
  pillEntity: {
    fontSize: 12,
    lineHeight: 18,
    fontWeight: '600',
    flexShrink: 1,
    minWidth: 0,
  },
  pillMeta: {
    fontSize: 12,
    lineHeight: 18,
    fontWeight: '500',
    flexShrink: 0,
    minWidth: 0,
  },
  errorLine: {
    fontSize: 11.5,
    lineHeight: 16.5,
    textAlign: 'center',
    maxWidth: '90%',
    marginTop: 4,
  },
  dividerWrap: {
    width: '100%',
    paddingHorizontal: 16,
    paddingTop: 10,
    paddingBottom: 4,
  },
  dividerRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    width: '100%',
  },
  hairline: {
    flex: 1,
    minWidth: 16,
    height: StyleSheet.hairlineWidth,
  },
  kanbanCard: {
    borderRadius: corners.inset,
    borderCurve: 'continuous',
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 12,
    paddingVertical: 10,
    gap: 6,
  },
  kanbanBadge: {
    width: 20,
    height: 20,
    borderRadius: corners.icon,
    borderCurve: 'continuous',
    alignItems: 'center',
    justifyContent: 'center',
    flexShrink: 0,
  },
  degradedCard: {
    borderRadius: corners.inset,
    borderCurve: 'continuous',
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 12,
    paddingVertical: 9,
    gap: 4,
  },
  steerRow: {
    alignSelf: 'flex-end',
    maxWidth: '84%',
    borderRadius: corners.field,
    borderCurve: 'continuous',
    borderWidth: StyleSheet.hairlineWidth,
    paddingHorizontal: 12,
    paddingVertical: 7,
    gap: 2,
  },
})

export function resolveBotFromList(
  bots: readonly Bot[] | undefined,
  ref?: { id?: string; name?: string; homeConversationId?: string },
): Bot | undefined {
  if (!bots?.length || !ref) return undefined
  if (ref.id) {
    const cleanId = ref.id.replace(/^@+/, '').trim()
    const byId = bots.find((b) => b.id === cleanId)
    if (byId) return byId
  }
  if (ref.homeConversationId) {
    const byHome = bots.find((b) => b.homeConversationId === ref.homeConversationId)
    if (byHome) return byHome
  }
  if (ref.name) {
    const cleanName = ref.name.replace(/^@+/, '').trim().toLowerCase()
    if (cleanName) {
      return bots.find((b) => b.name.trim().toLowerCase() === cleanName || b.id.toLowerCase() === cleanName)
    }
  }
  return undefined
}

/**
 * Shared Grok-bot / T3 Code style centered timeline pill.
 * Interactive pills carry a subtle hairline surface border and `hitSlop`;
 * static notices stay whisper-quiet and borderless.
 */
export const CenteredTimelinePill = memo(function CenteredTimelinePill({
  icon: Icon,
  leading,
  prefix,
  entity,
  suffix,
  tone = 'default',
  interactive = false,
  showChevron = false,
  errorDetail,
  compactStack = false,
  onPress,
  accessibilityLabel,
}: {
  icon?: LucideIcon
  leading?: ReactNode
  prefix?: string
  entity?: string
  suffix?: string
  tone?: 'default' | 'danger' | 'warning' | 'success'
  interactive?: boolean
  showChevron?: boolean
  errorDetail?: string
  compactStack?: boolean
  onPress?: () => void
  accessibilityLabel?: string
}) {
  const { c, dark, feedback, reduceMotion } = useKit()
  const canPress = Boolean(interactive && onPress)
  const spring = useScalePress(reduceMotion, 0.975, !canPress)

  const isDanger = tone === 'danger'
  const isWarning = tone === 'warning'
  const isSuccess = tone === 'success'

  const iconColor = isDanger ? c.danger : isWarning ? c.warning : isSuccess ? c.success : c.muted
  const prefixColor = isDanger ? c.danger : isWarning ? c.warning : c.muted
  const entityColor = isDanger ? c.danger : c.text
  const suffixColor = isDanger ? c.danger : isWarning ? c.warning : c.muted

  const bgColor = isDanger
    ? c.dangerSoft
    : isWarning
      ? dark
        ? 'rgba(251, 191, 36, 0.14)'
        : 'rgba(217, 119, 6, 0.09)'
      : canPress
        ? c.surface
        : 'transparent'

  const borderColor = isDanger
    ? dark
      ? 'rgba(248, 113, 113, 0.34)'
      : 'rgba(220, 38, 38, 0.24)'
    : isWarning
      ? dark
        ? 'rgba(251, 191, 36, 0.32)'
        : 'rgba(217, 119, 6, 0.22)'
      : canPress
        ? c.border
        : 'transparent'

  const showBorder = canPress || isDanger || isWarning

  const label = accessibilityLabel || [prefix, entity, suffix].filter(Boolean).join(' ')

  const inner = (
    <>
      {leading ? (
        <View style={{ flexShrink: 0, justifyContent: 'center', alignItems: 'center' }}>{leading}</View>
      ) : Icon ? (
        <Icon size={12.5} strokeWidth={1.85} color={iconColor} />
      ) : null}
      {!!prefix && (
        <Txt
          kind="meta"
          numberOfLines={1}
          ellipsizeMode="tail"
          style={[centeredStyles.pillMeta, { color: prefixColor, flexShrink: entity ? 0 : 1 }]}
        >
          {prefix}
        </Txt>
      )}
      {!!entity && (
        <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={[centeredStyles.pillEntity, { color: entityColor }]}>
          {entity}
        </Txt>
      )}
      {!!suffix && (
        <Txt
          kind="meta"
          numberOfLines={1}
          ellipsizeMode="tail"
          style={[centeredStyles.pillMeta, { color: suffixColor, opacity: isDanger ? 1 : 0.85 }]}
        >
          {suffix}
        </Txt>
      )}
      {showChevron && canPress && <ChevronRight size={12} strokeWidth={2} color={iconColor} />}
    </>
  )

  return (
    <View style={[centeredStyles.outer, compactStack ? centeredStyles.outerStacked : centeredStyles.outerStandalone]}>
      {canPress ? (
        <Animated.View style={{ maxWidth: '100%', alignItems: 'center', transform: [{ scale: spring.scale }] }}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={label}
            hitSlop={HIT_SLOP_PILL}
            onPressIn={spring.onPressIn}
            onPressOut={spring.onPressOut}
            onPress={() => {
              feedback('select')
              onPress?.()
            }}
            style={({ pressed }) => [
              centeredStyles.pill,
              {
                backgroundColor: pressed ? c.hover : bgColor,
                borderWidth: showBorder ? StyleSheet.hairlineWidth : 0,
                borderColor,
              },
            ]}
          >
            {inner}
          </Pressable>
        </Animated.View>
      ) : (
        <View
          accessibilityRole="text"
          accessibilityLabel={label}
          style={[
            centeredStyles.pill,
            {
              backgroundColor: bgColor,
              borderWidth: showBorder ? StyleSheet.hairlineWidth : 0,
              borderColor,
            },
          ]}
        >
          {inner}
        </View>
      )}
      {!!errorDetail && (
        <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" selectable style={[centeredStyles.errorLine, { color: c.danger }]}>
          {sanitizeStatusText(errorDetail)}
        </Txt>
      )}
    </View>
  )
})

function PulsingEmeraldDot({ color }: { color: string }) {
  const active = useMotionActive(true)
  const [pulse] = useState(() => new Animated.Value(0.45))

  useEffect(() => {
    if (!active) {
      pulse.setValue(0.85)
      return
    }
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(pulse, {
          toValue: 1,
          duration: 850,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(pulse, {
          toValue: 0.35,
          duration: 850,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]),
    )
    loop.start()
    return () => loop.stop()
  }, [active, pulse])

  return (
    <Animated.View
      pointerEvents="none"
      style={{
        width: 7,
        height: 7,
        borderRadius: corners.pill,
        backgroundColor: color,
        opacity: pulse,
      }}
    />
  )
}

/**
 * Three-state non-expandable centered status row for `[Kivio Bot: first-run setup]`.
 * Never reveals internal `setup.json` bootstrap instructions.
 */
export const BotSetupStatusRow = memo(function BotSetupStatusRow({
  isTrailing,
  activeRun,
}: {
  isTrailing: boolean
  activeRun: boolean
}) {
  const { c, t } = useKit()

  if (isTrailing && activeRun) {
    return (
      <CenteredTimelinePill
        leading={<PulsingEmeraldDot color={c.success} />}
        prefix={t('正在完成初始引导…', 'Completing initial setup…')}
      />
    )
  }

  if (isTrailing && !activeRun) {
    return (
      <CenteredTimelinePill
        icon={AlertTriangle}
        tone="warning"
        prefix={t('初始引导未完成 · 发消息继续', 'Setup incomplete · send to continue')}
      />
    )
  }

  return (
    <CenteredBoundaryDivider
      icon={Check}
      iconColor={c.success}
      label={t('已完成初始建档引导', 'Initial setup complete')}
    />
  )
})

/**
 * Compact amber-tinted Kanban wakeup/follow-up card.
 * Strips all HTML comments and collapses when body exceeds 5 lines.
 */
export const KanbanWakeupCard = memo(function KanbanWakeupCard({
  header,
  lines,
}: {
  header: string
  lines: string[]
}) {
  const { c, dark, t, feedback } = useKit()
  const [expanded, setExpanded] = useState(false)
  const body = lines.join('\n').trim()
  const collapsible = lines.length > 5 || body.length > 240
  const displayedBody = collapsible && !expanded ? lines.slice(0, 5).join('\n') : body

  const amberBg = dark ? 'rgba(245, 158, 11, 0.11)' : 'rgba(254, 243, 199, 0.58)'
  const amberBorder = dark ? 'rgba(245, 158, 11, 0.28)' : 'rgba(217, 119, 6, 0.25)'
  const amberBadgeBg = dark ? 'rgba(245, 158, 11, 0.20)' : 'rgba(217, 119, 6, 0.13)'
  const amberInk = dark ? '#fbbf24' : '#92400e'

  return (
    <View style={[centeredStyles.kanbanCard, { backgroundColor: amberBg, borderColor: amberBorder }]}>
      <View style={[styles.row, { gap: 8 }]}>
        <View style={[centeredStyles.kanbanBadge, { backgroundColor: amberBadgeBg }]}>
          <ListChecks size={12} strokeWidth={2} color={amberInk} />
        </View>
        <Txt
          kind="meta"
          numberOfLines={1}
          ellipsizeMode="tail"
          style={{ flex: 1, minWidth: 0, fontSize: 12.5, lineHeight: 17, fontWeight: '600', color: amberInk }}
        >
          {header}
        </Txt>
      </View>
      {!!displayedBody && (
        <Txt
          kind="meta"
          selectable
          numberOfLines={collapsible && !expanded ? 5 : undefined}
          style={{ paddingLeft: 28, fontSize: 12.5, lineHeight: 18.5, color: c.text }}
        >
          {displayedBody}
        </Txt>
      )}
      {collapsible && (
        <View style={{ alignItems: 'flex-end' }}>
          <Pressable
            accessibilityRole="button"
            hitSlop={HIT_SLOP_PILL}
            onPress={() => {
              feedback('select')
              setExpanded((v) => !v)
            }}
          >
            <Txt kind="meta" style={{ fontSize: 11.5, fontWeight: '600', color: amberInk }}>
              {expanded ? t('收起', 'Show less') : t('展开全部', 'Show more')}
            </Txt>
          </Pressable>
        </View>
      )}
    </View>
  )
})

type ExchangeSeedMessage = {
  id?: string
  sender: 'owner' | 'peer'
  senderName?: string
  subject?: string
  body?: string
  createdAt?: number
  status?: string
  error?: string
}

type ExchangeBubble = {
  key: string
  fromOwner: boolean
  senderBot?: Bot
  senderName: string
  subject?: string
  body: string
  createdAt?: number
  status?: string
  error?: string
}

function cleanExchangeSubject(subject?: string): string | undefined {
  const trimmed = subject?.trim()
  if (!trimmed || isRawCollaborationPurpose(trimmed)) return undefined
  return trimmed
}

/**
 * Desktop-parity `[<BotFace A> Bot A ⇆ <BotFace B> Bot B]` Bot↔Bot DM exchange sheet.
 * Loads chronological history via `bot_dm_page` when online and merges/falls back to
 * `seedMessage` so the sheet never opens empty offline or before a peer host restarts.
 */
const BotExchangeSheet = memo(function BotExchangeSheet({
  hostKey,
  online = false,
  ownerBot,
  ownerName,
  peerBot,
  peerBotId,
  peerName,
  peerHostLabel,
  peerHostKey,
  peerEnvironmentId,
  peerConversationId,
  sourceConversationId,
  sourceMessageId,
  focusMessageId,
  seedMessage,
  onOpenConversation,
  close,
}: {
  hostKey?: string
  online?: boolean
  ownerBot?: Bot
  ownerName?: string
  peerBot?: Bot
  peerBotId?: string
  peerName: string
  peerHostLabel?: string
  peerHostKey?: string
  peerEnvironmentId?: string
  peerConversationId?: string
  sourceConversationId?: string
  sourceMessageId?: string
  focusMessageId?: string
  seedMessage?: ExchangeSeedMessage
  onOpenConversation?: (conversationId: string, focusMessageId?: string, targetHostId?: string) => void
  close: () => void
}) {
  const { c, dark, t, feedback, notice } = useKit()
  const [loaded, setLoaded] = useState<Collaboration[] | null>(null)
  const [loading, setLoading] = useState(false)

  const peerCandidates = useMemo(() => {
    const out: string[] = []
    const push = (val?: string) => {
      const clean = val?.trim()
      if (clean && !out.includes(clean)) out.push(clean)
    }
    push(peerBotId)
    if (peerEnvironmentId && peerBot?.id) {
      push(`remote:${peerEnvironmentId}:${peerBot.id}`)
    }
    push(peerBot?.id)
    return out
  }, [peerBotId, peerEnvironmentId, peerBot?.id])

  useEffect(() => {
    let active = true
    if (!online || !hostKey || !ownerBot?.id || !peerCandidates.length || !mobile.directMessages) {
      setLoaded(null)
      setLoading(false)
      return
    }
    setLoading(true)
    ;(async () => {
      for (const candidate of peerCandidates) {
        const list = await mobile.directMessages!(hostKey, {
          botId: ownerBot.id,
          peerBotId: candidate,
          messageId: focusMessageId,
          limit: 30,
        })
        if (!active) return
        if (list.length > 0) {
          setLoaded(list)
          setLoading(false)
          return
        }
      }
      if (active) {
        setLoaded([])
        setLoading(false)
      }
    })().catch(() => {
      if (active) {
        setLoaded([])
        setLoading(false)
      }
    })
    return () => {
      active = false
    }
  }, [online, hostKey, ownerBot?.id, peerCandidates, focusMessageId])

  const resolvedOwnerName = ownerBot?.name || ownerName || t('当前会话', 'Current chat')
  const resolvedPeerName = peerBot?.name || peerName || t('协作 Bot', 'Peer Bot')

  const bubbles = useMemo<ExchangeBubble[]>(() => {
    const items: ExchangeBubble[] = []
    if (loaded?.length) {
      for (const m of loaded) {
        const fromOwner = Boolean(ownerBot?.id && m.sender === ownerBot.id)
        items.push({
          key: m.id,
          fromOwner,
          senderBot: fromOwner ? ownerBot : peerBot,
          senderName: fromOwner
            ? ownerBot?.name || m.senderName || resolvedOwnerName
            : peerBot?.name || m.senderName || resolvedPeerName,
          subject: cleanExchangeSubject(m.subject),
          body: m.body.trim(),
          createdAt: m.createdAt || undefined,
          status: m.status,
          error: m.error,
        })
      }
    }
    if (seedMessage) {
      const seedBody = seedMessage.body?.trim() || ''
      const seedSubject = cleanExchangeSubject(seedMessage.subject)
      const alreadyPresent = items.some(
        (it) =>
          (seedMessage.id && it.key === seedMessage.id) ||
          (seedBody &&
            it.body.replace(/\s+/g, ' ') === seedBody.replace(/\s+/g, ' ') &&
            it.fromOwner === (seedMessage.sender === 'owner')),
      )
      if (!alreadyPresent && (seedBody || seedSubject)) {
        const fromOwner = seedMessage.sender === 'owner'
        items.push({
          key: seedMessage.id || `seed-${seedMessage.sender}-${seedMessage.createdAt ?? 0}`,
          fromOwner,
          senderBot: fromOwner ? ownerBot : peerBot,
          senderName:
            seedMessage.senderName || (fromOwner ? resolvedOwnerName : resolvedPeerName),
          subject: seedSubject,
          body: seedBody,
          createdAt: seedMessage.createdAt,
          status: seedMessage.status,
          error: seedMessage.error,
        })
      }
    }
    return items.sort((a, b) => (a.createdAt ?? 0) - (b.createdAt ?? 0))
  }, [loaded, ownerBot, peerBot, resolvedOwnerName, resolvedPeerName, seedMessage])

  const copyTarget = useMemo(() => {
    if (seedMessage?.body?.trim() || seedMessage?.subject?.trim()) {
      return [cleanExchangeSubject(seedMessage.subject), seedMessage.body?.trim()].filter(Boolean).join('\n\n')
    }
    const last = bubbles.at(-1)
    if (!last) return ''
    return [last.subject, last.body].filter(Boolean).join('\n\n')
  }, [seedMessage, bubbles])

  const handleCopy = useCallback(() => {
    if (!copyTarget) return
    Clipboard.setStringAsync(copyTarget)
      .then(() => {
        feedback('confirm')
        notice(t('已复制内容', 'Content copied'))
      })
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }, [copyTarget, feedback, notice, t])

  const canOpenPeerBot = Boolean(peerConversationId && onOpenConversation)
  const canOpenSource = Boolean(
    sourceConversationId &&
      onOpenConversation &&
      !isRemoteBotConversationId(sourceConversationId) &&
      sourceConversationId !== peerConversationId,
  )

  const peerBubbleBg = dark ? 'rgba(59, 130, 246, 0.09)' : 'rgba(239, 246, 255, 0.58)'
  const peerBubbleBorder = dark ? 'rgba(96, 165, 250, 0.42)' : 'rgba(59, 130, 246, 0.36)'

  return (
    <Sheet title={t('Bot 协作对话', 'Bot exchange')} close={close}>
      <View style={[styles.pad, { gap: 14 }]}>
        <View style={{ alignItems: 'center', gap: 4 }}>
          <View
            style={[
              styles.row,
              {
                maxWidth: '100%',
                gap: 7,
                paddingHorizontal: 14,
                paddingVertical: 7,
                borderRadius: corners.pill,
                borderCurve: 'continuous',
                backgroundColor: c.card,
                borderWidth: StyleSheet.hairlineWidth,
                borderColor: c.border,
              },
            ]}
          >
            {ownerBot ? (
              <BotFace bot={ownerBot} size={20} />
            ) : (
              <BotIcon size={16} strokeWidth={1.85} color={c.muted} />
            )}
            <Txt
              kind="label"
              numberOfLines={1}
              ellipsizeMode="tail"
              style={{ fontSize: 13.5, fontWeight: '600', flexShrink: 1, minWidth: 0 }}
            >
              {resolvedOwnerName}
            </Txt>
            <ArrowLeftRight size={13} strokeWidth={1.9} color={c.muted} style={{ flexShrink: 0 }} />
            {peerBot ? (
              <BotFace bot={peerBot} size={20} />
            ) : (
              <BotIcon size={16} strokeWidth={1.85} color={c.muted} />
            )}
            <Txt
              kind="label"
              numberOfLines={1}
              ellipsizeMode="tail"
              style={{ fontSize: 13.5, fontWeight: '600', flexShrink: 1, minWidth: 0 }}
            >
              {resolvedPeerName}
            </Txt>
          </View>
          {!!peerHostLabel && (
            <Txt kind="meta" style={{ fontSize: 11.5, color: c.muted }}>
              {peerHostLabel}
            </Txt>
          )}
        </View>

        {loading && bubbles.length === 0 ? (
          <View style={[styles.centered, { paddingVertical: 20 }]}>
            <ActivityIndicator size="small" color={c.accent} />
          </View>
        ) : bubbles.length > 0 ? (
          <View style={{ gap: 14 }}>
            {bubbles.map((msg) => {
              const showStatus =
                !!msg.status &&
                ['failed', 'error', 'undelivered', 'pending', 'queued', 'revoked'].includes(
                  msg.status.trim().toLowerCase(),
                )
              return (
                <View key={msg.key} style={{ gap: 6 }}>
                  <View style={[styles.row, { gap: 8, alignItems: 'center' }]}>
                    {msg.senderBot ? (
                      <BotFace bot={msg.senderBot} size={24} />
                    ) : (
                      <View
                        style={[
                          styles.centered,
                          {
                            width: 24,
                            height: 24,
                            borderRadius: corners.pill,
                            backgroundColor: c.surface,
                            borderWidth: StyleSheet.hairlineWidth,
                            borderColor: c.border,
                          },
                        ]}
                      >
                        <BotIcon size={14} strokeWidth={1.85} color={c.muted} />
                      </View>
                    )}
                    <Txt
                      kind="label"
                      numberOfLines={1}
                      ellipsizeMode="tail"
                      style={{ fontSize: 13.5, fontWeight: '600', flexShrink: 1, minWidth: 0 }}
                    >
                      {msg.senderName}
                    </Txt>
                    {!!msg.createdAt && (
                      <Txt kind="meta" numberOfLines={1} style={{ fontSize: 12, color: c.muted, flexShrink: 0 }}>
                        {stamp(msg.createdAt, true)}
                      </Txt>
                    )}
                    {showStatus && msg.status && <RunStatus value={msg.status} />}
                  </View>
                  <View
                    style={{
                      marginLeft: 32,
                      borderRadius: corners.field,
                      borderCurve: 'continuous',
                      borderWidth: 1,
                      borderColor: msg.fromOwner ? c.border : peerBubbleBorder,
                      backgroundColor: msg.fromOwner ? c.surface : peerBubbleBg,
                      paddingHorizontal: 14,
                      paddingVertical: 11,
                      gap: 5,
                    }}
                  >
                    {!!msg.subject && (
                      <Txt kind="label" selectable style={{ fontSize: 14, lineHeight: 20, fontWeight: '600' }}>
                        {msg.subject}
                      </Txt>
                    )}
                    {!!msg.body && <Reply body={msg.body} streaming={false} />}
                    {!!msg.error && (
                      <Txt kind="meta" selectable style={{ color: c.danger, paddingTop: 2 }}>
                        {msg.error}
                      </Txt>
                    )}
                  </View>
                </View>
              )
            })}
          </View>
        ) : (
          <Txt kind="meta" style={{ color: c.muted, textAlign: 'center', paddingVertical: 10 }}>
            {t(
              '此条发送记录未保留正文快照，可打开目标 Bot 会话查看详情。',
              'Message body was not cached in this receipt. Open the Bot chat to view details.',
            )}
          </Txt>
        )}

        <View style={[styles.row, { justifyContent: 'flex-end', flexWrap: 'wrap', gap: 8, paddingTop: 2 }]}>
          {!!copyTarget && (
            <Button variant="secondary" icon={Copy} label={t('复制正文', 'Copy')} onPress={handleCopy} />
          )}
          {canOpenPeerBot && peerConversationId && (
            <Button
              variant={canOpenSource ? 'secondary' : 'primary'}
              icon={ArrowUpRight}
              label={t('打开该 Bot 会话', 'Open Bot chat')}
              onPress={() => {
                close()
                onOpenConversation?.(peerConversationId, undefined, peerHostKey)
              }}
            />
          )}
          {canOpenSource && sourceConversationId && (
            <Button
              variant="primary"
              icon={ArrowUpRight}
              label={t('查看来源对话', 'Open source chat')}
              onPress={() => {
                close()
                onOpenConversation?.(sourceConversationId, sourceMessageId)
              }}
            />
          )}
        </View>
      </View>
    </Sheet>
  )
})

/**
 * Centered pill + sanitized detail Sheet for all inbound synthetic turns
 * (Bot DM, work collab request/reply, external IM, cross-thread agent send,
 * scheduled tasks, file watch, and webhook triggers).
 * NEVER renders raw `{m.content}` or XML/system prompts.
 */
export const BotTurnTimelineItem = memo(function BotTurnTimelineItem({
  turn,
  ownerBot,
  hostKey,
  online,
  createdAt,
  bots,
  hosts,
  currentHost,
  isTrailing,
  activeRun,
  onOpenConversation,
}: {
  turn: ParsedBotTurn
  ownerBot?: Bot
  hostKey?: string
  online?: boolean
  createdAt?: number
  bots?: readonly Bot[]
  hosts?: readonly Host[]
  currentHost?: Host
  isTrailing: boolean
  activeRun: boolean
  onOpenConversation?: (conversationId: string, focusMessageId?: string, targetHostId?: string) => void
}) {
  const { c, t, zh, feedback, notice } = useKit()
  const [sheetOpen, setSheetOpen] = useState(false)
  const handleCopy = useCallback(() => {
    const payload = [turn.subject, turn.cleanBody].filter(Boolean).join('\n\n')
    if (!payload) return
    Clipboard.setStringAsync(payload)
      .then(() => {
        feedback('confirm')
        notice(t('已复制内容', 'Content copied'))
      })
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }, [turn.subject, turn.cleanBody, feedback, notice, t])

  if (turn.kind === 'kickoff') {
    return <BotSetupStatusRow isTrailing={isTrailing} activeRun={activeRun} />
  }

  if (turn.kind === 'item') {
    return (
      <View style={{ paddingHorizontal: 16, paddingVertical: 5 }}>
        <KanbanWakeupCard header={turn.header || turn.title} lines={turn.lines ?? []} />
      </View>
    )
  }

  const model = resolveBotTurnPillModel(turn, {
    bots,
    hosts,
    currentHost,
    zh,
    canOpenConversation: Boolean(onOpenConversation),
  })
  const {
    matchedBot,
    senderBotHomeCid,
    senderBotHostKey,
    senderBotHostLabel,
    prefix,
    entity,
    suffix,
    tone,
    canJumpSource,
    canOpenSenderBot,
  } = model

  const leading: ReactNode | undefined =
    model.isBotSender && matchedBot ? <BotFace bot={matchedBot} size={16} /> : undefined
  let icon: LucideIcon = BotIcon
  if (model.isBotSender) {
    icon = BotIcon
  } else if (turn.kind === 'collab_req' || turn.kind === 'cross_thread') {
    icon = GitBranch
  } else if (turn.kind === 'external') {
    icon = Globe
  } else if (turn.kind === 'file_watch') {
    icon = FileSearch
  } else if (turn.kind === 'webhook') {
    icon = Webhook
  } else {
    icon = Clock
  }

  const hasSheetBody = Boolean(turn.cleanBody || turn.subject || canJumpSource || canOpenSenderBot)
  const sheetTitle = [prefix, entity].filter(Boolean).join(' ') || turn.title
  const useBotExchange = model.isBotSender
  const peerKeyForDm =
    turn.senderBotId ||
    (isRemoteBotConversationId(turn.sourceConversationId) ? turn.sourceConversationId : undefined) ||
    matchedBot?.id
  const peerHostObj = senderBotHostKey ? hosts?.find((h) => h.key === senderBotHostKey) : undefined

  return (
    <>
      <CenteredTimelinePill
        icon={icon}
        leading={leading}
        prefix={prefix}
        entity={entity}
        suffix={suffix || undefined}
        tone={tone}
        interactive={hasSheetBody}
        showChevron={hasSheetBody}
        onPress={hasSheetBody ? () => setSheetOpen(true) : undefined}
        accessibilityLabel={turn.title}
      />
      {sheetOpen && useBotExchange && (
        <BotExchangeSheet
          hostKey={hostKey ?? currentHost?.key}
          online={online ?? currentHost?.status === 'online'}
          ownerBot={ownerBot}
          peerBot={matchedBot}
          peerBotId={peerKeyForDm}
          peerName={entity || turn.senderName || t('数字员工', 'Bot')}
          peerHostLabel={senderBotHostLabel}
          peerHostKey={senderBotHostKey}
          peerEnvironmentId={peerHostObj?.environmentId}
          peerConversationId={canOpenSenderBot ? senderBotHomeCid : undefined}
          sourceConversationId={canJumpSource ? turn.sourceConversationId : undefined}
          sourceMessageId={turn.sourceMessageId}
          focusMessageId={turn.dmMessageId ?? turn.requestId}
          seedMessage={{
            id: turn.dmMessageId ?? turn.requestId,
            sender: 'peer',
            senderName: entity || turn.senderName,
            subject: turn.subject,
            body: turn.cleanBody,
            createdAt,
            status: turn.replyStatus,
          }}
          onOpenConversation={onOpenConversation}
          close={() => setSheetOpen(false)}
        />
      )}
      {sheetOpen && !useBotExchange && (
        <Sheet title={sheetTitle} close={() => setSheetOpen(false)}>
          <View style={[styles.pad, { gap: 12 }]}>
            {(turn.subject || turn.platform || turn.channel || turn.trigger || senderBotHostLabel) && (
              <SurfaceCard style={{ padding: 12, gap: 4 }}>
                {!!turn.subject && (
                  <Txt kind="label" selectable style={{ fontSize: 14, lineHeight: 20 }}>
                    {turn.subject}
                  </Txt>
                )}
                {(turn.platform || turn.channel || turn.trigger || senderBotHostLabel) && (
                  <Txt kind="meta" style={{ color: c.muted }}>
                    {[turn.platform, turn.channel, turn.trigger, senderBotHostLabel].filter(Boolean).join(' · ')}
                  </Txt>
                )}
              </SurfaceCard>
            )}
            {!!turn.cleanBody && (
              <SurfaceCard style={{ padding: 14 }}>
                <Reply body={turn.cleanBody} streaming={false} />
              </SurfaceCard>
            )}
            <View style={[styles.row, { justifyContent: 'flex-end', flexWrap: 'wrap', gap: 8 }]}>
              {!!turn.cleanBody && (
                <Button variant="secondary" icon={Copy} label={t('复制正文', 'Copy body')} onPress={handleCopy} />
              )}
              {canOpenSenderBot && senderBotHomeCid && (
                <Button
                  variant={canJumpSource ? 'secondary' : 'primary'}
                  icon={ArrowUpRight}
                  label={t('打开该 Bot 会话', 'Open Bot chat')}
                  onPress={() => {
                    setSheetOpen(false)
                    onOpenConversation?.(senderBotHomeCid, undefined, senderBotHostKey)
                  }}
                />
              )}
              {canJumpSource && turn.sourceConversationId && (
                <Button
                  variant="primary"
                  icon={ArrowUpRight}
                  label={t('查看来源对话', 'Open source chat')}
                  onPress={() => {
                    setSheetOpen(false)
                    onOpenConversation?.(turn.sourceConversationId!, turn.sourceMessageId)
                  }}
                />
              )}
            </View>
          </View>
        </Sheet>
      )}
    </>
  )
})

const RUNNING_SCHEDULE_LABELS: Record<ScheduleTimelineAction, [string, string]> = {
  create: ['正在创建定时任务', 'Scheduling task'],
  pause: ['正在暂停定时任务', 'Pausing task'],
  resume: ['正在恢复定时任务', 'Resuming task'],
  update: ['正在更新定时任务', 'Updating task'],
  delete: ['正在删除定时任务', 'Deleting task'],
  run_now: ['正在运行定时任务', 'Running task'],
  webhook_enable: ['正在启用 Webhook', 'Enabling webhook'],
  webhook_disable: ['正在停用 Webhook', 'Revoking webhook'],
  manage: ['正在管理定时任务', 'Managing task'],
}

const CONFIRMED_SCHEDULE_LABELS: Record<ScheduleTimelineAction, [string, string]> = {
  create: ['已创建定时任务', 'Scheduled task created'],
  pause: ['已暂停定时任务', 'Scheduled task paused'],
  resume: ['已启用定时任务', 'Scheduled task enabled'],
  update: ['已更新定时任务', 'Scheduled task updated'],
  delete: ['已删除定时任务', 'Scheduled task deleted'],
  run_now: ['已运行定时任务', 'Scheduled task run'],
  webhook_enable: ['已启用 Webhook', 'Webhook enabled'],
  webhook_disable: ['已停用 Webhook', 'Webhook revoked'],
  manage: ['已更新定时任务', 'Scheduled task updated'],
}

const FAILED_SCHEDULE_LABELS: Record<ScheduleTimelineAction, [string, string]> = {
  create: ['创建定时任务失败', 'Schedule create failed'],
  pause: ['暂停定时任务失败', 'Schedule pause failed'],
  resume: ['启用定时任务失败', 'Schedule resume failed'],
  update: ['更新定时任务失败', 'Schedule update failed'],
  delete: ['删除定时任务失败', 'Schedule delete failed'],
  run_now: ['运行定时任务失败', 'Schedule run failed'],
  webhook_enable: ['启用 Webhook 失败', 'Webhook enable failed'],
  webhook_disable: ['停用 Webhook 失败', 'Webhook revoke failed'],
  manage: ['管理定时任务失败', 'Schedule manage failed'],
}

const CANCELLED_SCHEDULE_LABELS: Record<ScheduleTimelineAction, [string, string]> = {
  create: ['已取消创建定时任务', 'Schedule create cancelled'],
  pause: ['已取消暂停定时任务', 'Schedule pause cancelled'],
  resume: ['已取消启用定时任务', 'Schedule resume cancelled'],
  update: ['已取消更新定时任务', 'Schedule update cancelled'],
  delete: ['已取消删除定时任务', 'Schedule delete cancelled'],
  run_now: ['定时任务运行已跳过', 'Schedule run skipped'],
  webhook_enable: ['已取消启用 Webhook', 'Webhook enable cancelled'],
  webhook_disable: ['已取消停用 Webhook', 'Webhook revoke cancelled'],
  manage: ['已取消管理定时任务', 'Schedule manage cancelled'],
}

function scheduleLabel(action: ScheduleTimelineAction, phase: ScheduleReceiptPhase, runStatus: string | undefined, zh: boolean) {
  const idx = zh ? 0 : 1
  if (phase === 'running') return RUNNING_SCHEDULE_LABELS[action][idx]
  if (phase === 'failed') return FAILED_SCHEDULE_LABELS[action][idx]
  if (phase === 'cancelled') {
    if (action === 'run_now' && runStatus === 'interrupted') {
      return zh ? '定时任务运行已中断' : 'Schedule run interrupted'
    }
    return CANCELLED_SCHEDULE_LABELS[action][idx]
  }
  if (action === 'run_now' && runStatus === 'running') return RUNNING_SCHEDULE_LABELS.run_now[idx]
  return CONFIRMED_SCHEDULE_LABELS[action][idx]
}

const ScheduleReceiptPill = memo(function ScheduleReceiptPill({
  receipt,
  isStreaming,
  compactStack,
}: {
  receipt: ScheduleReceiptData
  isStreaming: boolean
  compactStack?: boolean
}) {
  const { c, zh } = useKit()
  const isRunning =
    isStreaming && (receipt.phase === 'running' || (receipt.action === 'run_now' && receipt.runStatus === 'running'))
  const isFailed = receipt.phase === 'failed'
  const label = scheduleLabel(receipt.action, receipt.phase, receipt.runStatus, zh)
  const title = receipt.title || receipt.fallbackTarget
  return (
    <CenteredTimelinePill
      icon={isFailed ? AlertCircle : Clock}
      leading={isRunning ? <ThinkingOrb size={12} color={c.accent} /> : undefined}
      prefix={label}
      entity={title}
      tone={isFailed ? 'danger' : 'default'}
      errorDetail={isFailed ? receipt.error : undefined}
      compactStack={compactStack}
    />
  )
})

const BotCallReceiptPill = memo(function BotCallReceiptPill({
  receipt,
  bots,
  hosts,
  currentHost,
  isStreaming,
  compactStack,
  fallbackTarget,
}: {
  receipt: BotCallReceiptData
  bots?: readonly Bot[]
  hosts?: readonly Host[]
  currentHost?: Host
  isStreaming: boolean
  compactStack?: boolean
  fallbackTarget?: { conversationId?: string; title?: string }
}) {
  const { c, zh } = useKit()
  if (receipt.silent) return null
  const isRunning = isStreaming && receipt.phase === 'running'
  const isFailed = receipt.phase === 'failed'
  const model = resolveBotCallPillModel(receipt, {
    bots,
    hosts,
    currentHost,
    isStreaming,
    zh,
    fallbackTarget,
  })

  return (
    <CenteredTimelinePill
      icon={isFailed ? AlertCircle : model.isBotTarget ? BotIcon : GitBranch}
      leading={
        isRunning ? (
          <ThinkingOrb size={12} color={c.accent} />
        ) : model.peer ? (
          <BotFace bot={model.peer} size={16} />
        ) : undefined
      }
      prefix={model.prefix}
      entity={model.entity}
      tone={isFailed ? 'danger' : 'default'}
      errorDetail={isFailed ? receipt.error : undefined}
      compactStack={compactStack}
    />
  )
})

export const BotWorkReplyReceiptPill = memo(function BotWorkReplyReceiptPill({
  receipt,
  ownerBot,
  hostKey,
  online,
  createdAt,
  bots,
  hosts,
  currentHost,
  onOpenConversation,
  compactStack,
}: {
  receipt: BotWorkReplyReceiptData
  ownerBot?: Bot
  hostKey?: string
  online?: boolean
  createdAt?: number
  bots?: readonly Bot[]
  hosts?: readonly Host[]
  currentHost?: Host
  onOpenConversation?: (conversationId: string, focusMessageId?: string, targetHostId?: string) => void
  compactStack?: boolean
}) {
  const { zh } = useKit()
  const model = resolveBotWorkReplyPillModel(receipt, {
    bots,
    hosts,
    currentHost,
    zh,
    canOpenConversation: Boolean(onOpenConversation),
  })

  if (model.isBotTarget) {
    const peerKeyForDm =
      receipt.targetBotId ||
      (isRemoteBotConversationId(receipt.targetConversationId) ? receipt.targetConversationId : undefined) ||
      model.targetBot?.id
    return (
      <OutboundBotReceiptPill
        prefix={model.prefix}
        entity={model.entity}
        suffix={model.suffix}
        tone={model.tone}
        ownerBot={ownerBot}
        hostKey={hostKey ?? currentHost?.key}
        online={online ?? currentHost?.status === 'online'}
        createdAt={createdAt}
        bot={model.targetBot}
        peerBotId={peerKeyForDm}
        peerEnvironmentId={receipt.targetEnvironmentId}
        focusMessageId={receipt.messageId ?? receipt.requestId}
        subject={receipt.subject}
        body={receipt.body}
        targetHostLabel={model.targetHostLabel}
        targetCid={model.targetCid}
        targetHostKey={model.targetHostKey}
        compactStack={compactStack}
        onOpenConversation={onOpenConversation}
      />
    )
  }

  return (
    <CenteredTimelinePill
      icon={GitBranch}
      prefix={model.prefix}
      entity={model.entity}
      suffix={model.suffix}
      tone={model.tone}
      interactive={model.canOpenLocalChat}
      showChevron={model.canOpenLocalChat}
      onPress={
        model.canOpenLocalChat && model.targetCid
          ? () => onOpenConversation?.(model.targetCid!, receipt.messageId)
          : undefined
      }
      compactStack={compactStack}
    />
  )
})

const OutboundBotReceiptPill = memo(function OutboundBotReceiptPill({
  prefix,
  entity,
  suffix,
  tone = 'default',
  ownerBot,
  hostKey,
  online,
  createdAt,
  bot,
  peerBotId,
  peerEnvironmentId,
  focusMessageId,
  subject,
  body,
  targetHostLabel,
  targetCid,
  targetHostKey,
  compactStack,
  onOpenConversation,
}: {
  prefix: string
  entity: string
  suffix?: string
  tone?: 'default' | 'danger' | 'warning' | 'success'
  ownerBot?: Bot
  hostKey?: string
  online?: boolean
  createdAt?: number
  bot?: Bot
  peerBotId?: string
  peerEnvironmentId?: string
  focusMessageId?: string
  subject?: string
  body?: string
  targetHostLabel?: string
  targetCid?: string
  targetHostKey?: string
  compactStack?: boolean
  onOpenConversation?: (conversationId: string, focusMessageId?: string, targetHostId?: string) => void
}) {
  const [sheetOpen, setSheetOpen] = useState(false)
  const canOpenBot = Boolean(targetCid && onOpenConversation)
  const hasPreview = Boolean(body || subject || canOpenBot || (ownerBot?.id && (peerBotId || bot?.id)))

  return (
    <>
      <CenteredTimelinePill
        icon={BotIcon}
        leading={bot ? <BotFace bot={bot} size={16} /> : undefined}
        prefix={prefix}
        entity={entity}
        suffix={suffix}
        tone={tone}
        interactive={hasPreview}
        showChevron={hasPreview}
        onPress={hasPreview ? () => setSheetOpen(true) : undefined}
        compactStack={compactStack}
      />
      {sheetOpen && hasPreview && (
        <BotExchangeSheet
          hostKey={hostKey}
          online={online}
          ownerBot={ownerBot}
          peerBot={bot}
          peerBotId={peerBotId || bot?.id}
          peerName={entity}
          peerHostLabel={targetHostLabel}
          peerHostKey={targetHostKey}
          peerEnvironmentId={peerEnvironmentId}
          peerConversationId={canOpenBot ? targetCid : undefined}
          focusMessageId={focusMessageId}
          seedMessage={{
            id: focusMessageId,
            sender: 'owner',
            senderName: ownerBot?.name,
            subject,
            body,
            createdAt,
          }}
          onOpenConversation={onOpenConversation}
          close={() => setSheetOpen(false)}
        />
      )}
    </>
  )
})

/**
 * Renders promoted assistant MCP action receipts (`bot_send`, `bot-direct-message`,
 * `bot-work-reply`, `schedule`, `conversation` thread launch/fork) as centered pills.
 */
export const McpActionReceiptRow = memo(function McpActionReceiptRow({
  receipt,
  ownerBot,
  hostKey,
  online,
  createdAt,
  bots,
  hosts,
  currentHost,
  isStreaming,
  compactStack,
  replyTargetFallback,
  onOpenConversation,
}: {
  receipt: McpActionReceiptData
  ownerBot?: Bot
  hostKey?: string
  online?: boolean
  createdAt?: number
  bots?: readonly Bot[]
  hosts?: readonly Host[]
  currentHost?: Host
  isStreaming: boolean
  compactStack?: boolean
  replyTargetFallback?: { conversationId?: string; title?: string }
  onOpenConversation?: (conversationId: string, focusMessageId?: string, targetHostId?: string) => void
}) {
  const { zh } = useKit()

  if (receipt.resource === 'schedule') {
    return <ScheduleReceiptPill receipt={receipt} isStreaming={isStreaming} compactStack={compactStack} />
  }

  if (receipt.resource === 'bot-call') {
    return (
      <BotCallReceiptPill
        receipt={receipt}
        bots={bots}
        hosts={hosts}
        currentHost={currentHost}
        isStreaming={isStreaming}
        compactStack={compactStack}
        fallbackTarget={replyTargetFallback}
      />
    )
  }

  if (receipt.resource === 'bot-work-reply') {
    return (
      <BotWorkReplyReceiptPill
        receipt={receipt}
        ownerBot={ownerBot}
        hostKey={hostKey}
        online={online}
        createdAt={createdAt}
        bots={bots}
        hosts={hosts}
        currentHost={currentHost}
        onOpenConversation={onOpenConversation}
        compactStack={compactStack}
      />
    )
  }

  if (receipt.resource === 'bot-direct-message') {
    if (receipt.silent) return null
    const safeTargetCid = isRemoteBotConversationId(receipt.targetConversationId)
      ? undefined
      : receipt.targetConversationId
    const across = resolveBotAcrossHosts(hosts, currentHost, {
      id: receipt.reference.recipientBotId,
      name: receipt.peerName,
      homeConversationId: safeTargetCid,
      environmentId: receipt.targetEnvironmentId,
    })
    const targetBot =
      across?.bot ??
      resolveBotFromList(bots, {
        id: receipt.reference.recipientBotId,
        name: receipt.peerName,
        homeConversationId: safeTargetCid,
      })
    const name = targetBot?.name || receipt.peerName || (zh ? '数字员工' : 'Bot')
    const targetCid = safeTargetCid || across?.conversationId || targetBot?.homeConversationId
    const targetHostKey = across?.host.key
    const targetHostLabel =
      across && currentHost && across.host.key !== currentHost.key ? across.host.label : undefined
    return (
      <OutboundBotReceiptPill
        prefix={
          receipt.action === 'reply'
            ? zh
              ? '已回复'
              : 'Replied to'
            : zh
              ? '已发消息给'
              : 'Message sent to'
        }
        entity={name}
        ownerBot={ownerBot}
        hostKey={hostKey ?? currentHost?.key}
        online={online ?? currentHost?.status === 'online'}
        createdAt={createdAt}
        bot={targetBot}
        peerBotId={receipt.reference.recipientBotId || targetBot?.id}
        peerEnvironmentId={receipt.targetEnvironmentId ?? across?.host.environmentId}
        focusMessageId={receipt.reference.messageId}
        subject={receipt.subject}
        body={receipt.body}
        targetHostLabel={targetHostLabel}
        targetCid={targetCid}
        targetHostKey={targetHostKey}
        compactStack={compactStack}
        onOpenConversation={onOpenConversation}
      />
    )
  }

  if (receipt.resource === 'bot-send') {
    const safeTargetCid = isRemoteBotConversationId(receipt.targetConversationId)
      ? undefined
      : receipt.targetConversationId
    const across = resolveBotAcrossHosts(hosts, currentHost, {
      id: receipt.toBotId,
      name: receipt.toBotName,
      homeConversationId: safeTargetCid,
      environmentId: receipt.targetEnvironmentId,
    })
    const targetBot =
      across?.bot ??
      resolveBotFromList(bots, {
        id: receipt.toBotId,
        name: receipt.toBotName,
        homeConversationId: safeTargetCid,
      })
    const displayName = targetBot?.name || receipt.toBotName
    const isQuietNote = receipt.delivery === 'recorded_quietly' || receipt.purpose === 'status'
    const actionText =
      receipt.delivery === 'created_and_dispatched'
        ? zh
          ? '已创建并派发任务给'
          : 'Created and assigned to'
        : receipt.delivery === 'created'
          ? zh
            ? '已创建数字员工'
            : 'Created bot'
          : isQuietNote
            ? zh
              ? '已同步事项备注给'
              : 'Status note sent to'
            : zh
              ? '已发消息给'
              : 'Message sent to'
    const targetCid = safeTargetCid || across?.conversationId || targetBot?.homeConversationId
    const targetHostKey = across?.host.key
    const targetHostLabel =
      (across && currentHost && across.host.key !== currentHost.key ? across.host.label : undefined) ??
      receipt.targetEnvironmentLabel
    return (
      <OutboundBotReceiptPill
        prefix={actionText}
        entity={displayName}
        ownerBot={ownerBot}
        hostKey={hostKey ?? currentHost?.key}
        online={online ?? currentHost?.status === 'online'}
        createdAt={createdAt}
        bot={targetBot}
        peerBotId={receipt.peerBotId || receipt.toBotId || targetBot?.id}
        peerEnvironmentId={receipt.targetEnvironmentId ?? across?.host.environmentId}
        focusMessageId={receipt.requestId}
        subject={receipt.subject}
        body={receipt.body}
        targetHostLabel={targetHostLabel}
        targetCid={targetCid}
        targetHostKey={targetHostKey}
        compactStack={compactStack}
        onOpenConversation={onOpenConversation}
      />
    )
  }

  return (
    <View style={{ gap: 2 }}>
      {receipt.rows.map((row) => {
        const isFork = row.kind === 'forked'
        const isFailed = row.kind === 'failed'
        const title =
          row.title ||
          (isFork
            ? zh
              ? '分叉会话'
              : 'Forked chat'
            : zh
              ? '新会话'
              : 'New chat')
        const prefix = isFailed
          ? zh
            ? '发起会话失败'
            : 'Failed to launch'
          : isFork
            ? zh
              ? '已分叉会话'
              : 'Forked chat'
            : zh
              ? '已发起新会话'
              : 'Started new chat'
        const canOpen = !isFailed && Boolean(row.conversationId && onOpenConversation)
        return (
          <CenteredTimelinePill
            key={`${row.index}-${isFailed ? row.error : row.conversationId}`}
            icon={isFailed ? AlertCircle : isFork ? GitFork : MessageSquarePlus}
            prefix={prefix}
            entity={title}
            tone={isFailed ? 'danger' : 'default'}
            interactive={canOpen}
            showChevron={canOpen}
            errorDetail={isFailed ? row.error : row.warning}
            onPress={canOpen && !isFailed ? () => onOpenConversation?.(row.conversationId) : undefined}
            compactStack
          />
        )
      })}
    </View>
  )
})

/**
 * Reusable hairline-flanked centered structural boundary divider.
 */
export const CenteredBoundaryDivider = memo(function CenteredBoundaryDivider({
  icon: Icon,
  iconColor,
  label,
  left,
  right,
  interactive = false,
  onPress,
}: {
  icon?: LucideIcon
  iconColor?: string
  label?: string
  left?: string
  right?: string
  interactive?: boolean
  onPress?: () => void
}) {
  const { c, feedback, reduceMotion } = useKit()
  const canPress = Boolean(interactive && onPress)
  const spring = useScalePress(reduceMotion, 0.975, !canPress)

  const content = (
    <>
      {Icon && <Icon size={12} strokeWidth={1.85} color={iconColor ?? c.muted} />}
      {!!label && (
        <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={[centeredStyles.pillText, { color: c.muted }]}>
          {label}
        </Txt>
      )}
      {!!label && !!left && !!right && (
        <Txt kind="meta" style={[centeredStyles.pillMeta, { color: c.muted }]}>
          ·
        </Txt>
      )}
      {!!left && !!right && (
        <>
          <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={[centeredStyles.pillText, { color: c.muted }]}>
            {left}
          </Txt>
          <ArrowRight size={11} strokeWidth={2} color={c.muted} />
          <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={[centeredStyles.pillEntity, { color: c.secondary }]}>
            {right}
          </Txt>
        </>
      )}
      {canPress && <ChevronRight size={12} strokeWidth={2} color={c.muted} />}
    </>
  )

  return (
    <View style={centeredStyles.dividerWrap}>
      <View style={centeredStyles.dividerRow}>
        <View style={[centeredStyles.hairline, { backgroundColor: c.border }]} />
        {canPress ? (
          <Animated.View style={{ maxWidth: '78%', transform: [{ scale: spring.scale }] }}>
            <Pressable
              accessibilityRole="button"
              hitSlop={HIT_SLOP_PILL}
              onPressIn={spring.onPressIn}
              onPressOut={spring.onPressOut}
              onPress={() => {
                feedback('select')
                onPress?.()
              }}
              style={({ pressed }) => [
                centeredStyles.pill,
                {
                  maxWidth: '100%',
                  backgroundColor: pressed ? c.hover : c.surface,
                  borderWidth: StyleSheet.hairlineWidth,
                  borderColor: c.border,
                },
              ]}
            >
              {content}
            </Pressable>
          </Animated.View>
        ) : (
          <View style={[centeredStyles.pill, { maxWidth: '78%', paddingHorizontal: 6 }]}>{content}</View>
        )}
        <View style={[centeredStyles.hairline, { backgroundColor: c.border }]} />
      </View>
    </View>
  )
})

export const TurnModelDivider = memo(function TurnModelDivider({ turn }: { turn: TurnModelTransition }) {
  const delta = formatTurnModelDelta(turn)
  if (!delta) return null
  return (
    <CenteredBoundaryDivider
      icon={delta.providerChanged ? ArrowLeftRight : SlidersHorizontal}
      left={delta.left}
      right={delta.right}
    />
  )
})

function formatAgentEndpoint(agent: AgentIdentity, showModel: boolean): string {
  const friendlyName = formatAgentName(agent.name || agent.id)
  const base =
    agent.kind === 'external'
      ? friendlyName || 'CLI'
      : [agent.kind === 'chat' ? 'Kivio Chat' : 'Kivio Agent', friendlyName].filter(Boolean).join(' · ')
  const model = agent.model && agent.model !== 'default' ? shortModelLabel(agent.model) : undefined
  return showModel && model ? model : base
}

export const AgentHandoffDivider = memo(function AgentHandoffDivider({ handoff }: { handoff: AgentHandoff }) {
  const { t } = useKit()
  const showModel = Boolean(handoff.from.model && handoff.to.model && handoff.from.model !== handoff.to.model)
  return (
    <CenteredBoundaryDivider
      icon={ArrowLeftRight}
      label={t('上下文交接', 'Handoff')}
      left={formatAgentEndpoint(handoff.from, showModel)}
      right={formatAgentEndpoint(handoff.to, showModel)}
    />
  )
})

export const ForkOriginDivider = memo(function ForkOriginDivider({
  forkedFrom,
  onOpenConversation,
}: {
  forkedFrom: ForkOrigin
  onOpenConversation?: (conversationId: string, focusMessageId?: string) => void
}) {
  const { t } = useKit()
  const label = forkedFrom.title
    ? `${t('分叉自', 'Forked from')} · ${forkedFrom.title}`
    : t('分叉自原对话', 'Forked from conversation')
  return (
    <CenteredBoundaryDivider
      icon={GitFork}
      label={label}
      interactive={Boolean(onOpenConversation && forkedFrom.conversationId)}
      onPress={
        onOpenConversation
          ? () => onOpenConversation(forkedFrom.conversationId, forkedFrom.messageId)
          : undefined
      }
    />
  )
})

export const InterruptionDivider = memo(function InterruptionDivider() {
  const { t } = useKit()
  return <CenteredBoundaryDivider icon={StopCircle} label={t('已中断', 'Interrupted')} />
})

export const HandoffNoticeBanner = memo(function HandoffNoticeBanner({
  movedTo,
  linkOrigin,
  hosts,
  currentHost,
  onOpenConversation,
}: {
  movedTo?: ConversationMovedTo
  linkOrigin?: ConversationLinkOrigin
  hosts?: readonly Host[]
  currentHost?: Host
  onOpenConversation?: (conversationId: string, focusMessageId?: string, targetHostId?: string) => void
}) {
  const { t } = useKit()
  if (!movedTo && !linkOrigin) return null
  const targetHost = movedTo?.movedToEnvironmentId
    ? resolveHostByEnvironmentId(hosts, movedTo.movedToEnvironmentId, currentHost)
    : undefined
  const canOpenMoved = Boolean(movedTo?.movedToThreadId && targetHost && onOpenConversation)
  const label = movedTo
    ? movedTo.movedToLabel || targetHost?.label
      ? t(
          `此会话已移交至 ${movedTo.movedToLabel || targetHost?.label}`,
          `Moved to ${movedTo.movedToLabel || targetHost?.label}`,
        )
      : t('此会话已移交至其他设备', 'Conversation moved to another device')
    : linkOrigin?.label
      ? t(`只读同步自 ${linkOrigin.label}`, `Linked from ${linkOrigin.label}`)
      : t('只读跨设备同步会话', 'Linked conversation')
  return (
    <CenteredTimelinePill
      icon={Link2}
      prefix={label}
      interactive={canOpenMoved}
      showChevron={canOpenMoved}
      onPress={
        canOpenMoved && movedTo?.movedToThreadId && targetHost
          ? () => onOpenConversation?.(movedTo.movedToThreadId!, undefined, targetHost.key)
          : undefined
      }
    />
  )
})

export const DegradedWarningBanner = memo(function DegradedWarningBanner({ degraded }: { degraded: DegradedAnswer }) {
  const { c, dark, feedback } = useKit()
  const [expanded, setExpanded] = useState(false)
  const cleanReason = sanitizeStatusText(degraded.reason) || degraded.reason
  const hasDetail = Boolean(degraded.detail && degraded.detail !== degraded.reason)

  const headerRow = (
    <View style={[styles.row, { gap: 6, minWidth: 0 }]}>
      <AlertCircle size={13.5} strokeWidth={1.9} color={c.danger} />
      <Txt
        kind="meta"
        numberOfLines={1}
        ellipsizeMode="tail"
        style={{ fontSize: 12.5, fontWeight: '600', color: c.danger, flex: 1, minWidth: 0 }}
      >
        {cleanReason}
      </Txt>
      {hasDetail && (
        <ChevronRight
          size={13}
          strokeWidth={2}
          color={c.danger}
          style={expanded ? { transform: [{ rotate: '90deg' }] } : undefined}
        />
      )}
    </View>
  )

  return (
    <View
      style={[
        centeredStyles.degradedCard,
        {
          backgroundColor: c.dangerSoft,
          borderColor: dark ? 'rgba(248, 113, 113, 0.34)' : 'rgba(220, 38, 38, 0.24)',
        },
      ]}
    >
      {hasDetail ? (
        <Pressable
          accessibilityRole="button"
          accessibilityState={{ expanded }}
          onPress={() => {
            feedback('select')
            setExpanded((v) => !v)
          }}
        >
          {headerRow}
        </Pressable>
      ) : (
        headerRow
      )}
      {expanded && hasDetail && (
        <Txt kind="meta" selectable style={{ fontSize: 11.5, lineHeight: 16.5, color: c.secondary, paddingLeft: 20 }}>
          {degraded.detail}
        </Txt>
      )}
    </View>
  )
})

export const InlineUserSteerBubble = memo(function InlineUserSteerBubble({
  text,
  kind,
}: {
  text: string
  kind: 'steer' | 'follow_up'
}) {
  const { c, dark, t } = useKit()
  const borderColor = dark ? 'rgba(255,255,255,0.09)' : 'rgba(28,28,30,0.08)'
  return (
    <View style={[centeredStyles.steerRow, { backgroundColor: c.bubble, borderColor }]}>
      <Txt kind="meta" style={{ fontSize: 10.5, fontWeight: '600', color: c.muted }}>
        {kind === 'steer' ? t('中途引导', 'Steer') : t('追加消息', 'Follow-up')}
      </Txt>
      <Txt selectable style={{ fontSize: 14, lineHeight: 20, color: c.text }}>
        {text}
      </Txt>
    </View>
  )
})

export const InlineSubagentSegmentPill = memo(function InlineSubagentSegmentPill({
  name,
  status,
  isStreaming,
  onPress,
}: {
  name: string
  status: string
  isStreaming: boolean
  onPress?: () => void
}) {
  const { c, t } = useKit()
  const lower = status.toLowerCase()
  const running = isStreaming && (lower === 'started' || lower === 'running')
  const failed = lower === 'failed'
  const interrupted = lower === 'interrupted'
  const prefix = running
    ? t('子代理运行中', 'Subagent running')
    : failed
      ? t('子代理执行失败', 'Subagent failed')
      : interrupted
        ? t('子代理已中断', 'Subagent interrupted')
        : t('子代理已完成', 'Subagent completed')
  const interactive = Boolean(onPress)
  return (
    <CenteredTimelinePill
      icon={failed ? AlertCircle : Zap}
      leading={running ? <ThinkingOrb size={12} color={c.sky} /> : undefined}
      prefix={prefix}
      entity={name}
      tone={failed ? 'danger' : 'default'}
      interactive={interactive}
      showChevron={interactive}
      onPress={onPress}
      compactStack
    />
  )
})

export const CenteredSubagentNoticePill = memo(function CenteredSubagentNoticePill({
  kind,
  from,
  progress,
  taskId,
  waitingForAnswer,
  variant,
  body,
  onOpenThread,
  openThreadLabel,
}: {
  kind: 'irc_message' | 'delegation_wake' | 'system_notice'
  from?: string
  progress?: boolean
  taskId?: string
  waitingForAnswer?: boolean
  variant?: 'notice' | 'reminder' | 'hidden_context'
  body: string
  onOpenThread?: () => void
  openThreadLabel?: string
}) {
  const { c, t, zh, feedback, notice } = useKit()
  const [sheetOpen, setSheetOpen] = useState(false)

  let icon: LucideIcon = Info
  let prefix: string
  let entity: string | undefined
  let suffix: string | undefined
  let tone: 'default' | 'warning' = 'default'

  if (kind === 'irc_message') {
    icon = MessageCircle
    prefix = zh ? '来自子代理' : 'From subagent'
    entity = from || 'Agent'
    suffix = progress ? `· ${t('进度', 'Progress')}` : undefined
  } else if (kind === 'delegation_wake') {
    if (waitingForAnswer) {
      icon = AlertCircle
      prefix = t('子代理等待回答提问', 'Subagent waiting for answer')
      entity = taskId
      tone = 'warning'
    } else {
      icon = Zap
      prefix = t('委派任务已结束', 'Delegated task ended')
      entity = taskId
    }
  } else {
    icon = Info
    prefix = variant === 'reminder' ? t('系统提醒', 'System reminder') : t('系统提示', 'System notice')
  }

  const hasBody = Boolean(body.trim())
  const directJump = Boolean(waitingForAnswer && onOpenThread)
  const interactive = directJump || hasBody || Boolean(onOpenThread)
  const sheetTitle = [prefix, entity].filter(Boolean).join(' ')

  return (
    <>
      <CenteredTimelinePill
        icon={icon}
        prefix={prefix}
        entity={entity}
        suffix={suffix}
        tone={tone}
        interactive={interactive}
        showChevron={interactive}
        onPress={
          directJump
            ? () => onOpenThread?.()
            : hasBody
              ? () => setSheetOpen(true)
              : onOpenThread
                ? () => onOpenThread()
                : undefined
        }
      />
      {sheetOpen && hasBody && (
        <Sheet title={sheetTitle} close={() => setSheetOpen(false)}>
          <View style={[styles.pad, { gap: 12 }]}>
            <SurfaceCard style={{ padding: 14 }}>
              {kind === 'irc_message' ? (
                <Reply body={body} streaming={false} />
              ) : (
                <Txt kind="meta" selectable style={{ color: c.secondary, fontSize: 13.5, lineHeight: 20 }}>
                  {body}
                </Txt>
              )}
            </SurfaceCard>
            <View style={[styles.row, { justifyContent: 'flex-end', flexWrap: 'wrap', gap: 8 }]}>
              <Button
                variant="secondary"
                icon={Copy}
                label={t('复制内容', 'Copy')}
                onPress={() => {
                  Clipboard.setStringAsync(body)
                    .then(() => {
                      feedback('confirm')
                      notice(t('已复制内容', 'Content copied'))
                    })
                    .catch(() => notice(t('复制失败', 'Could not copy')))
                }}
              />
              {onOpenThread && (
                <Button
                  variant="primary"
                  icon={ArrowUpRight}
                  label={openThreadLabel || t('查看子对话', 'Open thread')}
                  onPress={() => {
                    setSheetOpen(false)
                    onOpenThread()
                  }}
                />
              )}
            </View>
          </View>
        </Sheet>
      )}
    </>
  )
})
