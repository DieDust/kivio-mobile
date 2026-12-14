import { routesOf } from '../core/devices'
import { useMemo, useState, useSyncExternalStore } from 'react'
import { Alert, FlatList, StyleSheet, View } from 'react-native'
import { CheckCheck, CircleAlert, Clock3, Info } from 'lucide-react-native'
import { mobile, type Delivery, type Host } from '../core'
import { Button, Empty, Header, IconButton, Sheet, Txt, styles, useKit, type Translate } from './kit'
import { join, stamp, useAction, useFlow, useStateView } from './flow'

const openCount = () =>
  routesOf(mobile.snapshot()).reduce(
    (sum, h) => sum + h.deliveries.filter((d) => d.state !== 'accepted').length,
    0,
  )
export function Outstanding() {
  const count = useSyncExternalStore(mobile.subscribe, openCount)
  const { t } = useKit(),
    { open } = useFlow()
  if (!count) return null
  return (
    <Button
      icon={Clock3}
      variant="plain"
      label={t(count + ' 条待发或需核对的记录', count + ' pending or unresolved commands')}
      onPress={() => open({ name: 'receipts' })}
    />
  )
}
export function deliveryLabel(d: Delivery, t: Translate) {
  return {
    queued: t('等待连接', 'Waiting for connection'),
    paused: t('已暂停，请检查后再发送', 'Paused. Review before sending.'),
    sending: t('正在提交', 'Submitting'),
    unknown: t('送达状态待核对', 'Delivery unconfirmed'),
    accepted: d.error
      ? d.command === 'chat_stop_run'
        ? t(
            '已停止，请在电脑上核对停止标记和目标状态。',
            'Stopped. Check the stop marker and goal on your computer.',
          )
        : t('电脑已接收，本轮执行失败', 'Accepted by computer. Turn failed.')
      : t('电脑已接收', 'Accepted by computer'),
    rejected: t('电脑已拒绝', 'Rejected by computer'),
  }[d.state]
}
export function Receipt({ d, full = false }: { d: Delivery; full?: boolean }) {
  const { c, t } = useKit()
  const failed = d.state === 'rejected' || !!d.error
  const Icon = failed ? CircleAlert : d.state === 'accepted' ? CheckCheck : Clock3
  const color = failed ? c.danger : c.muted
  return (
    <View style={[styles.row, { justifyContent: full ? 'flex-start' : 'flex-end', gap: 4 }]}>
      <Icon size={16} color={!failed && d.state === 'accepted' ? c.success : color} />
      <Txt
        kind="meta"
        accessibilityLiveRegion={full ? 'none' : 'polite'}
        style={{ color, textAlign: full ? 'left' : 'right', flexShrink: 1 }}
      >
        {join(deliveryLabel(d, t), stamp(d.createdAt, full))}
      </Txt>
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
    Alert.alert(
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
          onPress={() => run(() => mobile.cancel(hostKey, d.id, true))}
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
  bots_transfer_host: ['跨设备协作', 'Cross-device collaboration'],
  chat_send_message: ['发送消息', 'Send message'],
  chat_create_conversation: ['新建对话', 'Start conversation'],
  chat_set_agent_runtime: ['设置 Agent', 'Set agent runtime'],
  bots_create_topic_chat: ['新建 Bot 话题', 'Start Bot topic'],
  bots_open_home_chat: ['打开 Bot 主对话', 'Open main Bot conversation'],
  scheduled_task_run_now: ['运行定时任务', 'Run schedule'],
  scheduled_task_set_enabled: ['更改定时任务状态', 'Change schedule status'],
  scheduled_task_cancel_run: ['停止定时任务运行', 'Stop scheduled run'],
  automation_set_enabled: ['更改自动化状态', 'Change automation status'],
  automation_run: ['运行自动化', 'Run automation'],
  automation_cancel_run: ['停止自动化运行', 'Stop automation run'],
  chat_stop_run: ['停止本轮', 'Stop turn'],
  chat_consent_run: ['本轮授权决定', 'Turn consent decision'],
  chat_confirm_tool_call: ['工具调用决定', 'Tool approval decision'],
  chat_submit_user_choice: ['提交选择', 'Submit choices'],
  dock_terminal_create: ['新建终端', 'Open terminal'],
  dock_terminal_close: ['关闭终端', 'Close terminal'],
}
export function Receipts() {
  const hosts = routesOf(useStateView()),
    { t } = useKit(),
    { back } = useFlow()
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
        maintainVisibleContentPosition={{ minIndexForVisible: 0 }}
        keyExtractor={({ h, d }) => JSON.stringify([h.key, d.id])}
        ListHeaderComponent={
          data.length > 0 ? (
            <Txt kind="meta" style={{ padding: 16 }}>
              {t(
                '电脑接收命令后仍需执行。无法确定时只查询原回执，不会再次执行。',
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
  const { c, t } = useKit(),
    { open } = useFlow()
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
  const command = commands[d.command]
  const operation = command ? t(...command) : d.command
  return (
    <View
      style={[styles.pad, { gap: 8, borderBottomWidth: StyleSheet.hairlineWidth, borderColor: c.border }]}
    >
      <View style={[styles.row, { marginRight: -8 }]}>
        <View style={{ flex: 1, gap: 4 }}>
          <Txt kind="label">{title || operation}</Txt>
          <Txt kind="meta">{join(h.label, h.kind === 'link' ? 'Link' : 'HTTPS', title && operation)}</Txt>
        </View>
        <IconButton
          icon={Info}
          label={join(t('回执详情', 'Receipt details'), h.label, title || operation)}
          onPress={() => show(true)}
          color={c.muted}
        />
      </View>
      {!!d.text && <Txt selectable>{d.text}</Txt>}
      <Receipt d={d} full />
      {details && (
        <Sheet title={t('回执详情', 'Receipt details')} close={() => show(false)}>
          <View style={styles.pad}>
            <Txt kind="label">{join(h.label, operation)}</Txt>
            <Receipt d={d} full />
            <View style={{ gap: 4 }}>
              <Txt kind="meta">{t('命令', 'Command')}</Txt>
              <Txt kind="mono" selectable>
                {d.command}
              </Txt>
            </View>
            <View style={{ gap: 4 }}>
              <Txt kind="meta">{t('命令编号', 'Command ID')}</Txt>
              <Txt kind="mono" selectable>
                {d.id}
              </Txt>
            </View>
          </View>
        </Sheet>
      )}
      <View style={styles.wrap}>
        {chat && (
          <Button
            variant="secondary"
            label={t('查原对话', 'Open conversation')}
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
            label={t('查任务', 'View task')}
            onPress={() => open({ name: 'task', hostId: h.key, id: task.id, kind: task.kind })}
          />
        )}
        <ReceiptActions hostKey={h.key} writable={h.writable} d={d} />
      </View>
    </View>
  )
}
