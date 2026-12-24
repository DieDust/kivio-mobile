import { corners } from './corners'
import React, { useCallback, useEffect, useRef, useState } from 'react'
import { AppState, Keyboard, Linking, ScrollView, Text, TextInput, View } from 'react-native'
import {
  AlertCircle,
  ArrowUpRight,
  AppWindow,
  Bell,
  BellRing,
  Bot,
  CheckCircle2,
  Clock,
  History,
  Smartphone,
  Monitor,
  Pencil,
  Play,
  Plus,
  Square,
  Trash2,
  MessageSquare,
  ChevronRight,
  RefreshCw,
} from 'lucide-react-native'
import { phone, type PhoneView } from '../../modules/kivio-agent'
import {
  Button,
  Field,
  Segments,
  Sheet,
  Toggle,
  useKit,
  type Translate,
  animateLayout,
  RevealMotion,
} from './kit'
import { Item, Group, PlainList, row, useColors } from './phoneKit'
import { MotionPress } from './phoneMotion'
import {
  cadences,
  taskKinds,
  clockSetting,
  two,
  wallClock,
  nextOccurrence,
  scheduleRefresh,
  type PhoneSchedule,
  type Cadence,
  type TaskKind,
} from './scheduleTime'

type SchedulePort = (op: string, body: string) => Promise<string>
const androidPort: SchedulePort = (op, body) => phone!.schedule(op, body)
type Snapshot = { items: PhoneSchedule[]; armed: boolean; exact: boolean; blocked?: boolean; issue?: string }
type HistoryItem = {
  chat: string
  task: string
  prompt: string
  reported: boolean
  completed: boolean
  text: string
}
type Editor = {
  kind: TaskKind
  prompt: string
  repeat: Cadence
  time: string
  inMinute: boolean
  id?: string
  model?: string
  profile?: string
  decisionProfile?: string
}
const glyphs = { status: Smartphone, reminder: Bell, agent: Bot }
const kindLabels = (t: Translate) => [t('提醒', 'Reminder'), t('Agent', 'Agent'), t('手机状态', 'Status')]
const repeatLabels = (t: Translate) => [t('一次', 'Once'), t('每天', 'Daily'), t('工作日', 'Weekdays')]
function heading(task: PhoneSchedule, t: Translate) {
  return task.kind === 'status' ? t('手机状态', 'Device status') : task.prompt
}
function when(time: number, t: Translate) {
  const now = new Date(),
    tom = new Date(),
    day = new Date(time)
  tom.setDate(now.getDate() + 1)
  const date =
    day.toDateString() === now.toDateString()
      ? t('今天', 'Today')
      : day.toDateString() === tom.toDateString()
        ? t('明天', 'Tomorrow')
        : two(day.getMonth() + 1) + '/' + two(day.getDate())
  return date + ' ' + wallClock(day)
}
function summary(task: PhoneSchedule, t: Translate) {
  switch (task.status) {
    case 'elapsed':
      return t('已到时间', 'Time reached')
    case 'review':
      return t('待确认', 'Review')
    case 'failed':
      return t('未完成', 'Failed')
    case 'running':
      return t('运行中', 'Running')
    case 'interrupted':
      return t('已中断', 'Interrupted')
    case 'ok':
      return t('已完成', 'Done')
    default:
      return task.enabled ? t('待运行', 'Scheduled') : t('已暂停', 'Paused')
  }
}
function explanation(reason: string | undefined, t: Translate) {
  switch (reason) {
    case 'profile':
      return t(
        '原来的模型或服务已更改，请编辑并确认。',
        'The linked model or service changed. Edit to confirm.',
      )
    case 'busy':
      return t('上次运行时手机正在处理另一项任务。', 'Your phone was busy with another task.')
    case 'interactive':
      return t('需要操作应用，请在对话中继续。', 'Continue in chat to use apps or run actions.')
    case 'approval':
      return t('当前操作等级要求发送前确认。', 'Your access level requires confirmation before sending.')
    case 'locked':
      return t('上次运行时屏幕已锁定。', 'Your phone was locked at the scheduled time.')
    case 'offline':
      return t('本地模型尚未就绪。', 'The on-device model was unavailable.')
    case 'interrupted':
      return t('上次运行已停止，不会重复执行。', 'The previous run stopped. It will not be replayed.')
    case 'execution':
      return t('没有取得结果，请检查模型或网络后重试。', 'No result. Check your model or network and retry.')
    case 'sources':
      return t('没有可核实的公开资料。', 'No verified public results were available.')
    default:
      return ''
  }
}

