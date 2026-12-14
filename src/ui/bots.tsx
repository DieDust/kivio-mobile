import { useDeferredValue, useEffect, useMemo, useState } from 'react'
import { Alert, FlatList, RefreshControl, ScrollView, View } from 'react-native'
import {
  ArrowLeftRight,
  BookOpen,
  CalendarClock,
  Check,
  ChevronDown,
  ChevronRight,
  ListChecks,
  MessageCircle,
  Plug,
  Plus,
  RefreshCw,
  Search,
  Send,
  Users,
  Workflow,
} from 'lucide-react-native'
import { needsDeviceName } from './catalog'
import { MemoryEditor } from './memoryEditor'
import { keepMemoryOpen } from './memoryDraft'
import { botTurn } from './botTurn'
import { mobile, type Bot, type Host, type BotItem } from '../core'
import { BotGlyph } from './glyphs'
import { stage } from '../stage'
import {
  Button,
  Empty,
  Field,
  Header,
  Row,
  SearchBar,
  SearchToggle,
  Section,
  Sheet,
  Txt,
  styles,
  useKit,
} from './kit'
import {
  Device,
  HostAction,
  Loading,
  RunStatus,
  freshness,
  join,
  stamp,
  useAction,
  useFlow,
  useLoad,
  useDirectory,
} from './flow'
import { BotFace, useOpenBot, useRefresh } from './home'
import { directoryFeed } from './feed'
import { DirectoryList } from './directoryList'
import { matchesTerms, searchTerms } from './filters'
import { Exchange } from './collaboration'
import { useIsFocused } from '@react-navigation/native'
import { itemAnswers, showingChat, type Choices } from './routes'
import { ThreadRow } from './workspace'
import { trigger } from './tasks'

export function Bots() {
  const { hosts } = useDirectory(),
    { c, t } = useKit(),
    { busy, show } = useOpenBot()
  const { selection, tab } = useFlow()
  const [value, set] = useState<string | null>(null),
    refresh = useRefresh()
  const deferred = useDeferredValue(value?.trim())
  const query = value === null ? '' : deferred || ''
  const directory = useMemo(() => {
    return directoryFeed(hosts)
      .bots.slice()
      .sort((a, b) => Number(!!b.items) - Number(!!a.items) || b.time - a.time)
      .map((e) => {
        const raw = e.bot!.preview
        const turn = raw && botTurn(raw, t)
        return {
          ...e,
          preview: ((turn && turn.title) || raw)?.replace(/\s+/g, ' ').trim(),
          body: turn ? turn.body : undefined,
        }
      })
  }, [hosts, t])
  const entries = useMemo(() => {
    const terms = searchTerms(query)
    return terms.length
      ? directory.filter((e) =>
          matchesTerms(
            terms,
            e.bot!.name,
            e.preview,
            e.body,
            e.bot!.agent,
            e.host.label,
            e.items ? '待处理 Needs you' : undefined,
            e.bot!.paused ? '已暂停 Paused' : undefined,
          ),
        )
      : directory
  }, [directory, query])
  const multi = hosts.length > 1
  return (
    <>
      <Header title="Bots" right={<SearchToggle value={value} change={set} />} />
      {value !== null && (
        <SearchBar
          autoFocus
          placeholder={t('搜索 Bot 或消息', 'Find a Bot or message')}
          value={value}
          onChange={set}
        />
      )}
      <DirectoryList
        filter={query}
        data={entries}
        keyExtractor={(e) => e.key}
        refreshControl={refresh}
        ListEmptyComponent={
          <Empty
            icon={query ? Search : BotGlyph}
            title={
              query
                ? t('没有匹配结果', 'No matches')
                : hosts.length
                  ? t('暂无 Bot', 'No Bots yet')
                  : t('尚未连接电脑', 'No computers yet')
            }
            body={
              query
                ? t('试试电脑名、代理名或“待处理”。', 'Try a computer, agent or “Needs you”.')
                : hosts.length
                  ? t(
                      '在电脑上创建 Bot，然后下拉刷新。',
                      'Create a Bot on your computer, then pull to refresh.',
                    )
                  : undefined
            }
          >
            {query ? (
              <Button variant="plain" label={t('清空搜索', 'Clear search')} onPress={() => set('')} />
            ) : !hosts.length ? (
              <Button label={t('到首页连接', 'Connect from Home')} onPress={() => tab('Home')} />
            ) : null}
          </Empty>
        }
        renderItem={({ item: e }) => {
          const h = e.host,
            b = e.bot!,
            duplicate = needsDeviceName(h, hosts, (other) => other.bots.some((bot) => bot.name === b.name)),
            state = join(freshness(h, t), b.paused && t('已暂停', 'Paused')),
            message = query && e.body ? join(e.preview, e.body) : e.preview || b.agent
          const selected =
            showingChat(selection, h.key, b.homeConversationId) ||
            (selection?.name === 'bot' && selection.hostId === h.key && selection.id === b.id)
          return (
            <Row
              title={b.name}
              directory={e.items ? 'attention' : 'recent'}
              titleLines={2}
              selected={selected || undefined}
              leading={<BotFace bot={b} />}
              disabled={busy}
              unread={e.unread}
              accessibilityLabel={join(
                !!e.items && t('待处理 ' + e.items, e.items + ' need you'),
                b.name,
                h.label,
                state,
                message,
                stamp(b.updatedAt, true),
                e.unread && t('未读', 'Unread'),
              )}
              context={join(state, duplicate && h.label)}
              preview={message}
              previewLines={query ? 2 : 1}
              right={
                e.items ? (
                  <Txt kind="meta" style={{ color: c.accent, fontWeight: '600' }}>
                    {t('待处理 ' + e.items, e.items + ' need you')}
                  </Txt>
                ) : b.updatedAt ? (
                  <Txt kind="meta">{stamp(b.updatedAt)}</Txt>
                ) : undefined
              }
              secondary={multi && <Device host={h} />}
              onIntent={
                b.homeConversationId ? () => mobile.prefetch(h.key, b.homeConversationId!) : undefined
              }
              onPress={() => show(h, b)}
            />
          )
        }}
      />
    </>
  )
}

