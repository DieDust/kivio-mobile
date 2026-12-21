import { type ReactNode, memo, useCallback, useEffect, useMemo, useState } from 'react'
import { Alert, Animated, ScrollView, StyleSheet, TextInput, View } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import {
  Archive,
  ArchiveRestore,
  ArrowUpRight,
  Check,
  CheckCircle2,
  ChevronRight,
  Circle,
  CircleDot,
  Copy,
  Eraser,
  FileText,
  GitBranch,
  ListTodo,
  Pause,
  Pencil,
  Pin,
  PinOff,
  Play,
  Send,
  Sparkles,
  Square,
  Target,
  Trash2,
  Users,
  XCircle,
} from 'lucide-react-native'
import {
  mobile,
  type Agent,
  type CompactionMarker,
  type ContextUsage,
  type GoalState,
  type Host,
  type PlanState,
  type Subagent,
  type TodoItem,
} from '../core'
import { formatNativeSubagentStatus, isDelegationLive } from './delegationUi'
import { formatSubagentStatus, normalizeSubagentStatus } from './subagentNotice'
import { AgentSelectorRow, ModelGroupList } from './agentModelPicker'
import { FocusablePressable as Pressable } from './gestures'
import { Button, RevealMotion, Row, Sheet, SurfaceCard, Txt, styles, useKit, useRotation, useScalePress } from './kit'
import { Loading, join, problem } from './flow'
import { clearOptimisticRuntime, setOptimisticRuntime } from './localStability'
import { localOutboxScope } from './optimisticTimeline'
import { Reply } from './reply'
import { ThinkingOrb } from './chatLoading'
import { formatTokenCount, goalStatusInfo } from './richMediaUtils'
import { useAgentCatalog } from './useLocalStability'
export { formatTokenCount } from './richMediaUtils'

export const ContextUsageCard = memo(function ContextUsageCard({ usage }: { usage: ContextUsage }) {
  const { c, t } = useKit()
  const used = Math.max(0, usage.usedTokens)
  const limit = Math.max(0, usage.contextWindowTokens ?? 0)
  const ratio = limit > 0 ? Math.min(1, used / limit) : 0
  const pct = limit > 0 ? Math.round(ratio * 100) : undefined
  const barColor = ratio >= 0.85 ? c.danger : ratio >= 0.7 ? c.warning : c.accent

  return (
    <View style={{ gap: 6, paddingTop: 6, borderTopWidth: StyleSheet.hairlineWidth, borderColor: c.border }}>
      <View style={[styles.row, { justifyContent: 'space-between' }]}>
        <Txt kind="meta">{t('上下文占用', 'Context usage')}</Txt>
        <Txt kind="meta" style={{ color: c.text, fontWeight: '600', fontVariant: ['tabular-nums'] }}>
          {limit > 0
            ? `${formatTokenCount(used)} / ${formatTokenCount(limit)} · ${pct}%`
            : `${formatTokenCount(used)} tokens`}
        </Txt>
      </View>
      {limit > 0 && (
        <View
          style={{
            height: 5,
            borderRadius: 999,
            backgroundColor: c.surface,
            overflow: 'hidden',
          }}
        >
          <View
            style={{
              height: '100%',
              width: `${Math.max(2, Math.round(ratio * 100))}%`,
              borderRadius: 999,
              backgroundColor: barColor,
            }}
          />
        </View>
      )}
      {!!usage.cacheReadTokens && (
        <Txt kind="meta" style={{ fontSize: 11.5, color: c.muted, fontVariant: ['tabular-nums'] }}>
          {t(`缓存命中 ${formatTokenCount(usage.cacheReadTokens)}`, `Cache read ${formatTokenCount(usage.cacheReadTokens)}`)}
        </Txt>
      )}
    </View>
  )
})

export const CompactionDivider = memo(function CompactionDivider({ marker }: { marker: CompactionMarker }) {
  const { c, t, feedback, reduceMotion } = useKit()
  const [open, setOpen] = useState(false)
  const chevronStyle = useRotation(open, reduceMotion, '0deg', '90deg')
  const isClear = marker.kind === 'clear'
  const label = isClear
    ? t('上下文已清空', 'Context cleared')
    : marker.beforeTokens && marker.afterTokens
      ? t(
          `上下文已压缩 · ${formatTokenCount(marker.beforeTokens)} → ${formatTokenCount(marker.afterTokens)}`,
          `Context compacted · ${formatTokenCount(marker.beforeTokens)} → ${formatTokenCount(marker.afterTokens)}`,
        )
      : t('上下文已压缩', 'Context compacted')
  const expandable = !isClear && Boolean(marker.summary?.trim())
  const pillSpring = useScalePress(reduceMotion, 0.97, !expandable)

  return (
    <View style={{ paddingHorizontal: 16, paddingTop: 14, paddingBottom: 4, gap: 6 }}>
      <View style={[styles.row, { gap: 10 }]}>
        <View style={{ flex: 1, height: StyleSheet.hairlineWidth, backgroundColor: c.border }} />
        <Animated.View style={{ maxWidth: '78%', transform: [{ scale: pillSpring.scale }] }}>
          <Pressable
            disabled={!expandable}
            hitSlop={expandable ? { top: 8, bottom: 8, left: 6, right: 6 } : undefined}
            accessibilityRole={expandable ? 'button' : 'text'}
            accessibilityState={expandable ? { expanded: open } : undefined}
            accessibilityLabel={label}
            onPressIn={pillSpring.onPressIn}
            onPressOut={pillSpring.onPressOut}
            onPress={() => {
              if (!expandable) return
              feedback('select')
              setOpen((v) => !v)
            }}
            style={({ pressed }) => [
              styles.row,
              {
                gap: 5,
                maxWidth: '100%',
                paddingHorizontal: 10,
                paddingVertical: 4,
                borderRadius: 999,
                borderCurve: 'continuous',
                backgroundColor: pressed ? c.hover : c.surface,
                borderWidth: StyleSheet.hairlineWidth,
                borderColor: c.border,
              },
            ]}
          >
            {isClear ? (
              <Eraser size={12} strokeWidth={1.85} color={c.muted} />
            ) : (
              <Sparkles size={12} strokeWidth={1.85} color={c.indigo} />
            )}
            <Txt
              kind="meta"
              numberOfLines={1}
              ellipsizeMode="tail"
              style={{ fontSize: 11.5, color: c.secondary, fontVariant: ['tabular-nums'], flexShrink: 1, minWidth: 0 }}
            >
              {label}
            </Txt>
            {expandable && (
              <Animated.View style={chevronStyle}>
                <ChevronRight size={12} strokeWidth={2} color={c.muted} />
              </Animated.View>
            )}
          </Pressable>
        </Animated.View>
        <View style={{ flex: 1, height: StyleSheet.hairlineWidth, backgroundColor: c.border }} />
      </View>
      {open && !!marker.summary && (
        <RevealMotion animate reduce={reduceMotion} offset={-4} duration={135}>
          <SurfaceCard style={{ padding: 12, borderRadius: 12 }}>
            <Txt kind="meta" selectable style={{ color: c.secondary, lineHeight: 19 }}>
              {marker.summary}
            </Txt>
          </SurfaceCard>
        </RevealMotion>
      )}
    </View>
  )
})