function EditorSheet({
  state,
  task,
  save,
  close,
  busy,
  issue,
  permissions,
  configure,
}: {
  state?: PhoneView
  task?: PhoneSchedule
  save: (body: Editor) => void
  close: () => void
  busy: boolean
  issue: string
  permissions?: () => void
  configure?: () => void
}) {
  const { c, t, reduceMotion } = useKit()
  const [kind, choose] = useState<TaskKind>(task?.kind || 'reminder')
  const [repeat, repeatAt] = useState<Cadence>(task?.repeat || 'once')
  const [soon, quick] = useState(false)
  const [prompt, write] = useState(task?.prompt || '')
  const [start] = useState(() => task?.time || wallClock(new Date(Date.now() + 15 * 60000)))
  const [hours, hour] = useState(start.slice(0, 2)),
    [minutes, minute] = useState(start.slice(-2))
  const time = clockSetting(hours, minutes)
  const at = time && nextOccurrence(time, repeat, Date.now())
  const useMinute = repeat === 'once' && soon
  const profile = state?.profiles.find((p) => p.id === state.profile)
  const decision = state?.profiles.find((p) => p.id === state.decisionProfile) || profile
  const hasModel =
    !!profile &&
    !!decision &&
    (state?.modelInstalled || (profile.endpoint !== 'device' && decision.endpoint !== 'device'))
  const enabled =
    (useMinute || !!at) && (kind === 'status' || !!prompt.trim()) && (kind !== 'agent' || hasModel)
  const number = (label: string, value: string, set: (value: string) => void) => (
    <View style={{ backgroundColor: c.surface, paddingHorizontal: 6, borderRadius: corners.field, minWidth: 78 }}>
      <TextInput
        accessibilityLabel={label}
        style={{
          height: 61,
          fontSize: 31,
          color: c.text,
          fontVariant: ['tabular-nums'],
          textAlign: 'center',
          padding: 0,
          fontWeight: '500',
        }}
        maxFontSizeMultiplier={1.45}
        keyboardType="number-pad"
        selectTextOnFocus
        value={value}
        maxLength={2}
        placeholder="00"
        placeholderTextColor={c.muted}
        onBlur={() => {
          if (value.length === 1) set('0' + value)
        }}
        onChangeText={(raw) => set(raw.replace(/[^0-9]/g, '').slice(0, 2))}
      />
    </View>
  )
  function submit() {
    if (!enabled || busy) return
    Keyboard.dismiss()
    save({
      id: task?.id,
      kind,
      repeat,
      time: time || '00:00',
      inMinute: useMinute,
      prompt: kind === 'status' ? '' : prompt.trim(),
      ...(kind === 'agent'
        ? { model: profile!.model, profile: profile!.id, decisionProfile: decision!.id }
        : {}),
    })
  }
  return (
    <Sheet
      title={task ? t('编辑定时任务', 'Edit schedule') : t('新建定时任务', 'New schedule')}
      close={close}
      footer={
        <View style={{ gap: 7, paddingHorizontal: 18, paddingTop: 6, paddingBottom: 12 }}>
          {!!issue && <Text style={{ color: c.danger, fontSize: 13 }}>{issue}</Text>}
          {permissions ? (
            <Button label={t('开启通知', 'Enable notifications')} onPress={permissions} />
          ) : (
            <Button label={t('保存', 'Save')} onPress={submit} disabled={!enabled} busy={busy} />
          )}
        </View>
      }
    >
      <View style={{ gap: 16, paddingHorizontal: 18, paddingTop: 16 }}>
        {state && (
          <Segments
            variant="pill"
            noMargin
            items={kindLabels(t)}
            index={taskKinds.indexOf(kind)}
            onChange={(i) => {
              Keyboard.dismiss()
              animateLayout(reduceMotion)
              choose(taskKinds[i])
            }}
          />
        )}
        {kind !== 'status' && (
          <Field
            label={kind === 'agent' ? t('任务', 'Task') : t('提醒内容', 'Reminder')}
            multiline
            maxLength={2000}
            value={prompt}
            onChangeText={write}
            style={{ minHeight: 74, maxHeight: 138 }}
            placeholder={
              kind === 'agent'
                ? t(
                    '例如，整理 GitHub 上某个项目的最新发布',
                    'Summarise the latest release of a GitHub project',
                  )
                : t('例如，提交周报', 'Submit the weekly report')
            }
          />
        )}
        {kind === 'agent' &&
          (!hasModel ? (
            <Button label={t('添加模型', 'Add model')} onPress={() => configure?.()} variant="secondary" />
          ) : (
            <View style={{ gap: 5 }}>
              <Text style={{ color: c.text, fontSize: 14, fontWeight: '500' }}>
                {[...new Set([profile?.model, decision?.model])].join(' · ')}
              </Text>
              <Text style={{ fontSize: 13, color: c.secondary, lineHeight: 19 }}>
                {state?.prefs.approval === 'always'
                  ? t(
                      '当前需要每次确认，到时会提醒你继续。',
                      'With confirmation enabled, you will be prompted to continue.',
                    )
                  : t(
                      '定时发送给以上模型。可查询公开资料和手机状态，操作应用时会提醒你确认。',
                      'Runs with these models. Public lookups and device status are automatic. App actions require review.',
                    )}
              </Text>
            </View>
          ))}
        {kind === 'status' && (
          <Text style={{ fontSize: 14, color: c.secondary }}>
            {t(
              '记录电量、充电状态、可用存储和内存。仅保存在本机。',
              'Record battery, power, free storage and memory on this phone.',
            )}
          </Text>
        )}
        <Segments
          variant="pill"
          noMargin
          items={repeatLabels(t)}
          index={cadences.indexOf(repeat)}
          onChange={(i) => {
            animateLayout(reduceMotion)
            repeatAt(cadences[i])
            quick(false)
          }}
        />
        {repeat === 'once' && (
          <View style={[row, { justifyContent: 'space-between', minHeight: 36 }]}>
            <Text style={{ fontSize: 15, color: c.text }}>{t('1 分钟后', 'In one minute')}</Text>
            <Toggle
              accessibilityLabel={t('1 分钟后', 'In one minute')}
              value={soon}
              onValueChange={(v) => {
                Keyboard.dismiss()
                animateLayout(reduceMotion)
                quick(v)
              }}
            />
          </View>
        )}
        {!useMinute && (
          <View style={[row, { gap: 10, justifyContent: 'center' }]}>
            {number(t('小时，24 小时制', 'Hour, 24-hour clock'), hours, hour)}
            <Text style={{ fontSize: 27, color: c.muted }}>:</Text>
            {number(t('分钟', 'Minute'), minutes, minute)}
          </View>
        )}
        <Text style={{ fontSize: 13, color: useMinute || at ? c.secondary : c.danger, textAlign: 'center' }}>
          {useMinute
            ? t('从保存时开始计时', 'Starts when saved')
            : at
              ? t('下次运行 · ', 'Next · ') + when(at, t)
              : t('请填写 00:00 至 23:59 之间的时间', 'Enter a time between 00:00 and 23:59')}
        </Text>
      </View>
    </Sheet>
  )
}
type ListProps = {
  focus?: string
  consumed: (id: undefined) => void
  state?: PhoneView
  background?: () => void
  select?: (id: string) => void
  port?: SchedulePort
  extra?: React.ReactNode
  activity?: React.ReactNode
  computers: () => void
  review?: (text: string) => void
  notifications: () => void
  configure?: () => void
}
function Past({ state, select }: { state: PhoneView; select: (id: string) => void }) {
  const { t, c, reduceMotion } = useKit()
  const [error, fail] = useState(false)
  const [items, set] = useState<HistoryItem[]>()
  const { taskKey, taskResult } = state.device
  useEffect(() => {
    let live = true
    phone!
      .taskHistory()
      .then((raw) => {
        if (live) {
          set(JSON.parse(raw))
          fail(false)
        }
      })
      .catch(() => {
        if (live) fail(true)
      })
    return () => {
      live = false
    }
  }, [taskKey, taskResult])
  const visible = items?.filter((item) => !state.device.background || item.task !== taskKey)
  return (
    <RevealMotion reduce={reduceMotion}>
      {visible?.length ? (
        visible.map((item) => (
          <Item
            key={item.task}
            title={item.prompt}
            sub={item.text || t('在对话中查看', 'View in chat')}
            icon={item.completed ? CheckCircle2 : item.reported ? AlertCircle : Clock}
            onPress={() => select(item.chat)}
          />
        ))
      ) : (
        <Text style={{ fontSize: 14, color: c.secondary, marginVertical: 12 }}>
          {error
            ? t('无法读取记录', 'Could not load history')
            : items
              ? t('暂无后台任务记录', 'No past tasks')
              : t('正在读取…', 'Loading…')}
        </Text>
      )}
    </RevealMotion>
  )
}
function useSchedules(port: SchedulePort) {
  const { t, feedback } = useKit()
  const [snapshot, show] = useState<Snapshot>()
  const [active, foreground] = useState(AppState.currentState !== 'background')
  const seq = useRef(0)
  const writing = useRef(false)
  const [busy, wait] = useState(false)
  const [issue, report] = useState('')
  const call = useCallback(
    async (op = 'list', body: object = {}) => {
      if (writing.current) return
      const change = op !== 'list',
        key = ++seq.current
      if (change) {
        writing.current = true
        wait(true)
      }
      report('')
      try {
        const next: Snapshot = JSON.parse(await port(op, JSON.stringify(body)))
        if (!Array.isArray(next.items)) throw new Error('Missing list')
        if (seq.current !== key) return
        show(next)
        if (next.issue) {
          report(
            next.issue === 'permission'
              ? t('请先开启通知', 'Enable notifications first')
              : next.issue === 'limit'
                ? t('提醒数量已达上限', 'Reminder limit reached')
                : t('没有保存，请重试', 'Could not save. Try again'),
          )
          return
        }
        if (change) feedback('select')
        return next
      } catch {
        if (seq.current === key) report(t('操作未完成，请刷新后重试。', 'Could not finish. Refresh and retry.'))
      } finally {
        if (change) writing.current = false
        if (change && seq.current === key) wait(false)
      }
    },
    [t, feedback, port],
  )
  useEffect(() => {
    const sub = AppState.addEventListener('change', (state) => foreground(state === 'active'))
    return () => {
      sub.remove()
      seq.current++
    }
  }, [])
  useEffect(() => {
    if (active) void call()
  }, [call, active])
  useEffect(() => {
    if (!active || !snapshot || issue || busy) return
    const delay = scheduleRefresh(snapshot.items, Date.now())
    if (delay == null) return
    const timeout = setTimeout(() => void call(), delay)
    return () => clearTimeout(timeout)
  }, [snapshot, active, busy, issue, call])
  return { call, snapshot, issue, busy }
}

