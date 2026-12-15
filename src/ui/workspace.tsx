import { useCallback, useContext, useDeferredValue, useEffect, useMemo, useState } from 'react'
import { Keyboard, ScrollView, View, useWindowDimensions } from 'react-native'
import {
  Check,
  ChevronDown,
  ChevronRight,
  Cpu,
  Folder,
  Layers,
  MessagesSquare,
  Plus,
  Search,
  Send,
  SlidersHorizontal,
} from 'lucide-react-native'
import { mobile, type Agent, type Host, type Thread } from '../core'
import { BotGlyph } from './glyphs'
import {
  Button,
  Empty,
  Field,
  FilterPill,
  Header,
  IconButton,
  ListPaneWidth,
  ProjectBadge,
  Row,
  SearchBar,
  SearchToggle,
  Section,
  Segments,
  Sheet,
  Txt,
  animateLayout,
  styles,
  useKit,
} from './kit'
import {
  HostAction,
  Loading,
  RunStatus,
  freshness,
  join,
  source,
  stamp,
  useAction,
  useDirectory,
  useFlow,
  useLoad,
} from './flow'
import { useDraft } from './draft'
import { conversationModel, moveFirstMessage } from './newConversation'
import { showingChat } from './routes'
import { pendingByConversation, rows, threadPreview, type WorkRow } from './catalog'
import { DirectoryList } from './directoryList'
import { needsAuth } from './feed'
import { matchesTerms, searchTerms, type WorkspaceFilter } from './filters'
import { statusNames, WorkspaceFilters, type Facets } from './workspaceFilter'
import { useRefresh } from './home'

const KNOWN_PROVIDERS: Record<string, string> = {
  openai: 'OpenAI',
  anthropic: 'Anthropic',
  google: 'Google',
  gemini: 'Gemini',
  openrouter: 'OpenRouter',
  deepseek: 'DeepSeek',
  xai: 'xAI',
  ollama: 'Ollama',
  mistral: 'Mistral',
  groq: 'Groq',
  azure: 'Azure',
  bedrock: 'Bedrock',
  vertex: 'Vertex AI',
}

function formatProvider(providerId?: string, agentName?: string) {
  const raw = providerId?.trim()
  if (!raw) return undefined
  const key = raw.toLowerCase()
  if (key === 'default' || key === 'builtin' || key === 'host' || key === 'local') return undefined
  const label = KNOWN_PROVIDERS[key] || (raw.includes('_') || raw.includes('-') ? raw : raw)
  if (agentName && agentName.toLowerCase().includes(label.toLowerCase())) return undefined
  return label
}

export function ThreadRow({
  host: h,
  thread: x,
  multi,
  indent = false,
  duplicate = false,
  query = '',
}: {
  host: Host
  thread: Thread
  multi: boolean
  indent?: boolean
  duplicate?: boolean
  query?: string
}) {
  const { open, selection } = useFlow()
  const { t, c } = useKit()
  const title = x.title || t('新对话', 'New conversation')
  const pending = pendingByConversation(h.pending).get(x.id)
  const preview = threadPreview(x, pending, query)
  const owner = (!indent || !!query) && source(h, x)
  const showDevice = (duplicate || multi) && h.label
  const label = join(
    x.pinned && t('已置顶', 'Pinned'),
    owner && owner !== title && owner,
    !duplicate && (!owner || x.agent !== 'Kivio Agent') && x.agent !== owner && x.agent,
    showDevice,
    freshness(h, t),
  )
  const working = x.status === 'running' && !pending
  const isApproval = pending && (pending.kind === 'approval' || pending.kind === 'consent')
  const attention = pending && (pending.kind === 'input' ? t('需要你', 'Needs you') : t('待批准', 'Approve'))
  const last = h.status !== 'online' && (attention || working) && t('上次', 'Last')
  const status = attention || (working && t('工作中', 'Working'))
  return (
    <View style={{ paddingStart: indent ? 28 : 0 }}>
      <Row
        title={title}
        directory={status ? 'attention' : 'recent'}
        titleLines={2}
        preview={preview}
        previewLines={pending || query ? 2 : 1}
        leading={
          !indent ? (
            x.botId ? (
              <ProjectBadge
                name={owner || title}
                size={22}
                round
                icon={BotGlyph}
                tintColor={c.warning}
                tintBg={c.warningSoft}
                faded={!working && !attention && !x.unread}
              />
            ) : (
              <ProjectBadge
                name={owner || title}
                size={22}
                faded={!working && !attention && !x.unread}
              />
            )
          ) : undefined
        }
        selected={showingChat(selection, h.key, x.id) || undefined}
        subtitle={label}
        unread={x.unread}
        accessibilityLabel={join(
          last,
          status,
          title,
          !showDevice && h.label,
          label,
          preview,
          stamp(x.updatedAt, true),
          x.unread && t('未读', 'Unread'),
        )}
        right={
          last ? (
            <Txt kind="meta">{join(last, status)}</Txt>
          ) : working ? (
            <RunStatus value="Working" since={x.updatedAt} />
          ) : attention ? (
            <Txt
              kind="meta"
              style={{ color: isApproval ? c.warning : c.indigo, fontWeight: '500' }}
            >
              {attention}
            </Txt>
          ) : (
            <Txt kind="meta" style={{ fontVariant: ['tabular-nums'] }}>
              {stamp(x.updatedAt)}
            </Txt>
          )
        }
        onIntent={() => mobile.prefetch(h.key, x.id)}
        onPress={() => open({ name: 'chat', hostId: h.key, conversationId: x.id })}
      />
    </View>
  )
}