const ProgressStripPill = memo(function ProgressStripPill({
  label,
  borderColor,
  maxWidth,
  onPress,
  children,
}: {
  label: string
  borderColor: string
  maxWidth?: number
  onPress: () => void
  children: ReactNode
}) {
  const { c, reduceMotion } = useKit()
  const springPress = useScalePress(reduceMotion, 0.97)
  return (
    <Animated.View style={{ transform: [{ scale: springPress.scale }] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={label}
        hitSlop={{ top: 7, bottom: 7, left: 3, right: 3 }}
        onPressIn={springPress.onPressIn}
        onPressOut={springPress.onPressOut}
        onPress={onPress}
        style={({ pressed }) => [
          styles.row,
          {
            gap: 6,
            minHeight: 30,
            paddingHorizontal: 11,
            paddingVertical: 5,
            borderRadius: 999,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : c.surface,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor,
            maxWidth,
          },
        ]}
      >
        {children}
      </Pressable>
    </Animated.View>
  )
})

const PlanCopyButton = memo(function PlanCopyButton({ planText }: { planText: string }) {
  const { t, feedback, notice } = useKit()
  const [copiedPlan, setCopiedPlan] = useState(false)
  useEffect(() => {
    if (!copiedPlan) return
    const timer = setTimeout(() => setCopiedPlan(false), 1600)
    return () => clearTimeout(timer)
  }, [copiedPlan])
  return (
    <Button
      variant="secondary"
      icon={copiedPlan ? Check : Copy}
      label={copiedPlan ? t('已复制方案', 'Copied plan') : t('复制方案', 'Copy plan')}
      onPress={() => {
        Clipboard.setStringAsync(planText)
          .then(() => {
            setCopiedPlan(true)
            feedback('confirm')
            notice(t('已复制执行方案', 'Plan copied'))
          })
          .catch(() => notice(t('复制失败', 'Could not copy')))
      }}
    />
  )
})

export const WorkProgressStrip = memo(function WorkProgressStrip({
  hostKey,
  conversationId,
  writable = false,
  online = false,
  todos,
  plan,
  goal,
  running = false,
}: {
  hostKey?: string
  conversationId?: string
  writable?: boolean
  online?: boolean
  todos?: TodoItem[]
  plan?: PlanState
  goal?: GoalState
  running?: boolean
}) {
  const { c, t, feedback, notice } = useKit()
  const [sheet, setSheet] = useState<'todos' | 'plan' | 'goal' | null>(null)
  const [controlBusy, setControlBusy] = useState(false)
  const canMutate = Boolean(hostKey && conversationId && writable && online && !controlBusy)
  const hasIncompleteTodos = Boolean(
    todos?.some((x) => x.status !== 'completed' && x.status !== 'cancelled'),
  )
  const hasPlan = Boolean(plan?.plan?.trim() || plan?.mode === 'plan')
  const hasGoal = Boolean(goal && (goal.objective?.trim() || goal.criteria.length > 0))
  const showStrip = hasIncompleteTodos || hasPlan || hasGoal
  if (!showStrip && !sheet) return null

  const todoDone = todos?.filter((x) => x.status === 'completed').length ?? 0
  const todoTotal = todos?.length ?? 0
  const activeTodo = todos?.find((x) => x.status === 'in_progress')
  const goalDone = goal?.criteria.filter((x) => x.verified).length ?? 0
  const goalTotal = goal?.criteria.length ?? 0
  const goalMeta = goal ? goalStatusInfo(goal.status, t) : undefined
  const goalColor =
    goalMeta?.tone === 'success'
      ? c.success
      : goalMeta?.tone === 'danger'
        ? c.danger
        : goalMeta?.tone === 'warning'
          ? c.warning
          : goalMeta?.tone === 'muted'
            ? c.muted
            : c.accent

  return (
    <>
      {showStrip && (
        <ScrollView
          horizontal
          showsHorizontalScrollIndicator={false}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{
            paddingHorizontal: 12,
            paddingTop: 4,
            paddingBottom: 2,
            gap: 8,
          }}
        >
          {hasIncompleteTodos && (
            <ProgressStripPill
              label={t('查看代理待办清单', 'View agent checklist')}
              borderColor={activeTodo ? c.softLine : c.border}
              maxWidth={260}
              onPress={() => {
                feedback('select')
                setSheet('todos')
              }}
            >
              {activeTodo && running ? (
                <ThinkingOrb size={13} color={c.accent} />
              ) : (
                <ListTodo size={13} strokeWidth={1.85} color={c.secondary} />
              )}
              <Txt
                kind="meta"
                numberOfLines={1}
                style={{
                  fontSize: 12.5,
                  fontWeight: '500',
                  color: c.text,
                  flexShrink: 1,
                  fontVariant: ['tabular-nums'],
                }}
              >
                {activeTodo
                  ? `${todoDone}/${todoTotal} · ${activeTodo.content}`
                  : t(`待办 ${todoDone}/${todoTotal}`, `Tasks ${todoDone}/${todoTotal}`)}
              </Txt>
              <ChevronRight size={13} strokeWidth={1.8} color={c.muted} />
            </ProgressStripPill>
          )}
          {hasGoal && goal && (
            <ProgressStripPill
              label={t('查看目标验收进度', 'View goal criteria')}
              borderColor={goalMeta?.tone === 'success' || goalMeta?.tone === 'danger' ? goalColor : c.border}
              maxWidth={240}
              onPress={() => {
                feedback('select')
                setSheet('goal')
              }}
            >
              <Target size={13} strokeWidth={1.85} color={goalColor} />
              <Txt
                kind="meta"
                numberOfLines={1}
                style={{
                  fontSize: 12.5,
                  fontWeight: '500',
                  color: c.text,
                  flexShrink: 1,
                  fontVariant: ['tabular-nums'],
                }}
              >
                {goalTotal > 0
                  ? t(`目标 ${goalDone}/${goalTotal}`, `Goal ${goalDone}/${goalTotal}`)
                  : goal.objective || t('目标进度', 'Goal')}
              </Txt>
              <ChevronRight size={13} strokeWidth={1.8} color={c.muted} />
            </ProgressStripPill>
          )}
          {hasPlan && plan && (
            <ProgressStripPill
              label={t('查看执行方案', 'View plan')}
              borderColor={plan?.mode === 'plan' ? c.accent : c.border}
              onPress={() => {
                feedback('select')
                setSheet('plan')
              }}
            >
              <FileText size={13} strokeWidth={1.85} color={plan?.mode === 'plan' ? c.accent : c.secondary} />
              <Txt
                kind="meta"
                numberOfLines={1}
                ellipsizeMode="tail"
                style={{ fontSize: 12.5, fontWeight: '500', color: plan?.mode === 'plan' ? c.accent : c.text }}
              >
                {plan?.mode === 'plan' ? t('规划模式', 'Plan mode') : t('执行方案', 'Plan')}
              </Txt>
              <ChevronRight size={13} strokeWidth={1.8} color={c.muted} />
            </ProgressStripPill>
          )}
        </ScrollView>
      )}

      {sheet === 'todos' && todos && (
        <Sheet
          title={t(`代理待办 · ${todoDone}/${todoTotal}`, `Checklist · ${todoDone}/${todoTotal}`)}
          close={() => setSheet(null)}
        >
          <View style={[styles.pad, { gap: 10 }]}>
            {todos.map((item) => {
              const done = item.status === 'completed'
              const active = item.status === 'in_progress'
              return (
                <View
                  key={item.id}
                  style={[
                    styles.row,
                    {
                      alignItems: 'flex-start',
                      gap: 10,
                      padding: 12,
                      borderRadius: 12,
                      borderCurve: 'continuous',
                      backgroundColor: active ? c.soft : c.surface,
                      borderWidth: StyleSheet.hairlineWidth,
                      borderColor: active ? c.softLine : c.border,
                    },
                  ]}
                >
                  <View style={{ paddingTop: 2 }}>
                    {done ? (
                      <CheckCircle2 size={16} strokeWidth={2} color={c.success} />
                    ) : active ? (
                      <CircleDot size={16} strokeWidth={2} color={c.accent} />
                    ) : (
                      <Circle size={16} strokeWidth={1.75} color={c.muted} />
                    )}
                  </View>
                  <View style={{ flex: 1, gap: 2 }}>
                    <Txt
                      style={{
                        fontSize: 14.5,
                        lineHeight: 20,
                        fontWeight: active ? '600' : '400',
                        color: done ? c.muted : c.text,
                        textDecorationLine: done || item.status === 'cancelled' ? 'line-through' : 'none',
                      }}
                    >
                      {item.content}
                    </Txt>
                    {!!item.description && (
                      <Txt kind="meta" style={{ color: c.secondary }}>
                        {item.description}
                      </Txt>
                    )}
                  </View>
                </View>
              )
            })}
          </View>
        </Sheet>
      )}

      {sheet === 'goal' && goal && (
        <Sheet title={t('目标与验收标准', 'Goal & criteria')} close={() => setSheet(null)}>
          <View style={[styles.pad, { gap: 12 }]}>
            {!!goal.objective && (
              <SurfaceCard style={{ padding: 14, gap: 4 }}>
                <Txt kind="meta">{t('目标', 'Objective')}</Txt>
                <Txt kind="label" selectable style={{ lineHeight: 21 }}>
                  {goal.objective}
                </Txt>
                {(goalMeta?.label || goal.progressSummary || goal.statusReason) && (
                  <Txt kind="meta" style={{ paddingTop: 4, color: goalMeta?.tone === 'danger' ? c.danger : c.muted }}>
                    {join(goalMeta?.label, goal.progressSummary, goal.statusReason)}
                  </Txt>
                )}
              </SurfaceCard>
            )}
            {canMutate && !!mobile.goalControl && (
              <View style={[styles.row, { flexWrap: 'wrap', gap: 8 }]}>
                {(goal.status === 'active' || goal.status === 'verifying' || goal.status === 'waiting') && (
                  <Button
                    variant="secondary"
                    icon={Pause}
                    disabled={controlBusy}
                    label={t('暂停目标', 'Pause')}
                    onPress={() => {
                      if (!hostKey || !conversationId || !mobile.goalControl) return
                      setControlBusy(true)
                      feedback('confirm')
                      void mobile
                        .goalControl(hostKey, conversationId, { kind: 'pause' })
                        .then(() => notice(t('已暂停持久目标', 'Goal paused')))
                        .catch((err) => notice(problem(err, t)))
                        .finally(() => setControlBusy(false))
                    }}
                  />
                )}
                {(goal.status === 'paused' || goal.status === 'blocked') && (
                  <Button
                    variant="primary"
                    icon={Play}
                    disabled={controlBusy}
                    label={t('恢复执行', 'Resume')}
                    onPress={() => {
                      if (!hostKey || !conversationId || !mobile.goalControl) return
                      setControlBusy(true)
                      feedback('confirm')
                      void mobile
                        .goalControl(hostKey, conversationId, { kind: 'resume' })
                        .then(() => {
                          notice(t('已恢复持久目标', 'Goal resumed'))
                          setSheet(null)
                        })
                        .catch((err) => notice(problem(err, t)))
                        .finally(() => setControlBusy(false))
                    }}
                  />
                )}
                {goal.status !== 'completed' && goal.status !== 'cancelled' && (
                  <Button
                    variant="secondary"
                    icon={XCircle}
                    disabled={controlBusy}
                    label={t('取消目标', 'Cancel goal')}
                    onPress={() => {
                      if (!hostKey || !conversationId || !mobile.goalControl) return
                      setControlBusy(true)
                      feedback('confirm')
                      void mobile
                        .goalControl(hostKey, conversationId, { kind: 'cancel' })
                        .then(() => {
                          notice(t('已取消持久目标', 'Goal cancelled'))
                          setSheet(null)
                        })
                        .catch((err) => notice(problem(err, t)))
                        .finally(() => setControlBusy(false))
                    }}
                  />
                )}
              </View>
            )}
            {goal.criteria.map((cr) => (
              <View
                key={cr.id}
                style={[
                  styles.row,
                  {
                    alignItems: 'flex-start',
                    gap: 10,
                    padding: 12,
                    borderRadius: 12,
                    borderCurve: 'continuous',
                    backgroundColor: c.surface,
                    borderWidth: StyleSheet.hairlineWidth,
                    borderColor: cr.verified ? c.success : c.border,
                  },
                ]}
              >
                <View style={{ paddingTop: 2 }}>
                  {cr.verified ? (
                    <CheckCircle2 size={16} strokeWidth={2} color={c.success} />
                  ) : (
                    <Circle size={16} strokeWidth={1.75} color={c.muted} />
                  )}
                </View>
                <View style={{ flex: 1, gap: 4 }}>
                  <Txt style={{ fontSize: 14.5, lineHeight: 20, color: c.text }} selectable>
                    {cr.text}
                  </Txt>
                  {!!cr.evidence && (
                    <Txt kind="meta" selectable style={{ color: c.secondary }}>
                      {cr.evidence}
                    </Txt>
                  )}
                </View>
              </View>
            ))}
          </View>
        </Sheet>
      )}

      {sheet === 'plan' && plan && (
        <Sheet title={plan.title || t('执行方案', 'Execution plan')} close={() => setSheet(null)}>
          <View style={[styles.pad, { gap: 12 }]}>
            <View style={[styles.row, { justifyContent: 'space-between', flexWrap: 'wrap', gap: 8 }]}>
              {canMutate && !running && !!mobile.setPlanMode && (
                <Button
                  variant="secondary"
                  disabled={controlBusy}
                  label={plan.mode === 'plan' ? t('切回执行模式', 'Switch to Act mode') : t('切到规划模式', 'Switch to Plan mode')}
                  onPress={() => {
                    if (!hostKey || !conversationId || !mobile.setPlanMode) return
                    const nextMode = plan.mode === 'plan' ? 'act' : 'plan'
                    setControlBusy(true)
                    feedback('confirm')
                    void mobile
                      .setPlanMode(hostKey, conversationId, nextMode)
                      .then(() => notice(nextMode === 'plan' ? t('已开启规划模式', 'Plan mode enabled') : t('已切换为执行模式', 'Act mode enabled')))
                      .catch((err) => notice(problem(err, t)))
                      .finally(() => setControlBusy(false))
                  }}
                />
              )}
              {!!plan.plan && <PlanCopyButton planText={plan.plan} />}
            </View>
            {canMutate && !running && !!plan.plan?.trim() && !!mobile.executePlan && (
              <Button
                variant="primary"
                icon={Play}
                disabled={controlBusy}
                label={t('批准并开始执行方案', 'Approve & execute plan')}
                onPress={() => {
                  if (!hostKey || !conversationId || !mobile.executePlan) return
                  setControlBusy(true)
                  feedback('confirm')
                  void mobile
                    .executePlan(hostKey, conversationId)
                    .then(() => {
                      notice(t('已批准并开始执行方案', 'Plan approved and executing'))
                      setSheet(null)
                    })
                    .catch((err) => notice(problem(err, t)))
                    .finally(() => setControlBusy(false))
                }}
              />
            )}
            {plan.plan ? (
              <Reply body={plan.plan} />
            ) : (
              <Txt kind="meta" style={{ color: c.muted }}>
                {t('当前处于规划模式，发送需求后代理将在此生成执行方案供你审批。', 'Plan mode is active. Send your request and the agent will draft an execution plan here for approval.')}
              </Txt>
            )}
          </View>
        </Sheet>
      )}
    </>
  )
})

const REASONING_LEVELS: { id: string; zh: string; en: string }[] = [
  { id: '', zh: '默认', en: 'Default' },
  { id: 'low', zh: '低', en: 'Low' },
  { id: 'medium', zh: '中', en: 'Medium' },
  { id: 'high', zh: '高', en: 'High' },
  { id: 'xhigh', zh: '极高', en: 'XHigh' },
]

export function RuntimePickerSheet({
  host: h,
  conversationId,
  projectId,
  currentAgentId,
  currentAgentName,
  currentModel,
  currentReasoning,
  runtimeLocked,
  running,
  close,
}: {
  host: Host
  conversationId: string
  projectId?: string
  currentAgentId?: string
  currentAgentName?: string
  currentModel?: string
  currentReasoning?: string
  runtimeLocked?: boolean
  running?: boolean
  close: () => void
}) {
  const { c, t, feedback, notice } = useKit()
  const list = useAgentCatalog(h, projectId)
  const [selectedAgentId, setSelectedAgentId] = useState<string | undefined>(currentAgentId)
  const [selectedModel, setSelectedModel] = useState<Agent['models'][number] | undefined>(undefined)
  const [reasoning, setReasoning] = useState<string>(currentReasoning || '')

  const resolvedAgent = useMemo(() => {
    const all = list.data || []
    if (selectedAgentId) {
      const hit = all.find((a) => a.id === selectedAgentId)
      if (hit) return hit
    }
    if (currentAgentName) {
      const byName = all.find((a) => a.name.toLowerCase() === currentAgentName.toLowerCase())
      if (byName) return byName
    }
    return all.find((a) => !a.unavailable) || all[0]
  }, [list.data, selectedAgentId, currentAgentName])

  useEffect(() => {
    if (!resolvedAgent) return
    if (!selectedAgentId) setSelectedAgentId(resolvedAgent.id)
    if (!selectedModel && currentModel) {
      const hit = resolvedAgent.models.find((m) => m.id === currentModel || m.name === currentModel)
      if (hit) setSelectedModel(hit)
    }
  }, [resolvedAgent, selectedAgentId, selectedModel, currentModel])

  const effectiveModel = selectedModel || resolvedAgent?.models.find((m) => m.id === currentModel) || resolvedAgent?.models[0]
  const isExternal = Boolean(resolvedAgent && resolvedAgent.id !== 'builtin' && resolvedAgent.id !== 'chat')

  const apply = () => {
    if (running || !resolvedAgent || resolvedAgent.unavailable || !mobile.setRuntime) return
    const nextReasoning = isExternal && reasoning ? reasoning : undefined
    const runtimeScope = localOutboxScope(h.key, h.environmentId, conversationId)
    setOptimisticRuntime(runtimeScope, {
      agentId: resolvedAgent.id,
      agentName: resolvedAgent.name,
      model: effectiveModel?.id,
      reasoningEffort: nextReasoning,
      appliedAt: Date.now(),
    })
    feedback('confirm')
    close()
    void mobile
      .setRuntime(h.key, conversationId, {
        agentId: resolvedAgent.id,
        model: effectiveModel?.id,
        providerId: effectiveModel?.providerId,
        reasoning: nextReasoning,
      })
      .catch((err) => {
        clearOptimisticRuntime(runtimeScope)
        notice(problem(err, t))
      })
  }

  return (
    <Sheet title={t('切换代理与模型', 'Switch agent & model')} close={close} tall>
      {running && (
        <Txt kind="meta" style={{ color: c.warning, paddingHorizontal: 20, paddingTop: 10 }}>
          {t(
            '当前对话正在生成回复，请等待完成或停止后再切换代理与模型。',
            'Wait for the active turn to finish or stop it before switching agent or model.',
          )}
        </Txt>
      )}
      {!running && runtimeLocked && (
        <Txt kind="meta" style={{ color: c.muted, paddingHorizontal: 20, paddingTop: 10 }}>
          {t(
            '此对话已绑定当前代理，可调整模型或思考强度；如需更换代理请新建对话。',
            'This conversation is bound to its current agent. You can switch model or reasoning effort, or start a new thread to change agents.',
          )}
        </Txt>
      )}
      <Loading state={list} />
      {!!list.data?.length && (
        <AgentSelectorRow
          agents={list.data}
          selectedId={resolvedAgent?.id}
          disabledAll={running}
          lockedOther={runtimeLocked}
          onSelect={(a) => {
            setSelectedAgentId(a.id)
            setSelectedModel(a.models[0])
          }}
        />
      )}
      {isExternal && (
        <View style={{ paddingTop: 10 }}>
          <Txt
            kind="meta"
            style={{ fontSize: 12.5, fontWeight: '600', color: c.secondary, paddingHorizontal: 20, paddingBottom: 8 }}
          >
            {t('思考强度', 'Reasoning effort')}
          </Txt>
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{ paddingHorizontal: 16, paddingBottom: 4, gap: 8 }}
          >
            {REASONING_LEVELS.map((lvl) => {
              const active = reasoning === lvl.id
              const text = t(lvl.zh, lvl.en)
              return (
                <Pressable
                  key={lvl.id || 'default'}
                  accessibilityRole="button"
                  accessibilityState={{ selected: active }}
                  hitSlop={{ top: 5, bottom: 5, left: 2, right: 2 }}
                  disabled={running}
                  onPress={() => {
                    feedback('select')
                    setReasoning(lvl.id)
                  }}
                  style={({ pressed }) => [
                    styles.centered,
                    {
                      minHeight: 34,
                      paddingHorizontal: 13,
                      paddingVertical: 6,
                      borderRadius: 999,
                      borderCurve: 'continuous',
                      backgroundColor: active ? c.soft : pressed ? c.hover : c.surface,
                      borderWidth: 1,
                      borderColor: active ? c.softLine : c.border,
                      transform: pressed ? [{ scale: 0.97 }] : undefined,
                    },
                  ]}
                >
                  <Txt
                    kind="meta"
                    accessible={false}
                    accessibilityElementsHidden
                    importantForAccessibility="no-hide-descendants"
                    style={{ fontSize: 13, fontWeight: '600', height: 0, opacity: 0 }}
                  >
                    {text}
                  </Txt>
                  <Txt
                    kind="meta"
                    style={{
                      fontSize: 13,
                      color: active ? c.accent : c.text,
                      fontWeight: active ? '600' : '500',
                    }}
                  >
                    {text}
                  </Txt>
                </Pressable>
              )
            })}
          </ScrollView>
        </View>
      )}
      {resolvedAgent && resolvedAgent.models.length > 0 && (
        <ModelGroupList
          models={resolvedAgent.models}
          selected={effectiveModel}
          agentName={resolvedAgent.name}
          onSelect={(m) => setSelectedModel(m)}
        />
      )}
      <View style={styles.pad}>
        <Button
          label={t('应用设置', 'Apply changes')}
          disabled={running || !resolvedAgent || !!resolvedAgent.unavailable || list.busy}
          onPress={apply}
        />
      </View>
    </Sheet>
  )
}