function metricName(key: string, t: Translate) {
  const names: Record<string, string> = {
    time: t('手机时间', 'Device time'),
    battery: t('电量', 'Battery'),
    charging: t('充电状态', 'Charging'),
    storage: t('可用存储', 'Free storage'),
    memory: t('可用内存', 'Free memory'),
  }
  return names[key] || key
}
function metricSummary(item: PhoneSchedule, t: Translate) {
  if (!item.metrics?.length) return item.result?.replace(/\s+/g, ' ').slice(0, 88)
  return item.metrics
    .filter((m) => m.id !== 'time' && m.id !== 'charging')
    .slice(0, 2)
    .map((m) => metricName(m.id, t) + ' ' + m.value)
    .join(' · ')
}
export function TaskList({
  focus,
  consumed,
  port = androidPort,
  extra,
  activity,
  state,
  background,
  select,
  computers,
  review,
  notifications,
  configure,
}: ListProps) {
  const { c, t, reduceMotion } = useKit()
  const colors = useColors()
  const { snapshot, call, issue, busy } = useSchedules(port)
  const [selected, choose] = useState<string>()
  const [editing, edit] = useState(false)
  const [expanded, expand] = useState(false)
  const [checking, remove] = useState(false)
  const [failedLink,showFailure]=useState('')
  const tasks = snapshot?.items || []
  const task = tasks.find((item) => item.id === selected)
  useEffect(() => {
    if (!focus || !snapshot || busy || editing) return
    if (snapshot.items.some((item) => item.id === focus)) {
      choose(focus)
      remove(false)
    }
    consumed(undefined)
  }, [focus, snapshot, busy, editing, consumed])
  const launch = (id?: string) => {
    remove(false)
    choose(id)
    edit(!id)
  }
  const close = () => {
    if (!busy) {
      choose(undefined)
      edit(false)
      remove(false)
    }
  }
  const run = (op: string, body: object, leave = false) =>
    void call(op, body).then((result) => {
      if (result && leave) {
        choose(undefined)
        edit(false)
        remove(false)
      }
    })
  const rowStyle = { flex: 1, minWidth: 0, paddingVertical: 12, gap: 4 }
  const running = tasks.some((x) => x.status === 'running')
  const label = t('新建定时任务', 'New schedule')
  const details = (item: PhoneSchedule) => {
    const Icon = glyphs[item.kind]
    const done = item.repeat === 'once' && !item.enabled && !!item.lastAt
    const displayTime = item.enabled ? when(item.nextAt, t) : item.time
    const leading =
      item.repeat === 'once' ? displayTime : repeatLabels(t)[cadences.indexOf(item.repeat)] + ' · ' + item.time
    const detail = done
      ? when(item.lastAt!, t)
      : item.enabled
        ? leading
        : t('已暂停', 'Paused') + ' · ' + leading
    return (
      <View key={item.id} style={[row, { gap: 12, borderBottomWidth: 1 / 3, borderColor: c.border }]}>
        <MotionPress
          style={[row, { flex: 1, gap: 12 }]}
          onPress={() => launch(item.id)}
          accessibilityRole="button"
          accessibilityLabel={heading(item, t) + ' · ' + detail + ' · ' + summary(item, t)}
        >
          <Icon size={19} strokeWidth={1.8} color={item.status === 'review' ? colors.warning : c.secondary} />
          <View style={rowStyle}>
            <Text numberOfLines={2} style={{ fontSize: 16, color: c.text, fontWeight: '500' }}>
              {heading(item, t)}
            </Text>
            <Text style={{ fontSize: 13, color: c.secondary }}>{detail}</Text>
            {!!item.status && (
              <Text
                numberOfLines={2}
                style={{
                  fontSize: 13,
                  color:
                    item.status === 'failed' ? c.danger : item.status === 'running' ? c.accent : c.secondary,
                }}
              >
                {item.lastAt&&item.enabled&&item.status!=='running'?t('上次 · ','Last · '):''}{summary(item, t)}
                {item.status === 'ok' && item.kind !== 'reminder' && metricSummary(item, t)
                  ? ' · ' + metricSummary(item, t)
                  : ''}
              </Text>
            )}
          </View>
        </MotionPress>
        {done || item.status === 'running' ? (
          <MotionPress
            onPress={() => launch(item.id)}
            accessibilityRole="button"
            accessibilityLabel={t('查看结果', 'View result')}
            style={{ width: 44, height: 48, justifyContent: 'center', alignItems: 'flex-end' }}
          >
            <ChevronRight size={18} color={c.secondary} />
          </MotionPress>
        ) : (
          <Toggle
            value={item.enabled}
            disabled={busy}
            accessibilityLabel={heading(item, t)}
            onValueChange={(enabled) => run('toggle', { id: item.id, enabled })}
          />
        )}
      </View>
    )
  }
  return (
    <>
      <ScrollView
        contentContainerStyle={{ paddingHorizontal: 20, paddingTop: 8, paddingBottom: state ? 48 : 108 }}
      >
        <PlainList>
          {state?.device.background && background && (
            <Item
              icon={AppWindow}
              title={state.device.background}
              sub={t('查看手机任务进度', 'View active phone task')}
              onPress={background}
            />
          )}
          <Item icon={Plus} title={label} color={c.accent} onPress={() => launch()} />
          {!!issue && <Item icon={RefreshCw} title={issue} onPress={() => void call()} />}
          {snapshot && !snapshot.blocked && !snapshot.armed && (
            <Item
              icon={AlertCircle}
              title={t('系统尚未安排下次运行，点按重试', 'Could not schedule. Tap to retry.')}
              onPress={() => void call()}
            />
          )}
          {((tasks.length > 0 && state && !state.device.notification) || snapshot?.blocked) && (
            <Item
              icon={BellRing}
              title={t('开启任务通知', 'Enable task notifications')}
              onPress={notifications}
            />
          )}
          {tasks.length > 0 ? (
            <Group>{tasks.map(details)}</Group>
          ) : snapshot ? (
            <Text style={{ fontSize: 14, color: c.secondary, marginVertical: 14, lineHeight: 21 }}>
              {state
                ? t('设一个提醒，或让 Agent 定期帮你查资料。', 'Set a reminder or schedule a recurring lookup.')
                : t('按时提醒，支持每天或工作日重复。', 'Schedule a one-off, daily or weekday reminder.')}
            </Text>
          ) : null}
          {tasks.some((x) => x.enabled) && snapshot && !snapshot.exact && (
            <Item
              icon={Clock}
              title={t('准时提醒', 'On-time reminders')}
              sub={t('系统省电时可能延迟', 'Battery saving may delay this task')}
              value={t('去开启', 'Enable')}
              onPress={() => run('exact', {})}
            />
          )}
          <Group>
            {extra}
            <Item icon={Monitor} title={t('电脑任务', 'Desktop tasks')} onPress={computers} />
            <Item
              icon={History}
              title={t('手机操作记录', 'Phone activity')}
              value={expanded ? t('收起', 'Hide') : undefined}
              onPress={() => {
                animateLayout(reduceMotion)
                expand(!expanded)
              }}
            />
            {expanded && (state && select ? <Past state={state} select={select} /> : activity)}
          </Group>
        </PlainList>
      </ScrollView>
      {editing ? (
        <EditorSheet
          {...{ state, task, busy, issue, close }}
          configure={() => {
            close()
            configure?.()
          }}
          permissions={snapshot?.blocked ? notifications : undefined}
          save={(body) => run('save', body, true)}
        />
      ) : task ? (
        <Sheet
          close={close}
          title={
            checking ? t('删除定时任务？', 'Delete schedule?') : kindLabels(t)[taskKinds.indexOf(task.kind)]
          }
        >
          <View style={{ paddingHorizontal: 20, paddingTop: 18, gap: 14 }}>
            {(checking || task.kind !== 'status') && (
              <Text style={{ fontSize: 18, lineHeight: 26, color: c.text, fontWeight: '600' }}>
                {heading(task, t)}
              </Text>
            )}
            {checking ? (
              <>
                <Button
                  label={t('确认删除', 'Delete')}
                  busy={busy}
                  variant="danger"
                  onPress={() => run('delete', { id: task.id }, true)}
                />
                <Button
                  label={t('取消', 'Cancel')}
                  disabled={busy}
                  variant="secondary"
                  onPress={() => remove(false)}
                />
              </>
            ) : (
              <>
                <Text style={{ fontSize: 14, lineHeight: 21, color: c.secondary }}>
                  {[
                    task.model,
                    task.enabled
                      ? t('下次 · ', 'Next · ') + when(task.nextAt, t)
                      : task.repeat === 'once' && task.lastAt
                        ? ''
                        : repeatLabels(t)[cadences.indexOf(task.repeat)] + ' · ' + task.time,
                    summary(task, t) + (task.lastAt ? ' · ' + when(task.lastAt, t) : ''),
                  ]
                    .filter(Boolean)
                    .join('\n')}
                </Text>
                {task.metrics?.length ? (
                  <View
                    style={{
                      paddingHorizontal: 14,
                      paddingVertical: 3,
                      backgroundColor: c.surface,
                      borderRadius: corners.card,
                    }}
                  >
                    {task.metrics.map(({ id, value }, i) => (
                      <View
                        key={id}
                        style={[
                          row,
                          {
                            paddingVertical: 12,
                            gap: 8,
                            borderTopColor: c.border,
                            borderTopWidth: i ? 0.4 : 0,
                            flexWrap: 'wrap',
                          },
                        ]}
                      >
                        <Text style={{ fontSize: 14, color: c.secondary }}>{metricName(id, t)}</Text>
                        <Text
                          style={{
                            textAlign: 'right',
                            flexGrow: 1,
                            flexShrink: 1,
                            fontWeight: '500',
                            color: c.text,
                            fontSize: 14,
                            fontVariant: ['tabular-nums'],
                          }}
                        >
                          {value}
                        </Text>
                      </View>
                    ))}
                  </View>
                ) : (
                  !!task.result &&
                  task.kind !== 'reminder' && (
                    <Text
                      selectable
                      style={{
                        backgroundColor: c.surface,
                        borderRadius: corners.field,
                        fontSize: 15,
                        lineHeight: 23,
                        padding: 14,
                        color: c.text,
                      }}
                    >
                      {task.result}
                    </Text>
                  )
                )}
                {task.sources?.length?<View style={{gap:4}}>
                  {task.sources.map(({url,label})=>{
                    const title=label==='发布页'?t('发布页','Release'):label==='词条'?t('词条','Wikipedia'):label==='讨论'?t('讨论','Discussion'):label
                    return <MotionPress key={url} accessibilityRole="link" accessibilityLabel={title+' '+url}
                      style={[row,{minHeight:44,gap:8,paddingHorizontal:11,borderRadius:corners.field,backgroundColor:c.surface}]}
                      onPress={()=>{showFailure('');void Linking.openURL(url).catch(()=>showFailure(task.id))}}>
                      <Text style={{fontSize:14,fontWeight:'600',color:c.accent}}>{title}</Text>
                      <Text numberOfLines={1} ellipsizeMode="middle" style={{flex:1,fontSize:13,color:c.secondary}}>
                        {url.slice(url.indexOf('/',8)+1)||url}
                      </Text><ArrowUpRight size={17} color={c.secondary}/>
                    </MotionPress>
                  })}
                  {failedLink===task.id&&<Text selectable style={{color:c.secondary}}>{t('无法打开链接','Cannot open link')}</Text>}
                </View>:null}
                {!!task.reason && (
                  <Text style={{ fontSize: 14, lineHeight: 21, color: c.secondary }}>
                    {explanation(task.reason, t)}
                  </Text>
                )}
                {task.status === 'review' && review && (
                  <Button
                    label={t('到对话中确认', 'Review in chat')}
                    icon={MessageSquare}
                    onPress={() => {
                      close()
                      review?.(task.prompt)
                    }}
                  />
                )}
                {task.status === 'running' ? (
                  <Button
                    label={t('停止', 'Stop')}
                    icon={Square}
                    busy={busy}
                    onPress={() => run('stop', { id: task.id })}
                  />
                ) : (
                  <>
                    <Button
                      label={t('立即试跑', 'Run now')}
                      icon={Play}
                      variant={task.status === 'review' ? 'secondary' : 'primary'}
                      disabled={running || busy}
                      onPress={() => run('run', { id: task.id })}
                    />
                    <View style={[row, { gap: 12 }]}>
                      <View style={{ flex: 1 }}>
                        <Button
                          label={t('编辑', 'Edit')}
                          icon={Pencil}
                          disabled={busy}
                          variant="secondary"
                          onPress={() => edit(true)}
                        />
                      </View>
                      <View style={{ flex: 1 }}>
                        <Button
                          label={t('删除', 'Delete')}
                          icon={Trash2}
                          disabled={busy}
                          variant="danger"
                          onPress={() => {
                            animateLayout(reduceMotion)
                            remove(true)
                          }}
                        />
                      </View>
                    </View>
                  </>
                )}
              </>
            )}
            {!!issue && <Text style={{ fontSize: 14, color: c.danger }}>{issue}</Text>}
          </View>
        </Sheet>
      ) : null}
    </>
  )
}