export function Workspace({ choose = false, filter }: { choose?: boolean; filter?: WorkspaceFilter }) {
  const { hosts } = useDirectory()
  const { t, c, feedback, reduceMotion } = useKit()
  const { back, open, replace, tab } = useFlow()
  const refresh = useRefresh()
  const multi = hosts.length > 1
  const { width, fontScale } = useWindowDimensions()
  const pane = useContext(ListPaneWidth) ?? width
  const compact = pane / fontScale < 310
  const [index, select] = useState<WorkspaceFilter['index']>(choose ? 1 : (filter?.index ?? 0))
  const { run, busy } = useAction()
  const [facets, setFacets] = useState<Facets>({ status: filter?.status ?? 'all' })
  const { hostId, status } = facets
  const [picking, pick] = useState(false)
  const [search, setSearch] = useState<string | null>(filter?.query || null)
  const [fromLink, linked] = useState(!!filter)
  const searching = search !== null
  const deferred = useDeferredValue(search?.trim())
  const query = (searching && (fromLink ? search.trim() : deferred)) || ''
  const filtered = !!query || status !== 'all'
  const active = !!hostId || status !== 'all'
  const scoped = useMemo(
    () => (hostId ? hosts.filter((h) => h.key === hostId && !needsAuth(h)) : hosts),
    [hosts, hostId],
  )
  const earlier = scoped.filter((h) => h.hasOlder && h.status === 'online')
  const unavailable = !!hostId && !scoped.length
  const summary = join(
    status !== 'all' && statusNames(t)[status],
    hostId && (scoped[0]?.label || t('电脑已不可用', 'Computer unavailable')),
  )
  const [expanded, expand] = useState(new Set<string>())
  const [collapsed, collapse] = useState(new Set<string>())
  useEffect(() => {
    if (!filter) return
    pick(false)
    select(filter.index)
    linked(true)
    setSearch(filter.query || null)
    setFacets({ status: filter.status })
    collapse(new Set())
  }, [filter])
  const all = useMemo(
    () => rows(scoped, index, query, expanded, choose, status),
    [scoped, index, query, expanded, choose, status],
  )
  const data = useMemo(() => {
    if (!filtered || !index || !collapsed.size) return all
    let hideThreads = false
    return all.filter((item) => {
      if (item.group) hideThreads = collapsed.has(item.key)
      return item.group || !hideThreads
    })
  }, [all, index, collapsed, filtered])
  const changeSearch = useCallback((value: string | null) => {
    linked(false)
    setSearch(value)
    collapse((old) => (old.size ? new Set() : old))
  }, [])
  function apply(next: Facets) {
    setFacets(next)
    collapse(new Set())
    pick(false)
  }
  const noHosts = !hosts.length

  function render({ item }: { item: WorkRow }) {
    const { h, group: g, set, thread, key } = item
    if (thread)
      return choose ? null : (
        <ThreadRow
          host={h}
          thread={thread}
          multi={multi}
          indent={!!index}
          duplicate={item.duplicate}
          query={query}
        />
      )
    if (!g) return null
    const isOpen = !choose && (filtered ? !collapsed.has(key) : expanded.has(key))
    function toggle() {
      feedback('select')
      animateLayout(reduceMotion)
      const change = filtered ? collapse : expand
      change((old) => {
        const next = new Set(old)
        if (next.has(key)) next.delete(key)
        else next.add(key)
        return next
      })
    }
    function add() {
      ;(choose ? replace : open)({
        name: 'new',
        hostId: h.key,
        ...(set ? { setId: g!.id } : { projectId: g!.id }),
      })
    }
    return (
      <Row
        title={g.name}
        titleLines={2}
        leading={<ProjectBadge name={g.name} size={24} round={!!set} icon={set ? Layers : undefined} />}
        subtitle={join((item.duplicate || multi) && h.label, freshness(h, t))}
        accessibilityLabel={join(
          g.name,
          h.label,
          freshness(h, t),
          !choose && (isOpen ? t('收起', 'Collapse') : t('展开', 'Expand')),
        )}
        onPress={choose ? add : toggle}
        chevron={choose}
        right={
          !choose ? (
            isOpen ? (
              <ChevronDown color={c.muted} strokeWidth={1.75} size={16} />
            ) : (
              <ChevronRight color={c.muted} strokeWidth={1.75} size={16} />
            )
          ) : undefined
        }
        secondary={
          !choose ? (
            <IconButton
              label={t('新建对话', 'New conversation') + ' · ' + g.name}
              icon={Plus}
              color={c.secondary}
              onPress={add}
            />
          ) : undefined
        }
      />
    )
  }

  return (
    <>
      <Header
        title={choose ? t('选择项目或集', 'Choose project or set') : t('项目', 'Projects')}
        subtitle={choose ? undefined : summary || undefined}
        onBack={choose ? back : undefined}
        right={
          <View style={[styles.row, { gap: 6 }]}>
            {!choose && !compact && (
              <FilterPill
                icon={MessagesSquare}
                chevron={false}
                label={t('分诊', 'Triage')}
                onPress={() => tab('Home')}
              />
            )}
            {!choose && (!!hosts.length || active) && (
              <FilterPill
                icon={SlidersHorizontal}
                label={summary || t('筛选', 'Filter')}
                active={active}
                onPress={() => {
                  Keyboard.dismiss()
                  pick(true)
                }}
              />
            )}
            <SearchToggle value={search} change={changeSearch} />
          </View>
        }
      />
      {searching && (
        <SearchBar
          autoFocus={!fromLink}
          placeholder={
            !index
              ? t('搜索对话或消息', 'Find a chat or message')
              : index === 1
                ? choose
                  ? t('搜索项目', 'Find a project')
                  : t('搜索项目或对话', 'Find a project or chat')
                : choose
                  ? t('搜索集', 'Find a set')
                  : t('搜索集或对话', 'Find a set or chat')
          }
          value={search}
          onChange={changeSearch}
        />
      )}
      <Segments
        items={[...(!choose ? [t('最近', 'Recent')] : []), t('项目', 'Projects'), t('集', 'Sets')]}
        index={index - Number(choose)}
        onChange={(i) => {
          const next = i + Number(choose)
          if (next === 0 || next === 1 || next === 2) select(next)
        }}
      />
      <DirectoryList
        reselectTab={choose ? undefined : 'Workspace'}
        section={index}
        filter={active || query ? JSON.stringify([hostId, status, query]) : ''}
        refreshControl={refresh}
        data={data}
        renderItem={render}
        keyExtractor={(e) => e.key}
        ListFooterComponent={
          !choose && earlier.length ? (
            <View style={{ paddingHorizontal: 20, paddingVertical: 8 }}>
              <Button
                label={t('加载更早对话', 'Load older conversations')}
                variant="plain"
                busy={busy}
                onPress={() => run(() => Promise.all(earlier.map((h) => mobile.loadAll(h.key))))}
              />
            </View>
          ) : undefined
        }
        ListEmptyComponent={
          <Empty
            icon={active || query ? Search : index === 1 ? Folder : index === 2 ? Layers : MessagesSquare}
            title={
              unavailable
                ? t('原电脑已不可用', 'Computer unavailable')
                : active || query
                  ? t('没有匹配结果', 'No matches')
                  : !hosts.length
                    ? t('尚未连接电脑', 'No computers yet')
                    : !index
                      ? t('暂无最近对话', 'No recent conversations')
                      : index === 1
                        ? t('暂无项目', 'No projects yet')
                        : t('暂无集', 'No sets yet')
            }
            body={
              unavailable
                ? t('重置筛选或在设置中重新连接。', 'Reset filters or reconnect in Settings.')
                : active || query
                  ? t('试试更短的关键词，或换个分类。', 'Try fewer words or a different view.')
                  : noHosts
                    ? undefined
                    : !index
                      ? t('选择项目或集，开始第一段对话。', 'Start a conversation in a project or set.')
                      : index === 1
                        ? t(
                            '在电脑上添加项目，然后下拉刷新。',
                            'Add a project on your computer, then pull to refresh.',
                          )
                        : t(
                            '在电脑上创建集，然后下拉刷新。',
                            'Create a set on your computer, then pull to refresh.',
                          )
            }
          >
            {!!query || active ? (
              <>
                {!!query && (
                  <Button
                    variant="plain"
                    label={t('清空搜索', 'Clear search')}
                    onPress={() => changeSearch('')}
                  />
                )}
                {active && (
                  <Button
                    variant="secondary"
                    label={t('重置筛选', 'Reset filters')}
                    onPress={() => apply({ status: 'all' })}
                  />
                )}
              </>
            ) : noHosts ? (
              <Button label={t('到首页连接', 'Connect from Home')} onPress={() => tab('Home')} />
            ) : !index ? (
              <Button icon={Folder} label={t('打开项目', 'Open projects')} onPress={() => select(1)} />
            ) : null}
          </Empty>
        }
      />
      {picking && (
        <WorkspaceFilters
          filter={{ index, query: search?.trim() || '', ...facets }}
          hosts={hosts}
          apply={apply}
          close={() => pick(false)}
        />
      )}
    </>
  )
}