export function ConversationRenameSheet({
  hostKey,
  conversationId,
  initialTitle,
  close,
}: {
  hostKey: string
  conversationId: string
  initialTitle: string
  close: () => void
}) {
  const { c, dark, t, feedback, notice } = useKit()
  const [value, setValue] = useState(initialTitle)
  const [busy, setBusy] = useState(false)
  const clean = value.trim()
  const canSave = !busy && clean.length > 0 && clean !== initialTitle.trim()

  const save = () => {
    if (!canSave || !mobile.renameConversation) return
    setBusy(true)
    feedback('confirm')
    void mobile
      .renameConversation(hostKey, conversationId, clean)
      .then(() => {
        notice(t('已更新对话标题', 'Conversation renamed'))
        close()
      })
      .catch((err) => {
        setBusy(false)
        notice(problem(err, t))
      })
  }

  return (
    <Sheet title={t('重命名对话', 'Rename conversation')} close={close}>
      <View style={[styles.pad, { gap: 12 }]}>
        <SurfaceCard style={{ paddingHorizontal: 12, paddingVertical: 10 }}>
          <TextInput
            autoFocus
            value={value}
            onChangeText={setValue}
            maxLength={240}
            placeholder={t('输入对话标题…', 'Conversation title…')}
            placeholderTextColor={c.muted}
            keyboardAppearance={dark ? 'dark' : 'light'}
            returnKeyType="done"
            onSubmitEditing={save}
            style={[styles.body, { color: c.text, fontSize: 15.5, padding: 0 }]}
          />
        </SurfaceCard>
        <Button
          variant="primary"
          label={busy ? t('保存中…', 'Saving…') : t('保存标题', 'Save title')}
          disabled={!canSave}
          onPress={save}
        />
      </View>
    </Sheet>
  )
}

