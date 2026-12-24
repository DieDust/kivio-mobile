import { corners } from './corners'
import { usePrompt } from './prompts'
import { routesOf } from '../core/devices'
import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import { Animated, Easing, FlatList, I18nManager, StyleSheet, View } from 'react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { CheckCheck, ChevronRight, CircleAlert, Clock3, Info } from 'lucide-react-native'
import { FocusablePressable as Pressable } from './gestures'
import { mobile, type Delivery, type Host } from '../core'
import { flushLiveDraft, replaceLiveDraft } from './draft'
import { useMotionActive } from './chatLoading'
import { pluralEn } from './motion'
import {
  Button,
  EASE_OUT,
  Empty,
  Header,
  IconButton,
  Sheet,
  SurfaceCard,
  Txt,
  styles,
  touch,
  useKit,
  usePresence,
  usePress,
  useReadingExtraPad,
  useScalePress,
  type Translate,
} from './kit'
import { join, stamp, useAction, useFlow, useStateView } from './flow'

// Only surface the Home delivery banner when a command genuinely paused or was rejected
// and needs user intervention — never during normal `sending` or background `unknown` reconciliation.
const openCount = () =>
  routesOf(mobile.snapshot()).reduce(
    (sum, h) => sum + h.deliveries.filter((d) => d.state === 'paused' || d.state === 'rejected').length,
    0,
  )

export function Outstanding() {
  const count = useSyncExternalStore(mobile.subscribe, openCount)
  const { c, t, feedback, reduceMotion } = useKit()
  const { open } = useFlow()
  const lastCount = useRef(count || 1)
  if (count > 0) lastCount.current = count
  const { mounted, progress } = usePresence(count > 0, reduceMotion)
  const press = usePress(() => {
    feedback('select')
    open({ name: 'receipts' })
  })
  const springPress = useScalePress(reduceMotion, 0.975)
  if (!mounted) return null
  const shown = count > 0 ? count : lastCount.current
  const label = t(shown + ' 条待发或需核对的记录', pluralEn(shown, 'pending or unresolved command'))
  const forward = I18nManager.isRTL ? { transform: [{ scaleX: -1 }] } : undefined
  return (
    <Animated.View
      pointerEvents={count > 0 ? 'auto' : 'none'}
      style={{
        paddingHorizontal: 20,
        paddingTop: 6,
        paddingBottom: 4,
        opacity: progress,
        transform: [
          {
            translateY: progress.interpolate({
              inputRange: [0, 1],
              outputRange: [-8, 0],
            }),
          },
          {
            scale: Animated.multiply(
              progress.interpolate({
                inputRange: [0, 1],
                outputRange: [0.97, 1],
              }),
              springPress.scale,
            ),
          },
        ],
      }}
    >
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={label}
        {...press}
        onPressIn={() => {
          press.onPressIn?.()
          springPress.onPressIn()
        }}
        onPressOut={springPress.onPressOut}
        style={({ pressed }) => [
          styles.row,
          {
            minHeight: touch - 2,
            paddingVertical: 8,
            paddingStart: 10,
            paddingEnd: 14,
            gap: 10,
            borderRadius: corners.pill,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : c.card,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
            boxShadow: `0 4px 14px -8px ${c.shadowStrong}, 0 1px 2px ${c.shadow}`,
          },
        ]}
      >
        <View
          style={[
            styles.centered,
            {
              width: 26,
              height: 26,
              borderRadius: corners.pill,
              backgroundColor: c.warningSoft,
            },
          ]}
        >
          <Clock3 size={14} strokeWidth={2} color={c.warning} />
        </View>
        <Txt kind="label" numberOfLines={1} style={{ flex: 1, fontSize: 13.5 }}>
          {label}
        </Txt>
        <ChevronRight size={15} strokeWidth={1.8} color={c.muted} style={forward} />
      </Pressable>
    </Animated.View>
  )
}

export function deliveryLabel(d: Delivery, t: Translate) {
  return {
    queued: t('待连接', 'Queued'),
    paused: t('已暂停 · 请检查', 'Paused · review needed'),
    sending: t('提交中', 'Submitting'),
    unknown: t('待核对', 'Unconfirmed'),
    accepted: d.error
      ? d.command === 'chat_stop_run'
        ? t('已停止 · 请在电脑核对', 'Stopped · check computer')
        : t('已接收 · 本轮失败', 'Accepted · turn failed')
      : t('已接收', 'Accepted'),
    rejected: t('已拒绝', 'Rejected'),
  }[d.state]
}

const animatedReceipts = new Set<string>()
function markAnimatedReceipt(key: string) {
  if (animatedReceipts.has(key)) return false
  if (animatedReceipts.size >= 96) {
    const oldest = animatedReceipts.values().next().value
    if (oldest !== undefined) animatedReceipts.delete(oldest)
  }
  animatedReceipts.add(key)
  return true
}