export function NewConversation({
  host: h,
  projectId,
  setId,
}: {
  host: Host
  projectId?: string
  setId?: string
}) {
  const flow = useFlow()
  const { t, c, notice } = useKit()
  const group = projectId ? h.projects.find((g) => g.id === projectId) : h.sets.find((g) => g.id === setId)
  const [pathOpen, showPath] = useState(false)
  const path = group?.workspaceRoot
  const shortPath =
    path && path.length > 42 ? '…/' + path.split(/[\\/]/).filter(Boolean).slice(-2).join('/') : path
  const id = 'new:' + JSON.stringify([projectId, setId])
  const [userAgent, select] = useState<string>()
  const [choice, choose] = useState<Agent['models'][number]>()
  const [picker, show] = useState<'agent' | 'model'>()
  const { run, busy } = useAction()
  const [error, fail] = useState('')
  const list = useLoad(() => mobile.agents(h.key, projectId), [h.key, projectId], h.status === 'online')
  const agent = userAgent
    ? list.data?.find((a) => a.id === userAgent)
    : list.data?.find((a) => !a.unavailable)
  const model = conversationModel(agent, choice)
  const staleModel = !!choice && !model
  const { text, edit } = useDraft(h, id)
  const latest = h.deliveries
    .slice()
    .reverse()
    .find((d) => d.command === 'chat_create_conversation' && d.originId === id)
  const needsLookup = latest?.state === 'unknown' || latest?.state === 'sending'
  const [dismissed, dismiss] = useState('')
  const recovered =
    latest?.state === 'accepted' &&
    latest.id !== dismissed &&
    !busy &&
    !!text.trim() &&
    !h.deliveries.some((d) => d.command === 'chat_send_message' && d.conversationId === latest.conversationId)
      ? latest
      : undefined
  const review = () =>
    run(async () => {
      if (!recovered) return
      const conversationId = recovered.conversationId
      if (!(await moveFirstMessage(mobile, h, id, conversationId, text)))
        notice(t('草稿有变化，请核对原对话。', 'Drafts changed. Review the original conversation.'))
      flow.replace({ name: 'chat', hostId: h.key, conversationId })
    })
  const ready = h.writable && !!group && !list.busy && !list.failure && !staleModel && !!text.trim()
  function submit() {
    if (!ready || !agent || agent.unavailable || needsLookup || recovered) return
    run(async () => {
      fail('')
      const conversationId = await mobile.create(h.key, {
        projectId,
        setId,
        agentId: agent.id,
        model: model?.id,
        providerId: model?.providerId,
      })
      const moved = await moveFirstMessage(mobile, h, id, conversationId, text)
      if (flow.isVisible()) flow.replace({ name: 'chat', hostId: h.key, conversationId })
      if (!moved) {
        notice(
          t(
            '对话已创建。草稿有变化，请核对后手动发送。',
            'Conversation created. Drafts changed. Review before sending.',
          ),
        )
        return
      }
      try {
        await mobile.send(h.key, conversationId, text)
      } catch {
        notice(
          t(
            '已创建对话，请在原对话核对发送状态。',
            'Conversation created. Check delivery in that conversation.',
          ),
        )
      }
    }, fail)
  }

  const loadingAgents = list.busy && !list.data
  const providerLabel = formatProvider(model?.providerId, agent?.name)

  return (
    <>
      <Header
        title={t('新建对话', 'New conversation')}
        subtitle={h.label}
        onBack={flow.back}
        right={<HostAction host={h} />}
      />
      <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={{ paddingBottom: 24 }}>
        <Row
          title={group?.name || t('分组已不可用', 'Group unavailable')}
          leading={
            <ProjectBadge
              name={group?.name || 'K'}
              size={24}
              round={!!setId}
              icon={setId ? Layers : undefined}
            />
          }
          subtitle={join(pathOpen ? path : shortPath, freshness(h, t))}
          full
          right={
            shortPath !== path ? (
              pathOpen ? (
                <ChevronDown color={c.muted} strokeWidth={1.75} size={16} />
              ) : (
                <ChevronRight color={c.muted} strokeWidth={1.75} size={16} />
              )
            ) : undefined
          }
          onPress={shortPath === path ? undefined : () => showPath(!pathOpen)}
        />
        <Section title={t('执行配置', 'Run settings')} />
        {!!list.failure && <Loading state={list} />}
        <Row
          icon={BotGlyph}
          title={t('代理', 'Agent')}
          subtitle={
            loadingAgents
              ? t('正在读取可用代理…', 'Loading available agents…')
              : agent
                ? join(agent.name, agent.unavailable)
                : userAgent
                  ? t('原代理已不可用，请重新选择', 'Agent unavailable. Choose again.')
                  : t('没有可用代理', 'No agents available')
          }
          disabled={busy || loadingAgents || !list.data}
          onPress={list.data ? () => show('agent') : undefined}
        />
        <Row
          icon={Cpu}
          title={t('模型', 'Model')}
          subtitle={
            loadingAgents
              ? t('沿用代理配置', 'Use agent configuration')
              : staleModel
                ? t('原模型已不可用，请重新选择', 'Model unavailable. Choose again.')
                : h.full &&
                    h.capabilities.mobileCatalog !== true &&
                    (agent?.id === 'builtin' || agent?.id === 'chat')
                  ? t(
                      '沿用电脑配置，更新电脑端后可选模型',
                      'Using Host settings. Update the Host to choose a model.',
                    )
                  : join(model?.name || t('沿用代理配置', 'Use agent configuration'), providerLabel)
          }
          disabled={busy || loadingAgents}
          onPress={agent && (agent.models.length || staleModel) ? () => show('model') : undefined}
        />
        <View style={styles.pad}>
          <Field
            label={t('第一条消息', 'First message')}
            placeholder={t('描述要完成的工作…', 'Describe the work…')}
            multiline
            value={text}
            editable={!busy}
            style={{ minHeight: 120, maxHeight: 224, textAlignVertical: 'top' }}
            onChangeText={edit}
          />
          {!!error && <Txt style={{ color: c.danger }}>{error}</Txt>}
          {!h.writable && (
            <Txt kind="meta">
              {t(
                '当前只能保留草稿，连接并取得写入权限后再发送。',
                'Draft only. Reconnect with write access to send.',
              )}
            </Txt>
          )}
          {needsLookup ? (
            <Button
              variant="secondary"
              label={t('创建结果待确认，核对原回执', 'Check the original creation receipt')}
              disabled={!h.writable}
              busy={busy}
              onPress={() => run(() => mobile.reconcile(h.key))}
            />
          ) : recovered ? (
            <>
              <Txt>
                {t(
                  '已找到创建记录。先查看代理、模型和对话，草稿不会自动发送。',
                  'Creation receipt found. Review the agent, model and conversation before sending.',
                )}
              </Txt>
              <Button label={t('核对原对话', 'Review existing conversation')} onPress={review} />
              <Button
                variant="plain"
                label={t('另建对话', 'Start a separate conversation')}
                onPress={() => dismiss(recovered.id)}
              />
            </>
          ) : (
            <Button
              label={t('创建并发送', 'Create and send')}
              icon={Send}
              busy={busy}
              disabled={!ready || !agent || !!agent.unavailable}
              onPress={submit}
            />
          )}
        </View>
      </ScrollView>
      {picker && (
        <Sheet
          title={picker === 'agent' ? t('选择代理', 'Choose agent') : t('选择模型', 'Choose model')}
          close={() => show(undefined)}
        >
          {picker === 'model' && staleModel && !agent?.models.length && (
            <Row
              title={t('沿用代理配置', 'Use agent configuration')}
              onPress={() => {
                choose(undefined)
                show(undefined)
              }}
            />
          )}
          {picker === 'agent'
            ? list.data?.map((a) => (
                <Row
                  key={a.id}
                  title={a.name}
                  subtitle={a.unavailable}
                  disabled={!!a.unavailable}
                  chevron={false}
                  titleLines={2}
                  selected={a.id === agent?.id}
                  right={a.id === agent?.id && <Check color={c.accent} size={20} />}
                  onPress={() => {
                    select(a.id)
                    choose(undefined)
                    show(undefined)
                  }}
                />
              ))
            : agent && (
                <Models
                  models={agent.models}
                  selected={model}
                  agentName={agent.name}
                  onSelect={(m) => {
                    select(agent.id)
                    choose(m)
                    show(undefined)
                  }}
                />
              )}
        </Sheet>
      )}
    </>
  )
}