export function GoalSetupSheet({
  hostKey,
  conversationId,
  initialObjective = '',
  isEdit = false,
  close,
}: {
  hostKey: string
  conversationId: string
  initialObjective?: string
  isEdit?: boolean
  close: () => void
}) {
  const { c, dark, t, feedback, notice } = useKit()
  const [objective, setObjective] = useState(initialObjective)
  const [busy, setBusy] = useState(false)
  const clean = objective.trim()
  const canSubmit = !busy && clean.length > 0

  const submit = () => {
    if (!canSubmit || !mobile.goalControl) return
    setBusy(true)
    feedback('confirm')
    void mobile
      .goalControl(hostKey, conversationId, { kind: isEdit ? 'edit' : 'start', objective: clean })
      .then(() => {
        notice(isEdit ? t('已更新持久目标', 'Goal updated') : t('已启动持久目标', 'Goal started'))
        close()
      })
      .catch((err) => {
        setBusy(false)
        notice(problem(err, t))
      })
  }

  return (
    <Sheet title={isEdit ? t('编辑持久目标', 'Edit goal') : t('启动持久目标', 'Start goal')} close={close}>
      <View style={[styles.pad, { gap: 12 }]}>
        <Txt kind="meta" style={{ color: c.secondary }}>
          {t(
            '设定明确的终态验收目标后，代理将持续推进并逐项核验标准，直到目标全部达成。',
            'Define a clear end-state objective; the agent will keep iterating and verifying criteria until fully achieved.',
          )}
        </Txt>
        <SurfaceCard style={{ padding: 12 }}>
          <TextInput
            autoFocus
            multiline
            value={objective}
            onChangeText={setObjective}
            maxLength={4000}
            placeholder={t('描述需要彻底完成的任务与验收要求…', 'Describe the goal and acceptance requirements…')}
            placeholderTextColor={c.muted}
            keyboardAppearance={dark ? 'dark' : 'light'}
            style={[styles.body, { color: c.text, fontSize: 15, minHeight: 88, textAlignVertical: 'top', padding: 0 }]}
          />
        </SurfaceCard>
        <Button
          variant="primary"
          icon={Target}
          label={busy ? t('提交中…', 'Submitting…') : isEdit ? t('更新目标', 'Update goal') : t('启动目标', 'Start goal')}
          disabled={!canSubmit}
          onPress={submit}
        />
      </View>
    </Sheet>
  )
}