export function BotDetails({ host: h, id }: { host: Host; id: string }) {
  const flow = useFlow(),
    { t, c, zh } = useKit(),
    { run, busy } = useAction(),
    { show, busy: opening } = useOpenBot()
  const bot = h.bots.find((b) => b.id === id)
  const [title, enter] = useState(''),
    [newTopic, create] = useState(false)
  const [itemLimit, more] = useState(5)
  const online = h.status === 'online'
  const focused = useIsFocused()
  const items = useLoad(
    () => mobile.items(h.key, id),
    [h.key, id, bot?.needsYouCount],
    !!bot && online && focused && stage >= 2,
  )
  const [showPeers, peers] = useState(false),
    [manage, setManage] = useState<'memory' | 'connectors'>()
  const allowed = !!bot && keepMemoryOpen(h)
  useEffect(() => {
    if (!allowed) setManage(undefined)
  }, [allowed])
  const jobs = useLoad(() => mobile.collaborations(h.key, id), [h.key, id], showPeers && online && focused)
  if (!bot)
    return (
      <>
        <Header onBack={flow.back} title="Bot" />
        <Empty title={t('未找到 Bot', 'Bot unavailable')} />
      </>
    )
  const attention = items.data?.filter((x) => x.status === 'needs_you') || []
  const others = items.data?.filter((x) => x.status !== 'needs_you') || []
  const threads = h.threads
    .filter((x) => x.botId === bot.id && x.id !== bot.homeConversationId)
    .sort((a, b) => b.updatedAt - a.updatedAt)
  const plans = h.tasks.filter(
    (x) =>
      x.botIds?.includes(id) ||
      (x.conversationId &&
        (x.conversationId === bot.homeConversationId || threads.some((y) => y.id === x.conversationId))),
  )
  return (
    <>
      <Header
        title={t('Bot 资料', 'Bot profile')}
        subtitle={join(h.label, freshness(h, t))}
        onBack={flow.back}
        right={<HostAction host={h} />}
      />
      <FlatList
        data={threads}
        contentContainerStyle={{ paddingBottom: 24 }}
        keyExtractor={(x) => x.id}
        renderItem={({ item }) => <ThreadRow host={h} thread={item} multi={false} />}
        refreshControl={
          <RefreshControl
            refreshing={busy}
            onRefresh={() =>
              run(async () => {
                await mobile.refresh()
                items.reload()
                jobs.reload()
              })
            }
          />
        }
        ListFooterComponent={
          h.hasOlder && online ? (
            <Button
              variant="plain"
              label={t('加载较早话题', 'Load older topics')}
              onPress={() => run(() => mobile.loadAll(h.key))}
              busy={busy}
            />
          ) : undefined
        }
        ListHeaderComponent={
          <>
            <View style={[styles.row, { gap: 12, padding: 16 }]}>
              <BotFace bot={bot} />
              <View style={{ flex: 1, gap: 4 }}>
                <Txt kind="title">{bot.name}</Txt>
                {(bot.agent || bot.paused) && (
                  <Txt kind="meta">{join(bot.agent, bot.paused && t('已暂停', 'Paused'))}</Txt>
                )}
              </View>
            </View>
            <View style={[styles.wrap, { paddingHorizontal: 16 }]}>
              {(bot.homeConversationId || h.writable) && (
                <View style={{ flexGrow: 1, flexBasis: 128 }}>
                  <Button
                    busy={opening}
                    icon={MessageCircle}
                    label={t('主对话', 'Main chat')}
                    onPress={() => show(h, bot)}
                  />
                </View>
              )}
              {h.writable && (
                <View style={{ flexGrow: 1, flexBasis: 128 }}>
                  <Button
                    variant="secondary"
                    icon={Plus}
                    label={t('新话题', 'New topic')}
                    onPress={() => create(true)}
                  />
                </View>
              )}
            </View>
            {stage >= 2 && (
              <>
                <Section
                  title={t('工作事项', 'Items')}
                  count={items.data?.length || undefined}
                  action={
                    online
                      ? { label: t('刷新', 'Refresh'), onPress: items.reload, disabled: items.busy }
                      : undefined
                  }
                />
                <Loading state={items} />
                {[...attention, ...others.slice(0, itemLimit)].map((item) => (
                  <Row
                    key={item.uid}
                    title={item.title}
                    titleLines={2}
                    unread={item.status === 'needs_you'}
                    subtitle={join('#' + item.number, item.waitSummary || item.closeNote || item.description)}
                    right={<RunStatus value={item.status} />}
                    onPress={() => flow.open({ name: 'item', hostId: h.key, botId: id, id: item.uid })}
                  />
                ))}
                {others.length > itemLimit && (
                  <Button
                    variant="plain"
                    label={t('查看更多事项', 'More items')}
                    onPress={() => more(itemLimit + 20)}
                  />
                )}
                {!items.data?.length && !items.busy && !items.failure && (
                  <Txt kind="meta" style={{ paddingHorizontal: 16, paddingVertical: 8 }}>
                    {online ? t('暂无事项', 'No items') : t('请连接电脑查看', 'Reconnect to view items')}
                  </Txt>
                )}
                <Section title={t('协作', 'Collaboration')} />
                {h.full && stage >= 3 && h.capabilities.botGroups !== true && (
                  <Txt kind="meta" style={{ paddingHorizontal: 16 }}>
                    {t(
                      '更新电脑端后可使用同机 Bot 群组。',
                      'Update the Host to use Bot groups on this computer.',
                    )}
                  </Txt>
                )}
                {h.full && stage >= 3 && h.capabilities.botGroups === true && (
                  <Row
                    icon={Users}
                    title={t('群组', 'Groups')}
                    onPress={() => flow.open({ name: 'team', mode: 'groups', hostId: h.key, botId: id })}
                  />
                )}
                {h.full && h.writable && bot.homeConversationId && (
                  <Row
                    icon={Send}
                    title={t('跨设备委派', 'Cross-device delegation')}
                    onPress={() => flow.open({ name: 'team', mode: 'transfer', hostId: h.key, botId: id })}
                  />
                )}
                <Row
                  icon={ArrowLeftRight}
                  title={t('协作与回传', 'Collaboration and replies')}
                  right={
                    showPeers ? (
                      <ChevronDown size={18} color={c.muted} />
                    ) : (
                      <ChevronRight size={18} color={c.muted} />
                    )
                  }
                  onPress={() => peers(!showPeers)}
                />
                {showPeers && (
                  <>
                    <Loading state={jobs} />
                    {!jobs.busy && !jobs.failure && !jobs.data?.length && (
                      <Txt kind="meta" style={{ paddingHorizontal: 16, paddingVertical: 8 }}>
                        {online
                          ? t('暂无协作记录', 'No collaboration history')
                          : t('请连接电脑查看', 'Reconnect to view collaborations')}
                      </Txt>
                    )}
                    {jobs.data?.map((job) => (
                      <Exchange key={job.id} host={h} job={job} />
                    ))}
                  </>
                )}
              </>
            )}
            {!!plans.length && <Section title={t('关联任务', 'Linked tasks')} />}
            {plans.map((x) => (
              <Row
                key={x.kind + x.id}
                title={x.name}
                titleLines={2}
                icon={x.kind === 'schedule' ? CalendarClock : Workflow}
                subtitle={trigger(x, zh)}
                onPress={() => flow.open({ name: 'task', hostId: h.key, id: x.id, kind: x.kind })}
              />
            ))}
            {h.full && stage >= 3 && online && (
              <>
                <Section title={t('管理', 'Manage')} />
                <Row icon={BookOpen} title={t('记忆', 'Memory')} onPress={() => setManage('memory')} />
                <Row
                  icon={Plug}
                  title={t('消息渠道', 'Connectors')}
                  onPress={() => setManage('connectors')}
                />
              </>
            )}
            {(!!threads.length || (h.hasOlder && online)) && (
              <Section title={t('历史话题', 'Topics')} count={threads.length || undefined} />
            )}
          </>
        }
      />
      {newTopic && (
        <Sheet title={t('新话题', 'New topic')} close={() => create(false)}>
          <View style={styles.pad}>
            <Field label={t('话题名称', 'Topic title')} value={title} onChangeText={enter} />
            <Button
              busy={busy}
              disabled={!title.trim() || !h.writable}
              label={t('创建', 'Create')}
              onPress={() =>
                run(async () => {
                  const conversationId = await mobile.botChat(h.key, id, title.trim())
                  create(false)
                  enter('')
                  if (flow.isVisible()) flow.open({ name: 'chat', hostId: h.key, conversationId })
                })
              }
            />
          </View>
        </Sheet>
      )}
      {manage === 'memory' && allowed && (
        <MemoryEditor
          key={JSON.stringify([h.key, h.environmentId, bot.id])}
          host={h}
          bot={bot}
          close={() => setManage(undefined)}
        />
      )}
      {manage === 'connectors' && h.full && online && (
        <Channels host={h} bot={bot} close={() => setManage(undefined)} />
      )}
    </>
  )
}
function Channels({ host: h, bot, close }: { host: Host; bot: Bot; close: () => void }) {
  const { t, c } = useKit()
  const { run, busy } = useAction()
  const channels = useLoad(() => mobile.connectors(h.key, bot.id), [h.key, bot.id])
  const [error, fail] = useState('')
  return (
    <Sheet title={t('消息渠道', 'Connectors')} close={close}>
      <View style={styles.pad}>
        <Loading state={channels} />
        {!!error && <Txt style={{ color: c.danger }}>{error}</Txt>}
        {channels.data?.map((x) => (
          <View key={x.id}>
            <Row
              title={x.name}
              subtitle={join(x.platform, x.enabled ? t('启用', 'Enabled') : t('停用', 'Disabled'))}
              right={<RunStatus value={x.status} />}
            />
            {h.writable && (
              <View style={styles.wrap}>
                {x.enabled && (
                  <Button
                    variant="secondary"
                    icon={RefreshCw}
                    label={t('重连', 'Reconnect')}
                    disabled={busy}
                    onPress={() =>
                      run(async () => {
                        fail('')
                        await mobile.reconnect(h.key, x.id, bot.id)
                        channels.reload()
                      }, fail)
                    }
                  />
                )}
                {x.platform.toLowerCase() !== 'imessage' && (
                  <Button
                    variant={x.enabled ? 'danger' : 'primary'}
                    disabled={busy || channels.busy}
                    label={x.enabled ? t('停用渠道', 'Disable connector') : t('启用渠道', 'Enable connector')}
                    onPress={() => {
                      const action = x.enabled
                        ? t('停用渠道', 'Disable connector')
                        : t('启用渠道', 'Enable connector')
                      Alert.alert(action, join(h.label, bot.name, x.name), [
                        { text: t('取消', 'Cancel'), style: 'cancel' },
                        {
                          text: action,
                          style: x.enabled ? 'destructive' : 'default',
                          onPress: () =>
                            run(async () => {
                              fail('')
                              await mobile.channelEnabled(h.key, bot.id, x.id, !x.enabled)
                              channels.reload()
                            }, fail),
                        },
                      ])
                    }}
                  />
                )}
              </View>
            )}
          </View>
        ))}
        {channels.data?.length === 0 && <Txt>{t('暂无渠道', 'No connectors')}</Txt>}
      </View>
    </Sheet>
  )
}