type Model = Agent['models'][number]

function Models({
  models,
  selected,
  agentName,
  onSelect,
}: {
  models: Model[]
  selected?: Model
  agentName?: string
  onSelect: (m: Model) => void
}) {
  const { c, t, feedback } = useKit()
  const [search, set] = useState('')
  const [limit, more] = useState(24)
  const query = useDeferredValue(search)
  const items = useMemo(() => {
    const terms = searchTerms(query)
    return terms.length ? models.filter((m) => matchesTerms(terms, m.name, m.id, m.providerId)) : models
  }, [query, models])
  return (
    <>
      {(models.length > 8 || !!search) && (
        <View style={{ paddingTop: 12 }}>
          <SearchBar
            placeholder={t('搜索模型或提供商', 'Find a model or provider')}
            value={search}
            onChange={(value) => {
              set(value)
              more(24)
            }}
          />
        </View>
      )}
      {items.slice(0, limit).map((m) => (
        <Row
          key={JSON.stringify([m.providerId, m.id])}
          title={m.name}
          titleLines={2}
          chevron={false}
          subtitle={formatProvider(m.providerId, agentName)}
          disabled={query !== search}
          selected={m === selected}
          right={m === selected && <Check color={c.accent} size={20} />}
          onPress={() => {
            if (m !== selected) feedback('select')
            onSelect(m)
          }}
        />
      ))}
      {items.length > limit && (
        <View style={{ paddingHorizontal: 20, paddingVertical: 6 }}>
          <Button label={t('更多模型', 'More models')} variant="plain" onPress={() => more(limit + 24)} />
        </View>
      )}
      {!!query && !items.length && (
        <Empty icon={Search} title={t('没有匹配结果', 'No matches')}>
          <Button variant="plain" label={t('清空搜索', 'Clear search')} onPress={() => set('')} />
        </Empty>
      )}
    </>
  )
}