export type NativeSubagentEntry = {
  id: string
  displayName: string
  status: string
  generation: number
  activity?: string
  model?: string
  revivable?: boolean
}

type TranscriptEntry = {
  id: string
  kind: string
  role: string
  content: string
  timestamp?: number
}

export function SubagentHubSheet({
  hostKey,
  conversationId,
  writable,
  online,
  hasActiveRun = false,
  delegations = [],
  initialNativeAgents,
  initialSelectedId,
  onOpenConversation,
  onCancelDelegation,
  close,
}: {
  hostKey: string
  conversationId: string
  writable: boolean
  online: boolean
  hasActiveRun?: boolean
  delegations?: readonly Subagent[]
  initialNativeAgents?: readonly NativeSubagentEntry[]
  initialSelectedId?: string | null
  onOpenConversation?: (conversationId: string) => void
  onCancelDelegation?: (taskId: string, name: string) => void
  close: () => void
}) {
  const { c, dark, t, zh, feedback, notice } = useKit()
  const [agents, setAgents] = useState<NativeSubagentEntry[]>(() =>
    initialNativeAgents ? [...initialNativeAgents] : [],
  )
  const [loading, setLoading] = useState(() => !initialNativeAgents && Boolean(online && mobile.subagentRoster))
  const [selectedId, setSelectedId] = useState<string | null>(initialSelectedId ?? null)
  const [expandedTranscriptId, setExpandedTranscriptId] = useState<string | null>(initialSelectedId ?? null)
  const [transcripts, setTranscripts] = useState<
    Record<string, { loading: boolean; entries: TranscriptEntry[]; error?: string }>
  >({})
  const [message, setMessage] = useState('')
  const [busyId, setBusyId] = useState<string | null>(null)

  const delegatedThreads = useMemo(
    () => delegations.filter((d) => Boolean(d.threadId || d.currentTaskId)),
    [delegations],
  )

  const refresh = useCallback(() => {
    if (!mobile.subagentRoster || !online) {
      setLoading(false)
      return
    }
    setLoading(true)
    void mobile
      .subagentRoster(hostKey, conversationId)
      .then((res) => {
        setAgents(res.agents)
        setSelectedId((prev) => {
          if (prev && res.agents.some((a) => a.id === prev)) return prev
          if (initialSelectedId && res.agents.some((a) => a.id === initialSelectedId)) return initialSelectedId
          return res.agents[0]?.id ?? null
        })
      })
      .catch((err) => notice(problem(err, t)))
      .finally(() => setLoading(false))
  }, [hostKey, conversationId, online, initialSelectedId, notice, t])

  useEffect(() => {
    refresh()
  }, [refresh])

  const loadTranscript = useCallback(
    (ag: NativeSubagentEntry) => {
      if (!online || !mobile.subagentTranscript) return
      setTranscripts((prev) => ({
        ...prev,
        [ag.id]: { loading: true, entries: prev[ag.id]?.entries ?? [] },
      }))
      void mobile
        .subagentTranscript(hostKey, conversationId, ag.id, ag.generation)
        .then((page) => {
          setTranscripts((prev) => ({
            ...prev,
            [ag.id]: { loading: false, entries: page.entries.slice(-8) },
          }))
        })
        .catch((err) => {
          setTranscripts((prev) => ({
            ...prev,
            [ag.id]: { loading: false, entries: prev[ag.id]?.entries ?? [], error: problem(err, t) },
          }))
        })
    },
    [hostKey, conversationId, online, t],
  )

  useEffect(() => {
    if (!expandedTranscriptId) return
    const target = agents.find((a) => a.id === expandedTranscriptId)
    if (!target || transcripts[target.id]) return
    loadTranscript(target)
  }, [expandedTranscriptId, agents, transcripts, loadTranscript])

  const selectedAgent = useMemo(
    () => (selectedId ? agents.find((a) => a.id === selectedId) : undefined),
    [agents, selectedId],
  )
  const canMessageSelected = Boolean(
    writable && online && selectedAgent && selectedAgent.revivable !== false && mobile.sendSubagent,
  )

  const sendIrc = () => {
    if (!selectedAgent || selectedAgent.revivable === false || !message.trim() || !mobile.sendSubagent || busyId) {
      return
    }
    setBusyId(selectedAgent.id)
    feedback('confirm')
    void mobile
      .sendSubagent(hostKey, conversationId, selectedAgent.id, message.trim())
      .then(() => {
        setMessage('')
        notice(t('已向子代理发送消息', 'Message sent to subagent'))
        refresh()
      })
      .catch((err) => notice(problem(err, t)))
      .finally(() => setBusyId(null))
  }

  const hasDelegations = delegatedThreads.length > 0
  const hasNativeAgents = agents.length > 0
  const isEmpty = !loading && !hasDelegations && !hasNativeAgents

  return (
    <Sheet title={t('子代理协作', 'Subagents')} close={close} tall>
      <View style={[styles.pad, { gap: 12 }]}>
        {loading && !hasDelegations && !hasNativeAgents && (
          <Txt kind="meta" style={{ color: c.muted }}>
            {t('正在同步子代理状态…', 'Loading subagents…')}
          </Txt>
        )}
        {isEmpty && (
          <Txt kind="meta" style={{ color: c.muted }}>
            {t('当前对话暂无子代理或委派子任务。', 'No subagents or delegated threads in this conversation.')}
          </Txt>
        )}
        {hasDelegations && (
          <View style={{ gap: 8 }}>
            {hasNativeAgents && (
              <Txt kind="meta" style={{ fontWeight: '600', color: c.secondary }}>
                {t(`委派子对话 · ${delegatedThreads.length}`, `Delegated threads · ${delegatedThreads.length}`)}
              </Txt>
            )}
            {delegatedThreads.map((d) => {
              const live = isDelegationLive(d, online, hasActiveRun)
              const norm = normalizeSubagentStatus(d.status)
              const offlineStale =
                !online && (norm === 'running' || Boolean(d.waitingForInput) || Boolean(d.cancellable))
              const effectiveStatus = live ? 'running' : norm === 'running' ? 'unknown' : norm
              const statusText =
                live && d.waitingForInput
                  ? t('需要回答', 'Needs input')
                  : offlineStale
                    ? t('离线暂存', 'Offline')
                    : formatSubagentStatus(effectiveStatus, zh)
              const canOpen = Boolean(d.threadId && d.threadId !== conversationId && onOpenConversation)
              const canCancel = Boolean(online && writable && d.cancellable && d.currentTaskId && onCancelDelegation)
              return (
                <SurfaceCard
                  key={`${d.id}:${d.currentTaskId ?? ''}`}
                  style={{
                    padding: 12,
                    gap: 6,
                    borderColor: live && d.waitingForInput ? c.warning : c.border,
                    borderWidth: live && d.waitingForInput ? 1 : StyleSheet.hairlineWidth,
                  }}
                >
                  <View style={[styles.row, { justifyContent: 'space-between', gap: 8 }]}>
                    <Pressable
                      accessibilityRole={canOpen ? 'button' : 'text'}
                      disabled={!canOpen}
                      onPress={() => {
                        if (!d.threadId || !onOpenConversation) return
                        feedback('select')
                        close()
                        onOpenConversation(d.threadId)
                      }}
                      style={{ flex: 1, gap: 3 }}
                    >
                      <View style={[styles.row, { gap: 6 }]}>
                        {live ? (
                          <ThinkingOrb size={12} color={d.waitingForInput ? c.warning : c.accent} />
                        ) : (
                          <GitBranch size={13} strokeWidth={1.85} color={norm === 'failed' ? c.danger : c.muted} />
                        )}
                        <Txt kind="label" numberOfLines={1} style={{ flex: 1 }}>
                          {d.name}
                        </Txt>
                      </View>
                      <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={{ color: live && d.waitingForInput ? c.warning : c.secondary }}>
                        {join(statusText, d.runtime, d.model, d.activity)}
                      </Txt>
                    </Pressable>
                    <View style={[styles.row, { gap: 6, flexShrink: 0 }]}>
                      {canCancel && d.currentTaskId && (
                        <Button
                          variant="secondary"
                          icon={Square}
                          label={t('停止', 'Stop')}
                          onPress={() => onCancelDelegation?.(d.currentTaskId!, d.name)}
                        />
                      )}
                      {canOpen && d.threadId && (
                        <Button
                          variant={live && d.waitingForInput ? 'primary' : 'secondary'}
                          icon={ArrowUpRight}
                          label={live && d.waitingForInput ? t('回答', 'Reply') : t('打开', 'Open')}
                          onPress={() => {
                            feedback('select')
                            close()
                            onOpenConversation?.(d.threadId!)
                          }}
                        />
                      )}
                    </View>
                  </View>
                </SurfaceCard>
              )
            })}
          </View>
        )}
        {hasNativeAgents && (
          <View style={{ gap: 8 }}>
            {hasDelegations && (
              <Txt kind="meta" style={{ fontWeight: '600', color: c.secondary }}>
                {t(`内置子代理 · ${agents.length}`, `Native subagents · ${agents.length}`)}
              </Txt>
            )}
            {agents.map((ag) => {
              const selected = ag.id === selectedId
              const isRunning = online && ag.status === 'running'
              const isTranscriptOpen = expandedTranscriptId === ag.id
              const tr = transcripts[ag.id]
              const statusLabel = formatNativeSubagentStatus(ag.status, zh)
              return (
                <SurfaceCard
                  key={ag.id}
                  style={{
                    padding: 12,
                    gap: 8,
                    borderColor: selected ? c.accent : c.border,
                    borderWidth: selected ? 1 : StyleSheet.hairlineWidth,
                  }}
                >
                  <Pressable
                    accessibilityRole="button"
                    accessibilityState={{ expanded: isTranscriptOpen }}
                    onPress={() => {
                      feedback('select')
                      setSelectedId(ag.id)
                      const nextExpanded = isTranscriptOpen ? null : ag.id
                      setExpandedTranscriptId(nextExpanded)
                      if (nextExpanded) loadTranscript(ag)
                    }}
                    style={[styles.row, { justifyContent: 'space-between', gap: 8 }]}
                  >
                    <View style={{ flex: 1, gap: 2 }}>
                      <View style={[styles.row, { gap: 6 }]}>
                        {isRunning && <ThinkingOrb size={12} color={c.sky} />}
                        <Txt kind="label" numberOfLines={1} style={{ flex: 1 }}>
                          {ag.displayName}
                        </Txt>
                      </View>
                      <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={{ color: c.secondary }}>
                        {join(
                          statusLabel,
                          ag.revivable === false ? t('不可唤醒', 'Not resumable') : undefined,
                          ag.model,
                          ag.activity,
                        )}
                      </Txt>
                    </View>
                    <View style={[styles.row, { gap: 6, flexShrink: 0 }]}>
                      {isRunning && writable && online && !!mobile.killSubagent && (
                        <Button
                          variant="secondary"
                          icon={Square}
                          disabled={busyId === ag.id}
                          label={t('停止', 'Kill')}
                          onPress={() => {
                            if (!mobile.killSubagent) return
                            setBusyId(ag.id)
                            feedback('confirm')
                            void mobile
                              .killSubagent(hostKey, conversationId, ag.id, ag.generation)
                              .then(() => {
                                notice(t('已中止子代理当前回合', 'Subagent stopped'))
                                refresh()
                              })
                              .catch((err) => notice(problem(err, t)))
                              .finally(() => setBusyId(null))
                          }}
                        />
                      )}
                      <ChevronRight
                        size={14}
                        strokeWidth={2}
                        color={c.muted}
                        style={isTranscriptOpen ? { transform: [{ rotate: '90deg' }] } : undefined}
                      />
                    </View>
                  </Pressable>
                  {isTranscriptOpen && (
                    <View
                      style={{
                        borderTopWidth: StyleSheet.hairlineWidth,
                        borderColor: c.border,
                        paddingTop: 8,
                        gap: 6,
                      }}
                    >
                      {tr?.loading ? (
                        <Txt kind="meta" style={{ color: c.muted }}>
                          {t('正在加载子代理记录…', 'Loading transcript…')}
                        </Txt>
                      ) : tr?.error ? (
                        <Txt kind="meta" style={{ color: c.danger }}>
                          {tr.error}
                        </Txt>
                      ) : tr?.entries.length ? (
                        tr.entries.map((entry) => (
                          <View
                            key={entry.id}
                            style={{
                              padding: 8,
                              borderRadius: 8,
                              backgroundColor: c.surface,
                              gap: 2,
                            }}
                          >
                            <Txt kind="meta" style={{ fontSize: 11, fontWeight: '600', color: c.muted }}>
                              {entry.role === 'user'
                                ? t('指令', 'Prompt')
                                : entry.role === 'assistant'
                                  ? ag.displayName
                                  : entry.role}
                            </Txt>
                            <Txt kind="meta" selectable numberOfLines={6} style={{ color: c.text, lineHeight: 18 }}>
                              {entry.content}
                            </Txt>
                          </View>
                        ))
                      ) : (
                        <Txt kind="meta" style={{ color: c.muted }}>
                          {t('暂无最近输出记录。', 'No recent transcript entries.')}
                        </Txt>
                      )}
                    </View>
                  )}
                </SurfaceCard>
              )
            })}
            {writable && online && selectedAgent && !!mobile.sendSubagent && (
              <View style={{ gap: 8, paddingTop: 4 }}>
                <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={{ fontWeight: '600', color: c.secondary }}>
                  {t(`发送给 ${selectedAgent.displayName}`, `Message ${selectedAgent.displayName}`)}
                </Txt>
                {selectedAgent.revivable === false ? (
                  <Txt kind="meta" style={{ color: c.muted }}>
                    {t('该子代理已结束且不可唤醒，无法继续发送消息。', 'This subagent has ended and cannot be resumed.')}
                  </Txt>
                ) : (
                  <>
                    <SurfaceCard style={{ padding: 10 }}>
                      <TextInput
                        multiline
                        value={message}
                        onChangeText={setMessage}
                        maxLength={8000}
                        placeholder={t('向选中的子代理发送补充指令或唤醒它…', 'Send instructions or wake the selected subagent…')}
                        placeholderTextColor={c.muted}
                        keyboardAppearance={dark ? 'dark' : 'light'}
                        style={[styles.body, { color: c.text, fontSize: 14.5, minHeight: 60, textAlignVertical: 'top', padding: 0 }]}
                      />
                    </SurfaceCard>
                    <Button
                      variant="primary"
                      icon={Send}
                      disabled={!canMessageSelected || !message.trim() || Boolean(busyId)}
                      label={t('发送给子代理', 'Send to subagent')}
                      onPress={sendIrc}
                    />
                  </>
                )}
              </View>
            )}
          </View>
        )}
      </View>
    </Sheet>
  )
}