export function Receipt({ d, full = false }: { d: Delivery; full?: boolean }) {
  const { c, t, reduceMotion } = useKit()
  const failed = d.state === 'rejected' || !!d.error
  const inFlight = d.state === 'sending' || d.state === 'queued'
  const activePulse = useMotionActive(inFlight)
  const Icon = failed ? CircleAlert : d.state === 'accepted' ? CheckCheck : Clock3
  const color = failed ? c.danger : c.muted

  const prevState = useRef(d.state)
  const iconPop = useRef(new Animated.Value(1)).current
  const labelEnter = useRef(new Animated.Value(1)).current
  const flightPulse = useRef(new Animated.Value(1)).current

  useEffect(() => {
    const changedInPlace = prevState.current !== d.state
    prevState.current = d.state
    const freshTerminal =
      !full &&
      (d.state === 'accepted' || d.state === 'rejected') &&
      Date.now() - d.createdAt < 6_000
    const shouldPop =
      !reduceMotion &&
      (changedInPlace || freshTerminal) &&
      markAnimatedReceipt(`${d.id}:${d.state}`)
    if (shouldPop) {
      iconPop.setValue(0.9)
      labelEnter.setValue(0)
      Animated.parallel([
        Animated.timing(iconPop, {
          toValue: 1,
          duration: 180,
          easing: EASE_OUT,
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(labelEnter, {
          toValue: 1,
          duration: 180,
          easing: EASE_OUT,
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]).start()
    }
  }, [d.id, d.state, d.createdAt, full, reduceMotion, iconPop, labelEnter])

  useEffect(() => {
    if (!activePulse) {
      flightPulse.setValue(1)
      return
    }
    flightPulse.setValue(1)
    const loop = Animated.loop(
      Animated.sequence([
        Animated.timing(flightPulse, {
          toValue: 0.48,
          duration: 750,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
        Animated.timing(flightPulse, {
          toValue: 1,
          duration: 750,
          easing: Easing.inOut(Easing.sin),
          useNativeDriver: true,
          isInteraction: false,
        }),
      ]),
    )
    loop.start()
    return () => loop.stop()
  }, [activePulse, flightPulse])

  return (
    <View style={[styles.row, { justifyContent: full ? 'flex-start' : 'flex-end', gap: 5 }]}>
      <Animated.View
        style={{
          opacity: flightPulse,
          transform: [{ scale: iconPop }],
        }}
      >
        <Icon size={15} strokeWidth={1.85} color={!failed && d.state === 'accepted' ? c.success : color} />
      </Animated.View>
      <Animated.View
        style={{
          flexShrink: 1,
          opacity: labelEnter.interpolate({
            inputRange: [0, 1],
            outputRange: [0.45, 1],
          }),
          transform: [
            {
              translateX: labelEnter.interpolate({
                inputRange: [0, 1],
                outputRange: [full ? -4 : 4, 0],
              }),
            },
          ],
        }}
      >
        <Txt
          kind="meta"
          numberOfLines={1}
          ellipsizeMode="tail"
          accessibilityLiveRegion={full ? 'none' : 'polite'}
          style={{ color, textAlign: full ? 'left' : 'right', flexShrink: 1, minWidth: 0 }}
        >
          {join(deliveryLabel(d, t), stamp(d.createdAt, full))}
        </Txt>
      </Animated.View>
    </View>
  )
}

export function ReceiptActions({
  hostKey,
  d,
  writable,
}: {
  hostKey: string
  d: Delivery
  writable: boolean
}) {
  const { t, notice } = useKit()
  const ask = usePrompt()
  const { isVisible } = useFlow()
  const { run, busy } = useAction()
  if (d.state === 'unknown')
    return (
      <Button
        variant="secondary"
        label={t('查询原回执', 'Check original receipt')}
        busy={busy}
        disabled={!writable}
        onPress={() =>
          run(async () => {
            await mobile.reconcile(hostKey, d.id)
            const current = routesOf(mobile.snapshot())
              .find((h) => h.key === hostKey)
              ?.deliveries.find((e) => e.id === d.id)
            if (isVisible() && current?.state === 'unknown')
              notice(t('尚未收到原回执，未重复提交。', 'Still unconfirmed. Nothing was resubmitted.'))
          })
        }
      />
    )
  if (!['queued', 'paused', 'rejected'].includes(d.state)) return null
  const discard = () => {
    const remove = () => {
      if (isVisible()) run(() => mobile.cancel(hostKey, d.id))
    }
    if (!d.text) return remove()
    ask(
      t('移除这条记录？', 'Dismiss this entry?'),
      t(
        '消息正文也会移除。如需保留，请移回草稿。',
        'The message will be removed. Return it to your draft to keep it.',
      ),
      [
        { text: t('返回', 'Back'), style: 'cancel' },
        { text: t('移除', 'Remove'), style: 'destructive', onPress: remove },
      ],
    )
  }
  return (
    <>
      {!!d.text && (
        <Button
          variant="secondary"
          label={
            d.state === 'queued'
              ? t('取消待发并移回草稿', 'Cancel and return to draft')
              : t('移回草稿', 'Return to draft')
          }
          busy={busy}
          onPress={() =>
            run(async () => {
              const preHost = routesOf(mobile.snapshot()).find((x) => x.key === hostKey)
              if (preHost) await flushLiveDraft(preHost, d.conversationId)
              await mobile.cancel(hostKey, d.id, true)
              const latestHost = routesOf(mobile.snapshot()).find((x) => x.key === hostKey)
              if (latestHost) {
                replaceLiveDraft(latestHost, d.conversationId, latestHost.drafts[d.conversationId] || '', false)
              }
            })
          }
        />
      )}
      {(d.state !== 'queued' || !d.text) && (
        <Button variant="plain" label={t('移除记录', 'Dismiss')} disabled={busy} onPress={discard} />
      )}
    </>
  )
}

const commands: Record<string, [string, string]> = {
  chat_cancel_delegated_task: ['停止子任务', 'Stop subtask'],
  bot_group_post: ['发送群组消息', 'Send group message'],
  bots_transfer_host: ['跨设备协作委派', 'Cross-device delegation'],
  bots_decide_item: ['提交事项决策', 'Submit item decision'],
  bots_add_item_comment: ['发送事项说明', 'Add item comment'],
  bots_save_memory: ['保存 Bot 记忆', 'Save Bot memory'],
  bots_set_channel_enabled: ['切换消息渠道', 'Toggle connector'],
  bots_reconnect_channel: ['重连消息渠道', 'Reconnect connector'],
  chat_send_message: ['发送消息', 'Send message'],
  chat_create_conversation: ['新建对话', 'Start conversation'],
  chat_create_project: ['新建电脑项目', 'Create desktop project'],
  chat_create_set: ['新建电脑集', 'Create desktop set'],
  chat_set_agent_runtime: ['配置执行代理', 'Set agent runtime'],
  bots_create_topic_chat: ['新建 Bot 话题', 'Start Bot topic'],
  bots_open_home_chat: ['打开 Bot 主对话', 'Open main Bot conversation'],
  scheduled_task_run_now: ['运行定时任务', 'Run schedule'],
  scheduled_task_set_enabled: ['更改定时任务状态', 'Change schedule status'],
  scheduled_task_set_daily_time: ['修改定时任务时间', 'Update schedule time'],
  scheduled_task_cancel_run: ['停止定时任务运行', 'Stop scheduled run'],
  automation_set_enabled: ['更改自动化状态', 'Change automation status'],
  automation_run: ['运行自动化', 'Run automation'],
  automation_cancel_run: ['停止自动化运行', 'Stop automation run'],
  chat_stop_run: ['停止本轮运行', 'Stop turn'],
  chat_consent_run: ['提交本轮授权', 'Turn consent decision'],
  chat_confirm_tool_call: ['提交工具调用审批', 'Tool approval decision'],
  chat_submit_user_choice: ['提交问题回答', 'Submit answer'],
  dock_terminal_create: ['打开交互终端', 'Open terminal'],
  dock_terminal_close: ['关闭交互终端', 'Close terminal'],
  dock_terminal_write: ['发送终端输入', 'Terminal input'],
  dock_terminal_resize: ['同步终端尺寸', 'Resize terminal'],
  dock_project_preview: ['获取本地预览', 'Capture preview'],
}

function formatCommand(raw: string, t: Translate) {
  const known = commands[raw]
  if (known) return t(...known)
  if (raw.startsWith('chat_')) return t('对话操作', 'Chat action')
  if (raw.startsWith('bots_') || raw.startsWith('bot_')) return t('Bot 操作', 'Bot action')
  if (raw.startsWith('scheduled_task_') || raw.startsWith('automation_')) return t('任务操作', 'Task action')
  if (raw.startsWith('dock_')) return t('开发工具操作', 'Workspace tool action')
  return t('远程操作', 'Remote command')
}

export function Receipts() {
  const hosts = routesOf(useStateView())
  const { t } = useKit()
  const { back } = useFlow()
  const insets = useSafeAreaInsets()
  const extraPad = useReadingExtraPad()
  const data = useMemo(
    () =>
      hosts.flatMap((h) => h.deliveries.map((d) => ({ h, d }))).sort((a, b) => b.d.createdAt - a.d.createdAt),
    [hosts],
  )
  return (
    <>
      <Header title={t('交付记录', 'Delivery history')} onBack={back} />
      <FlatList
        data={data}
        contentContainerStyle={{
          paddingBottom: 28 + insets.bottom,
          paddingHorizontal: extraPad,
          flexGrow: 1,
          justifyContent: data.length ? undefined : 'center',
        }}
        maintainVisibleContentPosition={{ minIndexForVisible: 0 }}
        keyExtractor={({ h, d }) => JSON.stringify([h.key, d.id])}
        ListHeaderComponent={
          data.length > 0 ? (
            <Txt kind="meta" style={{ paddingHorizontal: 20, paddingTop: 12, paddingBottom: 4 }}>
              {t(
                '电脑接收命令后仍需执行。无法确定时只查询原回执，不会重复执行。',
                'Acceptance is separate from execution. Checking a receipt never resubmits a command.',
              )}
            </Txt>
          ) : undefined
        }
        ListEmptyComponent={<Empty icon={Clock3} title={t('暂无交付记录', 'No delivery history')} />}
        renderItem={({ item }) => <RecordRow {...item} />}
      />
    </>
  )
}

function RecordRow({ h, d }: { h: Host; d: Delivery }) {
  const [details, show] = useState(false)
  const { c, t } = useKit()
  const { open } = useFlow()
  const task = h.tasks.find(
    (x) =>
      x.id === d.conversationId &&
      d.command.startsWith(x.kind === 'schedule' ? 'scheduled_task_' : 'automation_'),
  )
  const chat =
    d.command === 'chat_send_message' ||
    d.command === 'chat_stop_run' ||
    d.command === 'chat_consent_run' ||
    d.command === 'chat_confirm_tool_call' ||
    d.command === 'chat_submit_user_choice' ||
    d.command === 'chat_set_agent_runtime' ||
    (d.state === 'accepted' &&
      ['chat_create_conversation', 'bots_open_home_chat', 'bots_create_topic_chat'].includes(d.command))
  const title = chat ? h.threads.find((x) => x.id === d.conversationId)?.title : task?.name
  const operation = formatCommand(d.command, t)
  return (
    <SurfaceCard style={{ marginHorizontal: 20, marginTop: 10, padding: 14, gap: 10 }}>
      <View style={[styles.row, { alignItems: 'flex-start' }]}>
        <View style={{ flex: 1, gap: 3 }}>
          <Txt kind="label" style={{ fontSize: 15, fontWeight: '600' }}>
            {title || operation}
          </Txt>
          <Txt kind="meta">{join(h.label, h.kind === 'link' ? 'Kivio Link' : 'HTTPS', title && operation)}</Txt>
        </View>
        <IconButton
          icon={Info}
          size={17}
          label={join(t('回执详情', 'Receipt details'), h.label, title || operation)}
          onPress={() => show(true)}
          color={c.muted}
        />
      </View>
      {!!d.text && (
        <View
          style={{
            backgroundColor: c.surface,
            borderRadius: corners.inset,
            padding: 10,
          }}
        >
          <Txt selectable numberOfLines={4}>
            {d.text}
          </Txt>
        </View>
      )}
      <Receipt d={d} full />
      {details && (
        <Sheet title={t('回执详情', 'Receipt details')} close={() => show(false)}>
          <View style={styles.pad}>
            <SurfaceCard style={{ padding: 14, gap: 10 }}>
              <Txt kind="title">{join(h.label, operation)}</Txt>
              <Receipt d={d} full />
              <View style={{ gap: 2, paddingTop: 4, borderTopWidth: StyleSheet.hairlineWidth, borderColor: c.border }}>
                <Txt kind="meta">{t('操作类型', 'Action type')}</Txt>
                <Txt selectable>{operation}</Txt>
              </View>
              <View style={{ gap: 2 }}>
                <Txt kind="meta">{t('协议指令', 'Protocol RPC')}</Txt>
                <Txt kind="mono" selectable style={{ color: c.secondary }}>
                  {d.command}
                </Txt>
              </View>
              <View style={{ gap: 2 }}>
                <Txt kind="meta">{t('回执编号', 'Receipt ID')}</Txt>
                <Txt kind="mono" selectable style={{ color: c.muted }}>
                  {d.id}
                </Txt>
              </View>
            </SurfaceCard>
          </View>
        </Sheet>
      )}
      <View style={styles.wrap}>
        {chat && (
          <Button
            variant="secondary"
            label={t('打开原对话', 'Open chat')}
            onPress={() =>
              open({
                name: 'chat',
                hostId: h.key,
                conversationId: d.conversationId,
                messageId: d.state === 'accepted' ? d.messageId : undefined,
              })
            }
          />
        )}
        {task && (
          <Button
            variant="secondary"
            label={t('查看任务', 'View task')}
            onPress={() => open({ name: 'task', hostId: h.key, id: task.id, kind: task.kind })}
          />
        )}
        <ReceiptActions hostKey={h.key} writable={h.writable} d={d} />
      </View>
    </SurfaceCard>
  )
}
