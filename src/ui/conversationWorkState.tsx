import { memo, useEffect, useMemo, useState } from 'react'
import { ScrollView, StyleSheet, View } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import {
  Check,
  CheckCircle2,
  ChevronRight,
  Circle,
  CircleDot,
  Copy,
  Cpu,
  Eraser,
  FileText,
  ListTodo,
  Sparkles,
  Target,
} from 'lucide-react-native'
import {
  mobile,
  type Agent,
  type CompactionMarker,
  type ContextUsage,
  type GoalState,
  type Host,
  type PlanState,
  type TodoItem,
} from '../core'
import { BotGlyph } from './glyphs'
import { FocusablePressable as Pressable } from './gestures'
import { Button, Row, Section, Sheet, SurfaceCard, Txt, animateLayout, styles, useKit } from './kit'
import { Loading, join, useAction, useLoad } from './flow'
import { Reply } from './reply'
import { ThinkingOrb } from './chatLoading'
import { formatTokenCount, goalStatusInfo } from './richMediaUtils'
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

  return (
    <View style={{ paddingHorizontal: 20, paddingTop: 14, paddingBottom: 4, gap: 6 }}>
      <View style={[styles.row, { gap: 10 }]}>
        <View style={{ flex: 1, height: StyleSheet.hairlineWidth, backgroundColor: c.border }} />
        <Pressable
          disabled={!expandable}
          accessibilityRole={expandable ? 'button' : 'text'}
          accessibilityLabel={label}
          onPress={() => {
            if (!expandable) return
            feedback('select')
            animateLayout(reduceMotion)
            setOpen((v) => !v)
          }}
          style={({ pressed }) => [
            styles.row,
            {
              gap: 5,
              paddingHorizontal: 10,
              paddingVertical: 4,
              borderRadius: 999,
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
          <Txt kind="meta" style={{ fontSize: 11.5, color: c.secondary, fontVariant: ['tabular-nums'] }}>
            {label}
          </Txt>
        </Pressable>
        <View style={{ flex: 1, height: StyleSheet.hairlineWidth, backgroundColor: c.border }} />
      </View>
      {open && !!marker.summary && (
        <SurfaceCard style={{ padding: 12, borderRadius: 12 }}>
          <Txt kind="meta" selectable style={{ color: c.secondary, lineHeight: 19 }}>
            {marker.summary}
          </Txt>
        </SurfaceCard>
      )}
    </View>
  )
})

export const WorkProgressStrip = memo(function WorkProgressStrip({
  todos,
  plan,
  goal,
}: {
  todos?: TodoItem[]
  plan?: PlanState
  goal?: GoalState
}) {
  const { c, t, feedback, notice } = useKit()
  const [sheet, setSheet] = useState<'todos' | 'plan' | 'goal' | null>(null)
  const [copiedPlan, setCopiedPlan] = useState(false)
  useEffect(() => {
    if (!copiedPlan) return
    const timer = setTimeout(() => setCopiedPlan(false), 1600)
    return () => clearTimeout(timer)
  }, [copiedPlan])
  const hasTodos = Boolean(todos && todos.length > 0)
  const hasPlan = Boolean(plan?.plan?.trim())
  const hasGoal = Boolean(goal && (goal.objective?.trim() || goal.criteria.length > 0))
  if (!hasTodos && !hasPlan && !hasGoal) return null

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
      <ScrollView
        horizontal
        showsHorizontalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={{
          paddingHorizontal: 16,
          paddingTop: 4,
          paddingBottom: 2,
          gap: 8,
        }}
      >
        {hasTodos && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('查看代理待办清单', 'View agent checklist')}
            onPress={() => {
              feedback('select')
              setSheet('todos')
            }}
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
                borderColor: activeTodo ? c.softLine : c.border,
                maxWidth: 260,
              },
            ]}
          >
            {activeTodo ? (
              <ThinkingOrb size={13} color={c.accent} />
            ) : (
              <ListTodo size={13} strokeWidth={1.85} color={todoDone === todoTotal ? c.success : c.secondary} />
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
          </Pressable>
        )}
        {hasGoal && goal && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('查看目标验收进度', 'View goal criteria')}
            onPress={() => {
              feedback('select')
              setSheet('goal')
            }}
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
                borderColor: goalMeta?.tone === 'success' || goalMeta?.tone === 'danger' ? goalColor : c.border,
                maxWidth: 240,
              },
            ]}
          >
            <Target
              size={13}
              strokeWidth={1.85}
              color={goalColor}
            />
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
          </Pressable>
        )}
        {hasPlan && plan && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('查看执行方案', 'View plan')}
            onPress={() => {
              feedback('select')
              setSheet('plan')
            }}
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
                borderColor: c.border,
              },
            ]}
          >
            <FileText size={13} strokeWidth={1.85} color={c.secondary} />
            <Txt kind="meta" style={{ fontSize: 12.5, fontWeight: '500', color: c.text }}>
              {t('执行方案', 'Plan')}
            </Txt>
            <ChevronRight size={13} strokeWidth={1.8} color={c.muted} />
          </Pressable>
        )}
      </ScrollView>

      {sheet === 'todos' && todos && (
        <Sheet
          title={t(`代理待办 (${todoDone}/${todoTotal})`, `Checklist (${todoDone}/${todoTotal})`)}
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

      {sheet === 'plan' && plan?.plan && (
        <Sheet title={plan.title || t('执行方案', 'Execution plan')} close={() => setSheet(null)}>
          <View style={[styles.pad, { gap: 12 }]}>
            <View style={[styles.row, { justifyContent: 'flex-end' }]}>
              <Button
                variant="secondary"
                icon={copiedPlan ? Check : Copy}
                label={copiedPlan ? t('已复制方案', 'Copied plan') : t('复制方案', 'Copy plan')}
                onPress={() => {
                  Clipboard.setStringAsync(plan.plan!)
                    .then(() => {
                      setCopiedPlan(true)
                      feedback('confirm')
                      notice(t('已复制执行方案', 'Plan copied'))
                    })
                    .catch(() => notice(t('复制失败', 'Could not copy')))
                }}
              />
            </View>
            <Reply body={plan.plan} />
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
  const { busy, run } = useAction()
  const [error, fail] = useState('')
  const list = useLoad(() => mobile.agents(h.key, projectId), [h.key, projectId], h.status === 'online')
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
    run(async () => {
      fail('')
      await mobile.setRuntime!(h.key, conversationId, {
        agentId: resolvedAgent.id,
        model: effectiveModel?.id,
        providerId: effectiveModel?.providerId,
        reasoning: isExternal && reasoning ? reasoning : undefined,
      })
      feedback('confirm')
      notice(t('已切换代理与模型', 'Switched agent & model'))
      close()
    }, fail)
  }

  return (
    <Sheet title={t('切换代理与模型', 'Switch agent & model')} close={close}>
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
        <>
          <Section title={t('代理', 'Agent')} />
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{ paddingHorizontal: 20, paddingTop: 4, paddingBottom: 10, gap: 8 }}
          >
            {list.data.map((a) => {
              const active = a.id === resolvedAgent?.id
              const lockedOut = Boolean(runtimeLocked && !active)
              const disabled = Boolean(a.unavailable || lockedOut || busy || running)
              return (
                <Pressable
                  key={a.id}
                  accessibilityRole="button"
                  accessibilityState={{ selected: active, disabled }}
                  disabled={disabled}
                  onPress={() => {
                    feedback('select')
                    setSelectedAgentId(a.id)
                    setSelectedModel(a.models[0])
                  }}
                  style={({ pressed }) => [
                    styles.row,
                    {
                      minHeight: 38,
                      paddingHorizontal: 13,
                      paddingVertical: 7,
                      gap: 6,
                      borderRadius: 999,
                      borderCurve: 'continuous',
                      backgroundColor: active ? c.soft : pressed ? c.hover : c.surface,
                      borderWidth: 1,
                      borderColor: active ? c.softLine : c.border,
                      opacity: a.unavailable || lockedOut ? 0.45 : 1,
                    },
                  ]}
                >
                  <BotGlyph size={14} strokeWidth={1.85} color={active ? c.accent : c.secondary} />
                  <Txt
                    kind="label"
                    style={{
                      fontSize: 13.5,
                      color: active ? c.accent : c.text,
                      fontWeight: active ? '600' : '500',
                    }}
                  >
                    {a.name}
                  </Txt>
                  {active && <Check size={14} strokeWidth={2.2} color={c.accent} />}
                </Pressable>
              )
            })}
          </ScrollView>
        </>
      )}
      {isExternal && (
        <>
          <Section title={t('思考强度', 'Reasoning effort')} />
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{ paddingHorizontal: 20, paddingTop: 4, paddingBottom: 10, gap: 8 }}
          >
            {REASONING_LEVELS.map((lvl) => {
              const active = reasoning === lvl.id
              return (
                <Pressable
                  key={lvl.id || 'default'}
                  accessibilityRole="button"
                  accessibilityState={{ selected: active }}
                  disabled={busy}
                  onPress={() => {
                    feedback('select')
                    setReasoning(lvl.id)
                  }}
                  style={({ pressed }) => [
                    styles.row,
                    {
                      minHeight: 34,
                      paddingHorizontal: 12,
                      paddingVertical: 6,
                      borderRadius: 999,
                      borderCurve: 'continuous',
                      backgroundColor: active ? c.soft : pressed ? c.hover : c.surface,
                      borderWidth: 1,
                      borderColor: active ? c.softLine : c.border,
                    },
                  ]}
                >
                  <Txt
                    kind="meta"
                    style={{
                      fontSize: 13,
                      color: active ? c.accent : c.text,
                      fontWeight: active ? '600' : '500',
                    }}
                  >
                    {t(lvl.zh, lvl.en)}
                  </Txt>
                </Pressable>
              )
            })}
          </ScrollView>
        </>
      )}
      {resolvedAgent && resolvedAgent.models.length > 0 && (
        <>
          <Section title={t('模型', 'Model')} />
          {resolvedAgent.models.map((m) => {
            const active = effectiveModel?.id === m.id && effectiveModel?.providerId === m.providerId
            return (
              <Row
                key={`${m.providerId || ''}:${m.id}`}
                icon={Cpu}
                iconColor={active ? c.accent : c.secondary}
                title={m.name}
                selected={active}
                chevron={false}
                right={active && <Check size={17} strokeWidth={2.2} color={c.accent} />}
                onPress={() => {
                  feedback('select')
                  setSelectedModel(m)
                }}
              />
            )
          })}
        </>
      )}
      {!!error && (
        <Txt kind="meta" style={{ color: c.danger, paddingHorizontal: 20, paddingTop: 8 }}>
          {error}
        </Txt>
      )}
      <View style={styles.pad}>
        <Button
          label={t('应用设置', 'Apply changes')}
          busy={busy}
          disabled={running || !resolvedAgent || !!resolvedAgent.unavailable || list.busy}
          onPress={apply}
        />
      </View>
    </Sheet>
  )
}