export function ConversationLifecycleRows({
  host: h,
  conversationId,
  title,
  pinned = false,
  archived = false,
  canPin = false,
  onRequestRename,
  onDone,
  onDeleted,
}: {
  host: Host
  conversationId: string
  title: string
  pinned?: boolean
  archived?: boolean
  canPin?: boolean
  onRequestRename: () => void
  onDone?: () => void
  onDeleted?: () => void
}) {
  const { c, t, feedback, notice } = useKit()
  const [busy, setBusy] = useState(false)
  const isBotHome = useMemo(
    () => h.bots.some((b) => b.homeConversationId === conversationId),
    [h.bots, conversationId],
  )
  if (h.status !== 'online' || !h.writable) return null

  return (
    <>
      {!!mobile.renameConversation && (
        <Row
          icon={Pencil}
          disabled={busy}
          title={t('重命名对话', 'Rename conversation')}
          onPress={() => {
            onDone?.()
            onRequestRename()
          }}
        />
      )}
      {canPin && !archived && !!mobile.pinConversation && (
        <Row
          icon={pinned ? PinOff : Pin}
          disabled={busy}
          title={pinned ? t('取消钉住', 'Unpin conversation') : t('钉住对话', 'Pin conversation')}
          onPress={() => {
            if (!mobile.pinConversation) return
            setBusy(true)
            feedback('confirm')
            void mobile
              .pinConversation(h.key, conversationId, !pinned)
              .then(() => {
                notice(pinned ? t('已取消钉住', 'Unpinned') : t('已钉住对话', 'Pinned'))
                onDone?.()
              })
              .catch((err) => notice(problem(err, t)))
              .finally(() => setBusy(false))
          }}
        />
      )}
      {!isBotHome && !!mobile.archiveConversation && (
        <Row
          icon={archived ? ArchiveRestore : Archive}
          disabled={busy}
          title={archived ? t('恢复归档对话', 'Unarchive conversation') : t('归档对话', 'Archive conversation')}
          onPress={() => {
            if (!mobile.archiveConversation) return
            setBusy(true)
            feedback('confirm')
            void mobile
              .archiveConversation(h.key, conversationId, !archived)
              .then(() => {
                notice(archived ? t('已恢复对话', 'Conversation restored') : t('已归档对话', 'Conversation archived'))
                onDone?.()
              })
              .catch((err) => notice(problem(err, t)))
              .finally(() => setBusy(false))
          }}
        />
      )}
      {!isBotHome && !!mobile.deleteConversation && (
        <Row
          icon={Trash2}
          iconColor={c.danger}
          disabled={busy}
          title={t('删除对话', 'Delete conversation')}
          onPress={() => {
            Alert.alert(
              t('删除对话', 'Delete conversation'),
              t(`确定要永久删除「${title}」吗？此操作不可撤销。`, `Permanently delete "${title}"? This cannot be undone.`),
              [
                { text: t('取消', 'Cancel'), style: 'cancel' },
                {
                  text: t('删除', 'Delete'),
                  style: 'destructive',
                  onPress: () => {
                    if (!mobile.deleteConversation) return
                    setBusy(true)
                    feedback('confirm')
                    void mobile
                      .deleteConversation(h.key, conversationId)
                      .then(() => {
                        notice(t('已删除对话', 'Conversation deleted'))
                        onDone?.()
                        onDeleted?.()
                      })
                      .catch((err) => notice(problem(err, t)))
                      .finally(() => setBusy(false))
                  },
                },
              ],
            )
          }}
        />
      )}
    </>
  )
}