export function BotItemView({ host: h, botId, id }: { host: Host; botId: string; id: string }) {
  const { back, open } = useFlow(),
    { t, c } = useKit()
  const details = useLoad(() => mobile.items(h.key, botId), [h.key, botId], h.status === 'online')
  const item = details.data?.find((x) => x.uid === id)
  const name = h.bots.find((bot) => bot.id === botId)?.name
  const [comment, set] = useState('')
  const { run, busy } = useAction()
  return (
    <>
      <Header
        onBack={back}
        title={join(t('工作事项', 'Item'), item && '#' + item.number)}
        subtitle={join(h.label, name, freshness(h, t))}
        right={<HostAction host={h} />}
      />
      <ScrollView
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={styles.pad}
        refreshControl={<RefreshControl refreshing={details.busy} onRefresh={details.reload} />}
      >
        <Loading state={details} />
        {item && (
          <>
            <View style={{ gap: 4 }}>
              <Txt kind="title" selectable>
                {item.title}
              </Txt>
              <View style={styles.wrap}>
                <RunStatus value={item.status} />
                <Txt kind="meta">{stamp(item.updatedAt, true)}</Txt>
              </View>
            </View>
            {!!item.description && <Txt selectable>{item.description}</Txt>}
            {!!item.doneMeans && (
              <View style={{ gap: 4 }}>
                <View style={styles.row}>
                  <ListChecks color={c.muted} size={18} />
                  <Txt kind="label" style={{ flex: 1 }}>
                    {t('完成标准', 'Completion criteria')}
                  </Txt>
                </View>
                <Txt selectable>{item.doneMeans}</Txt>
              </View>
            )}
            {item.waitSummary && <Txt>{item.waitSummary}</Txt>}
            {item.closeNote && <Txt>{item.closeNote}</Txt>}
            {item.status === 'needs_you' && item.question && (
              <Decision key={item.version} host={h} item={item} reload={details.reload} />
            )}
            <Button
              variant="secondary"
              icon={MessageCircle}
              label={t('原话题', 'Open topic')}
              onPress={() => open({ name: 'chat', hostId: h.key, conversationId: item.conversationId })}
            />
            {item.links.map((link, i) => {
              const task = h.tasks.find((x) => x.kind === link.kind && x.id === link.ref)
              const cid = link.targetConversationId
              return (
                <Row
                  key={i}
                  title={link.label || link.ref}
                  subtitle={link.kind}
                  onPress={
                    task
                      ? () => open({ name: 'task', hostId: h.key, id: task.id, kind: task.kind })
                      : cid && h.threads.some((x) => x.id === cid)
                        ? () => open({ name: 'chat', hostId: h.key, conversationId: cid })
                        : undefined
                  }
                />
              )
            })}
            {h.writable && (
              <>
                <Field
                  label={t('补充说明', 'Add a comment')}
                  editable={!busy}
                  multiline
                  value={comment}
                  onChangeText={set}
                />
                <Button
                  disabled={!comment.trim()}
                  icon={Send}
                  busy={busy}
                  label={t('发送', 'Send')}
                  onPress={() =>
                    run(async () => {
                      await mobile.comment(h.key, botId, item.number, comment)
                      set('')
                      details.reload()
                    })
                  }
                />
              </>
            )}
          </>
        )}
        {!item && !details.busy && !details.failure && (
          <Empty
            icon={ListChecks}
            title={
              h.status === 'online'
                ? t('暂无可查看的事项', 'Item unavailable')
                : t('连接电脑后查看事项', 'Reconnect to view this item')
            }
          />
        )}
      </ScrollView>
    </>
  )
}
function Decision({ host, item, reload }: { host: Host; item: BotItem; reload: () => void }) {
  const { t, c } = useKit()
  const [answers, answer] = useState<Choices>({})
  const [note, setNote] = useState('')
  const [locked, lock] = useState(false)
  const [error, fail] = useState('')
  const { busy, run } = useAction()
  const asks = item.question!.asks
  const values = itemAnswers(asks, answers)
  const disabled = !host.writable || busy || locked
  function submit() {
    if (disabled) return
    run(
      async () => {
        fail('')
        await mobile.decide(host.key, item, values, note.trim() || undefined)
        lock(true)
        reload()
      },
      (message) => {
        fail(message)
        reload()
      },
    )
  }
  return (
    <View style={{ padding: 12, borderRadius: 14, gap: 12, backgroundColor: c.surface }}>
      {item.question!.comment && <Txt>{item.question!.comment}</Txt>}
      {asks.map((q) => {
        const current = answers[q.id] || {},
          chosen = current.options || []
        return (
          <View key={q.id} style={{ gap: 8 }}>
            <Txt kind="title">{q.question}</Txt>
            {!!q.options.length && q.multi && <Txt kind="meta">{t('可多选', 'Select multiple')}</Txt>}
            {q.options.map((option) => {
              const checked = chosen.includes(option)
              const text = join(option, q.recommended === option && t('推荐', 'Recommended'))
              return (
                <Button
                  key={option}
                  selected={checked}
                  disabled={disabled}
                  icon={checked ? Check : undefined}
                  variant={checked ? 'primary' : 'secondary'}
                  label={text}
                  onPress={() => {
                    const options = checked
                      ? chosen.filter((v) => v !== option)
                      : q.multi
                        ? [...chosen, option]
                        : [option]
                    answer({ ...answers, [q.id]: { options, other: q.multi ? current.other : undefined } })
                  }}
                />
              )
            })}
            <Field
              label={q.options.length ? t('其他回答', 'Other answer') : t('回答', 'Answer')}
              value={current.other || ''}
              editable={!disabled}
              onChangeText={(other) =>
                answer({ ...answers, [q.id]: { other, options: q.multi ? chosen : [] } })
              }
            />
          </View>
        )
      })}
      <Field
        label={t('附加说明', 'Note')}
        editable={!disabled}
        multiline
        value={note}
        onChangeText={setNote}
      />
      {!!error && <Txt style={{ color: c.danger }}>{error}</Txt>}
      <Button
        disabled={disabled || (!note.trim() && !Object.keys(values).length)}
        busy={busy}
        label={locked ? t('已提交回答', 'Submitted') : t('提交回答', 'Submit answers')}
        onPress={submit}
      />
    </View>
  )
}
