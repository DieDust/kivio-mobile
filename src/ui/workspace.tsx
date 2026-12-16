import { useCallback, useContext, useDeferredValue, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import { Animated, Keyboard, Platform, ScrollView, StyleSheet, TextInput, View, useWindowDimensions } from 'react-native'
import { useFocusEffect } from '@react-navigation/native'
import {
  ArrowUp,
  Check,
  ChevronDown,
  ChevronRight,
  Folder,
  Layers,
  MessagesSquare,
  Mic,
  Plus,
  Search,
  SlidersHorizontal,
  Square,
} from 'lucide-react-native'
import { routesOf } from '../core/devices'
import { mobile, type Agent, type Group, type Host, type Thread } from '../core'
import { stage } from '../stage'
import { cancelDictation, dictation, observeShortcut } from '../system'
import { TopSyncBar } from './chatLoading'
import { BotGlyph } from './glyphs'
import { FocusablePressable as Pressable } from './gestures'
import {
  Avatar,
  Button,
  DelayedSpinner,
  Empty,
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
  SurfaceCard,
  Txt,
  animateLayout,
  styles,
  touch,
  useKit,
  useReadingExtraPad,
  useScalePress,
} from './kit'
import {
  HostAction,
  Loading,
  RunStatus,
  freshness,
  join,
  machine,
  source,
  stamp,
  useAction,
  useDirectory,
  useFlow,
  useLoad,
} from './flow'
import { useDraft } from './draft'
import { getComposeMemory, saveComposeRun, saveComposeTarget, subscribeComposeMemory } from './composeMemory'
import {
  composeScopeKey,
  conversationModel,
  formatComposerModelLabel,
  moveFirstMessage,
  resolveDefaultRun,
} from './newConversation'
import { showingChat } from './routes'
import { pendingByConversation, rows, threadPreview, type WorkRow } from './catalog'
import { DirectoryList } from './directoryList'
import { needsAuth } from './feed'
import { matchesTerms, searchTerms, type WorkspaceFilter } from './filters'
import { statusNames, WorkspaceFilters, type Facets } from './workspaceFilter'
import { BotFace, resolveEntryBot, useRefresh } from './home'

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
  const bot = x.botId ? resolveEntryBot(h, { thread: x }) : undefined
  const fadedLead = !working && !attention && !x.unread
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
            bot ? (
              <View style={{ opacity: fadedLead ? 0.52 : 1 }}>
                <BotFace bot={bot} size={24} />
              </View>
            ) : x.botId ? (
              <View style={{ opacity: fadedLead ? 0.52 : 1 }}>
                <Avatar id={x.botId} size={24} />
              </View>
            ) : (
              <ProjectBadge
                name={owner || title}
                size={22}
                faded={fadedLead}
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
  const [index, select] = useState<WorkspaceFilter['index']>(choose ? 1 : (filter?.index ?? 1))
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
                label={t('对话', 'Chats')}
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
      <TopSyncBar inline visible={hosts.some((h) => h.status === 'connecting')} />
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

function shortWorkspacePath(path?: string) {
  if (!path) return undefined
  return path.length > 42 ? '…/' + path.split(/[\\/]/).filter(Boolean).slice(-2).join('/') : path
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
  const { hosts } = useDirectory()
  const { t, c, dark, feedback, reduceMotion, notice } = useKit()
  const { height, width, fontScale } = useWindowDimensions()
  const extraPad = useReadingExtraPad()
  const [viewport, setViewport] = useState(height)
  const [focused, setFocused] = useState(false)
  const [recording, setRecording] = useState(false)
  const listening = useRef(false)
  const dictationSeq = useRef(0)
  const group = projectId ? h.projects.find((g) => g.id === projectId) : h.sets.find((g) => g.id === setId)
  const [pathOpen, showPath] = useState(false)
  const path = group?.workspaceRoot
  const shortPath = shortWorkspacePath(path)
  const id = 'new:' + JSON.stringify([projectId, setId])
  const [userAgent, select] = useState<string>()
  const [choice, choose] = useState<Agent['models'][number]>()
  const [picker, show] = useState<'run' | 'project'>()
  const { run, busy } = useAction()
  const [error, fail] = useState('')
  const list = useLoad(() => mobile.agents(h.key, projectId), [h.key, projectId], h.status === 'online')

  // Remember the active project/set so tapping the Compose FAB returns here in one tap.
  useEffect(() => {
    if (!group) return
    saveComposeTarget({
      hostId: h.key,
      environmentId: h.environmentId,
      ...(projectId ? { projectId } : setId ? { setId } : {}),
    })
  }, [h.key, h.environmentId, projectId, setId, group])

  // Reset per-screen explicit overrides when switching host/project/set so saved defaults apply cleanly.
  useEffect(() => {
    select(undefined)
    choose(undefined)
    showPath(false)
    fail('')
  }, [h.key, projectId, setId])

  useFocusEffect(
    useCallback(() => {
      return () => {
        if (!listening.current) return
        ++dictationSeq.current
        listening.current = false
        setRecording(false)
        void cancelDictation().catch(() => {})
      }
    }, []),
  )

  const composeMemory = useSyncExternalStore(subscribeComposeMemory, getComposeMemory)
  const savedRun = useMemo(() => {
    const scope = composeScopeKey(h.environmentId, projectId, setId)
    return composeMemory.byScope?.[scope] || composeMemory.lastRun
  }, [composeMemory, h.environmentId, projectId, setId])
  const resolvedDefault = useMemo(() => resolveDefaultRun(list.data, savedRun), [list.data, savedRun])
  const agent = userAgent ? list.data?.find((a) => a.id === userAgent) : resolvedDefault.agent
  const model = userAgent || choice ? conversationModel(agent, choice) : resolvedDefault.model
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
  const canSend = ready && !!agent && !agent.unavailable && !needsLookup && !recovered && !recording

  const slotPop = useRef(new Animated.Value(1)).current
  const prevCanSend = useRef(canSend)
  useEffect(() => {
    if (prevCanSend.current !== canSend && !reduceMotion) {
      slotPop.setValue(0.76)
      Animated.spring(slotPop, {
        toValue: 1,
        damping: 15,
        stiffness: 420,
        mass: 0.55,
        useNativeDriver: true,
        isInteraction: false,
      }).start()
    }
    prevCanSend.current = canSend
  }, [canSend, reduceMotion, slotPop])

  const projectSpring = useScalePress(reduceMotion, 0.96)
  const modelSpring = useScalePress(reduceMotion, 0.96)

  async function speak() {
    const turn = ++dictationSeq.current
    if (listening.current) {
      listening.current = false
      setRecording(false)
      await cancelDictation().catch(() => {})
      return
    }
    listening.current = true
    setRecording(true)
    fail('')
    try {
      const speech = await dictation()
      if (dictationSeq.current !== turn || !speech.trim()) return
      const current = routesOf(mobile.snapshot()).find((x) => x.key === h.key)
      if (current) await mobile.draft(h.key, id, [current.drafts[id], speech].filter(Boolean).join(' '))
    } catch {
      if (dictationSeq.current === turn)
        fail(
          t(
            '无法使用本地语音识别，请检查权限和离线语音包，或继续打字。',
            'On-device dictation unavailable. Check permissions and offline language support, or type.',
          ),
        )
    } finally {
      if (dictationSeq.current === turn) {
        listening.current = false
        setRecording(false)
      }
    }
  }

  function submit() {
    if (!canSend || !agent) return
    feedback('confirm')
    run(async () => {
      fail('')
      saveComposeRun(h.environmentId, projectId, setId, {
        agentId: agent.id,
        modelId: model?.id,
        providerId: model?.providerId,
      })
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

  const submitRef = useRef(submit)
  submitRef.current = submit
  useEffect(() => {
    if (!focused) return
    return observeShortcut('submit', () => submitRef.current())
  }, [focused])

  const loadingAgents = list.busy && !list.data
  const hasRunIssue = !loadingAgents && (staleModel || !agent || !!agent.unavailable)
  const modelPillLabel = loadingAgents
    ? t('读取代理…', 'Loading…')
    : staleModel
      ? t('重选模型', 'Choose model')
      : !agent
        ? t('选择代理', 'Choose agent')
        : formatComposerModelLabel(agent.name, model?.name) || agent.name

  const shortViewport = viewport > 0 && viewport < 360
  const tight = viewport < 4 * touch
  const compact = width < 360 || fontScale > 1.2
  const MachineIcon = machine(h)
  const statusDotColor =
    h.status === 'online' ? c.success : h.status === 'connecting' ? c.warning : c.danger

  return (
    <>
      <Header
        title={t('新建对话', 'New thread')}
        subtitle={freshness(h, t) || undefined}
        onBack={flow.back}
        right={<HostAction host={h} />}
      />
      <View style={{ flex: 1 }} onLayout={(e) => setViewport(e.nativeEvent.layout.height)}>
        <ScrollView
          style={{ flex: 1 }}
          keyboardShouldPersistTaps="handled"
          keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
          contentInsetAdjustmentBehavior="never"
          automaticallyAdjustKeyboardInsets={false}
          showsVerticalScrollIndicator={false}
          contentContainerStyle={{
            flexGrow: 1,
            justifyContent: shortViewport ? 'flex-end' : 'center',
            paddingHorizontal: 24 + extraPad,
            paddingVertical: shortViewport ? 8 : 20,
            gap: 12,
          }}
        >
          {!shortViewport && (
            <View style={{ alignItems: 'center', width: '100%' }}>
              <View style={{ marginBottom: 14 }}>
                <ProjectBadge
                  name={group?.name || 'K'}
                  size={42}
                  round={!!setId}
                  icon={setId ? Layers : undefined}
                />
              </View>
              <View
                style={{
                  flexDirection: 'row',
                  flexWrap: 'wrap',
                  justifyContent: 'center',
                  alignItems: 'center',
                  rowGap: 6,
                  columnGap: 6,
                  maxWidth: 340,
                }}
              >
                <Txt
                  kind="headline"
                  style={{ fontSize: 22, lineHeight: 30, textAlign: 'center', letterSpacing: -0.4 }}
                >
                  {t('要在', setId ? 'Work on' : 'What should we build in')}
                </Txt>
                <Animated.View style={{ transform: [{ scale: projectSpring.scale }] }}>
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={
                      t('切换项目或集', 'Switch project or set') + (group ? ' · ' + group.name : '')
                    }
                    onPressIn={projectSpring.onPressIn}
                    onPressOut={projectSpring.onPressOut}
                    onPress={() => {
                      feedback('select')
                      Keyboard.dismiss()
                      show('project')
                    }}
                    style={({ pressed }) => ({
                      flexDirection: 'row',
                      alignItems: 'center',
                      gap: 4,
                      paddingHorizontal: 10,
                      paddingVertical: 3,
                      borderRadius: 11,
                      borderCurve: 'continuous',
                      backgroundColor: pressed ? c.hover : c.surface,
                      borderWidth: StyleSheet.hairlineWidth,
                      borderColor: group ? c.border : c.danger,
                      maxWidth: Math.min(260, width - 84),
                    })}
                  >
                    <Txt
                      kind="headline"
                      numberOfLines={1}
                      style={{
                        fontSize: 20,
                        lineHeight: 27,
                        color: group ? c.text : c.danger,
                        flexShrink: 1,
                      }}
                    >
                      {group?.name || t('选择项目', 'Choose project')}
                    </Txt>
                    <ChevronDown size={15} strokeWidth={2} color={c.muted} />
                  </Pressable>
                </Animated.View>
                <Txt
                  kind="headline"
                  style={{ fontSize: 22, lineHeight: 30, textAlign: 'center', letterSpacing: -0.4 }}
                >
                  {t(setId ? '集中做什么？' : '里做什么？', '?')}
                </Txt>
              </View>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={join(h.label, freshness(h, t) || t('已连接', 'Connected'))}
                onPress={() => {
                  feedback('select')
                  Keyboard.dismiss()
                  if (hosts.length > 1) show('project')
                  else flow.open({ name: 'device', hostId: h.key })
                }}
                style={({ pressed }) => [
                  styles.row,
                  {
                    marginTop: 14,
                    gap: 6,
                    paddingHorizontal: 12,
                    paddingVertical: 6,
                    borderRadius: 999,
                    borderCurve: 'continuous',
                    backgroundColor: pressed ? c.hover : c.surface,
                    borderWidth: StyleSheet.hairlineWidth,
                    borderColor: c.border,
                    maxWidth: '88%',
                  },
                ]}
              >
                <View
                  style={{
                    width: 7,
                    height: 7,
                    borderRadius: 3.5,
                    backgroundColor: statusDotColor,
                  }}
                />
                <MachineIcon size={13} strokeWidth={1.85} color={c.secondary} />
                <Txt
                  kind="meta"
                  numberOfLines={1}
                  style={{ color: c.secondary, fontWeight: '500', flexShrink: 1 }}
                >
                  {h.label}
                </Txt>
                {hosts.length > 1 && <ChevronDown size={13} strokeWidth={1.85} color={c.muted} />}
              </Pressable>
              {!!shortPath && (
                <Pressable
                  accessibilityRole={shortPath === path ? undefined : 'button'}
                  disabled={shortPath === path}
                  onPress={() => {
                    feedback('select')
                    showPath((v) => !v)
                  }}
                  style={({ pressed }) => ({
                    marginTop: 8,
                    paddingHorizontal: 10,
                    paddingVertical: 2,
                    opacity: pressed ? 0.65 : 1,
                    maxWidth: '92%',
                  })}
                >
                  <Txt
                    kind="meta"
                    numberOfLines={pathOpen ? 3 : 1}
                    ellipsizeMode="middle"
                    style={{ textAlign: 'center', fontSize: 11.5, color: c.muted }}
                  >
                    {pathOpen ? path : shortPath}
                  </Txt>
                </Pressable>
              )}
            </View>
          )}
          {!!list.failure && <Loading state={list} />}
          {needsLookup && (
            <SurfaceCard style={{ padding: 14, gap: 10 }}>
              <Txt kind="label">
                {t('上次创建结果待确认，请先核对回执。', 'Previous creation is pending confirmation.')}
              </Txt>
              <Button
                variant="secondary"
                label={t('核对原回执', 'Check creation receipt')}
                disabled={!h.writable}
                busy={busy}
                onPress={() => run(() => mobile.reconcile(h.key))}
              />
            </SurfaceCard>
          )}
          {!needsLookup && recovered && (
            <SurfaceCard style={{ padding: 14, gap: 10 }}>
              <Txt kind="body" style={{ fontSize: 14, lineHeight: 20 }}>
                {t(
                  '已找到创建记录。先查看代理、模型和对话，草稿不会自动发送。',
                  'Creation receipt found. Review the agent, model and conversation before sending.',
                )}
              </Txt>
              <View style={[styles.wrap, { gap: 8 }]}>
                <Button label={t('核对原对话', 'Review conversation')} onPress={review} />
                <Button
                  variant="plain"
                  label={t('另建对话', 'Start separate')}
                  onPress={() => dismiss(recovered.id)}
                />
              </View>
            </SurfaceCard>
          )}
        </ScrollView>

        {/* Adaptive draft context chips right above composer when keyboard hides the Hero */}
        {shortViewport && (
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{
              paddingHorizontal: 16 + extraPad,
              paddingBottom: 6,
              gap: 8,
              alignItems: 'center',
            }}
          >
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t('切换项目或集', 'Switch project or set')}
              onPress={() => {
                feedback('select')
                Keyboard.dismiss()
                show('project')
              }}
              style={({ pressed }) => [
                styles.row,
                {
                  gap: 6,
                  minHeight: 32,
                  paddingHorizontal: 10,
                  paddingVertical: 5,
                  borderRadius: 999,
                  borderCurve: 'continuous',
                  backgroundColor: pressed ? c.hover : c.surface,
                  borderWidth: StyleSheet.hairlineWidth,
                  borderColor: group ? c.border : c.danger,
                  maxWidth: 220,
                },
              ]}
            >
              <ProjectBadge
                name={group?.name || 'K'}
                size={16}
                round={!!setId}
                icon={setId ? Layers : undefined}
              />
              <Txt
                kind="meta"
                numberOfLines={1}
                style={{ color: group ? c.text : c.danger, fontWeight: '500', flexShrink: 1 }}
              >
                {group?.name || t('选择项目', 'Choose project')}
              </Txt>
              <ChevronDown size={12} strokeWidth={2} color={c.muted} />
            </Pressable>
            {(hosts.length > 1 || h.status !== 'online') && (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={h.label}
                onPress={() => {
                  feedback('select')
                  Keyboard.dismiss()
                  if (hosts.length > 1) show('project')
                  else flow.open({ name: 'device', hostId: h.key })
                }}
                style={({ pressed }) => [
                  styles.row,
                  {
                    gap: 5,
                    minHeight: 32,
                    paddingHorizontal: 10,
                    paddingVertical: 5,
                    borderRadius: 999,
                    borderCurve: 'continuous',
                    backgroundColor: pressed ? c.hover : c.surface,
                    borderWidth: StyleSheet.hairlineWidth,
                    borderColor: c.border,
                  },
                ]}
              >
                <View
                  style={{ width: 6, height: 6, borderRadius: 3, backgroundColor: statusDotColor }}
                />
                <MachineIcon size={12} strokeWidth={1.85} color={c.secondary} />
                <Txt kind="meta" numberOfLines={1} style={{ color: c.secondary, fontWeight: '500' }}>
                  {h.label}
                </Txt>
              </Pressable>
            )}
          </ScrollView>
        )}

        {/* Bottom Composer Surface — same tactile capsule language as active Conversation */}
        <View
          style={{
            paddingHorizontal: 16 + extraPad,
            paddingTop: 2,
            paddingBottom: tight ? 4 : 12,
            gap: 6,
            backgroundImage: `linear-gradient(180deg, ${c.bgZero} 0%, ${c.bg} 55%)`,
          }}
        >
          {!!error && (
            <Txt kind="meta" accessibilityRole="alert" style={{ color: c.danger, paddingHorizontal: 6 }}>
              {error}
            </Txt>
          )}
          {!h.writable && (
            <Txt kind="meta" style={{ paddingHorizontal: 6 }}>
              {t(
                '当前只能保留草稿，连接并取得写入权限后再发送。',
                'Draft only. Reconnect with write access to send.',
              )}
            </Txt>
          )}
          {recording && (
            <Txt kind="meta" style={{ paddingHorizontal: 6, color: c.danger }}>
              {t('本机听写中，点方块取消', 'Dictating on device. Tap stop to cancel.')}
            </Txt>
          )}
          <View
            style={{
              borderWidth: 1,
              borderColor: focused ? c.accent : c.border,
              borderRadius: 24,
              borderCurve: 'continuous',
              backgroundColor: c.card,
              boxShadow: focused
                ? `0 0 0 3px ${c.soft}, 0 8px 24px -14px ${c.shadowStrong}`
                : `0 1px 2px ${c.shadow}, 0 8px 22px -14px ${c.shadowStrong}`,
              paddingHorizontal: 6,
              paddingTop: 6,
              paddingBottom: 4,
            }}
          >
            <TextInput
              autoComplete="off"
              importantForAutofill="no"
              multiline
              submitBehavior="newline"
              textBreakStrategy="simple"
              textAlignVertical="top"
              accessibilityLabel={t('第一条消息', 'First message')}
              placeholder={
                compact
                  ? t('描述要完成的工作…', 'What to build…')
                  : t('描述要完成的工作…', 'Describe what you want to work on…')
              }
              placeholderTextColor={c.muted}
              cursorColor={c.accent}
              selectionColor={c.accent}
              keyboardAppearance={dark ? 'dark' : 'light'}
              value={text}
              editable={!busy}
              onFocus={() => setFocused(true)}
              onBlur={() => setFocused(false)}
              onChangeText={(v) => {
                edit(v)
                if (error) fail('')
              }}
              style={[
                styles.body,
                {
                  minHeight: 44,
                  maxHeight: Math.max(88, Math.min(180, viewport * 0.36)),
                  paddingHorizontal: 12,
                  paddingTop: 8,
                  paddingBottom: 6,
                  color: c.text,
                },
              ]}
            />
            <View
              style={[
                styles.row,
                {
                  justifyContent: 'space-between',
                  paddingStart: 4,
                  paddingEnd: 0,
                  gap: 6,
                },
              ]}
            >
              <Animated.View style={{ flexShrink: 1, transform: [{ scale: modelSpring.scale }] }}>
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={
                    t('代理与模型', 'Agent and model') + ' · ' + modelPillLabel
                  }
                  disabled={busy || loadingAgents || !list.data}
                  onPressIn={modelSpring.onPressIn}
                  onPressOut={modelSpring.onPressOut}
                  onPress={() => {
                    feedback('select')
                    Keyboard.dismiss()
                    show('run')
                  }}
                  style={({ pressed }) => [
                    styles.row,
                    {
                      minHeight: 36,
                      paddingHorizontal: 11,
                      paddingVertical: 6,
                      gap: 6,
                      borderRadius: 999,
                      borderCurve: 'continuous',
                      backgroundColor: hasRunIssue
                        ? c.dangerSoft
                        : pressed
                          ? c.hover
                          : c.surface,
                      borderWidth: StyleSheet.hairlineWidth,
                      borderColor: hasRunIssue ? c.danger : c.border,
                      opacity: busy ? 0.6 : 1,
                    },
                  ]}
                >
                  {loadingAgents ? (
                    <DelayedSpinner size="small" color={c.accent} />
                  ) : (
                    <BotGlyph
                      size={14}
                      strokeWidth={1.85}
                      color={hasRunIssue ? c.danger : c.secondary}
                    />
                  )}
                  <Txt
                    kind="meta"
                    numberOfLines={1}
                    style={{
                      fontSize: 13,
                      lineHeight: 17,
                      fontWeight: '500',
                      color: hasRunIssue ? c.danger : c.text,
                      flexShrink: 1,
                    }}
                  >
                    {modelPillLabel}
                  </Txt>
                  {!loadingAgents && (
                    <ChevronDown
                      size={13}
                      strokeWidth={1.85}
                      color={hasRunIssue ? c.danger : c.muted}
                    />
                  )}
                </Pressable>
              </Animated.View>

              <View style={[styles.row, { gap: 0 }]}>
                {stage >= 2 && (
                  <IconButton
                    label={
                      recording ? t('取消听写', 'Cancel dictation') : t('本机听写', 'On-device dictation')
                    }
                    icon={recording ? Square : Mic}
                    size={19}
                    color={recording ? c.danger : c.secondary}
                    disabled={busy}
                    onPress={speak}
                  />
                )}
                <Animated.View style={{ transform: [{ scale: slotPop }] }}>
                  <IconButton
                    icon={ArrowUp}
                    size={18}
                    label={t('创建并发送', 'Create and send')}
                    fill={canSend ? c.prominent : c.hover}
                    color={canSend ? c.onProminent : c.muted}
                    disabled={!canSend}
                    busy={busy}
                    onPress={submit}
                  />
                </Animated.View>
              </View>
            </View>
          </View>
        </View>
      </View>

      {picker === 'run' && (
        <Sheet title={t('代理与模型', 'Agent & model')} close={() => show(undefined)}>
          {!!list.data?.length && (
            <>
              <Section title={t('代理', 'Agent')} />
              <ScrollView
                horizontal
                showsHorizontalScrollIndicator={false}
                keyboardShouldPersistTaps="handled"
                contentContainerStyle={{
                  paddingHorizontal: 20,
                  paddingTop: 4,
                  paddingBottom: 10,
                  gap: 8,
                }}
              >
                {list.data.map((a) => {
                  const active = a.id === agent?.id
                  return (
                    <Pressable
                      key={a.id}
                      accessibilityRole="button"
                      accessibilityState={{ selected: active, disabled: !!a.unavailable }}
                      disabled={!!a.unavailable}
                      onPress={() => {
                        feedback('select')
                        select(a.id)
                        choose(undefined)
                        saveComposeRun(h.environmentId, projectId, setId, {
                          agentId: a.id,
                          modelId: a.models[0]?.id,
                          providerId: a.models[0]?.providerId,
                        })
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
                          opacity: a.unavailable ? 0.45 : 1,
                        },
                      ]}
                    >
                      <BotGlyph
                        size={14}
                        strokeWidth={1.85}
                        color={active ? c.accent : c.secondary}
                      />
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
          {!!agent?.unavailable && (
            <Txt kind="meta" style={{ color: c.danger, paddingHorizontal: 20, paddingBottom: 8 }}>
              {agent.unavailable}
            </Txt>
          )}
          <Section title={t('模型', 'Model')} />
          {h.full &&
            h.capabilities.mobileCatalog !== true &&
            (agent?.id === 'builtin' || agent?.id === 'chat') && (
              <Txt kind="meta" style={{ paddingHorizontal: 20, paddingBottom: 8 }}>
                {t(
                  '沿用电脑配置，更新电脑端后可选模型。',
                  'Using Host settings. Update the Host to choose a model.',
                )}
              </Txt>
            )}
          {staleModel && !agent?.models.length && (
            <Row
              title={t('沿用代理配置', 'Use agent configuration')}
              onPress={() => {
                choose(undefined)
                show(undefined)
              }}
            />
          )}
          {agent && agent.models.length > 0 ? (
            <Models
              models={agent.models}
              selected={model}
              agentName={agent.name}
              onSelect={(m) => {
                select(agent.id)
                choose(m)
                saveComposeRun(h.environmentId, projectId, setId, {
                  agentId: agent.id,
                  modelId: m.id,
                  providerId: m.providerId,
                })
                show(undefined)
              }}
            />
          ) : (
            <Row
              title={t('沿用代理默认模型', 'Use agent default model')}
              chevron={false}
              selected
              right={<Check color={c.accent} size={20} />}
              onPress={() => show(undefined)}
            />
          )}
        </Sheet>
      )}

      {picker === 'project' && (
        <ProjectSwitcherSheet
          hosts={hosts}
          currentHostKey={h.key}
          currentProjectId={projectId}
          currentSetId={setId}
          close={() => show(undefined)}
          onSelect={(targetHost, targetGroup, isSet) => {
            show(undefined)
            saveComposeTarget({
              hostId: targetHost.key,
              environmentId: targetHost.environmentId,
              ...(isSet ? { setId: targetGroup.id } : { projectId: targetGroup.id }),
            })
            flow.replace({
              name: 'new',
              hostId: targetHost.key,
              ...(isSet ? { setId: targetGroup.id } : { projectId: targetGroup.id }),
            })
          }}
        />
      )}
    </>
  )
}

function ProjectSwitcherSheet({
  hosts,
  currentHostKey,
  currentProjectId,
  currentSetId,
  close,
  onSelect,
}: {
  hosts: Host[]
  currentHostKey: string
  currentProjectId?: string
  currentSetId?: string
  close: () => void
  onSelect: (host: Host, group: Group, isSet: boolean) => void
}) {
  const { c, t, feedback } = useKit()
  const [search, setSearch] = useState('')
  const query = useDeferredValue(search)
  const usable = useMemo(() => hosts.filter((item) => !needsAuth(item) && item.status !== 'upgrade'), [hosts])
  const multi = usable.length > 1
  const terms = useMemo(() => searchTerms(query), [query])

  const projectItems = useMemo(() => {
    const out: { host: Host; group: Group }[] = []
    for (const item of usable) {
      for (const g of item.projects) {
        if (!terms.length || matchesTerms(terms, g.name, g.workspaceRoot, item.label)) {
          out.push({ host: item, group: g })
        }
      }
    }
    return out
  }, [usable, terms])

  const setItems = useMemo(() => {
    const out: { host: Host; group: Group }[] = []
    for (const item of usable) {
      for (const g of item.sets) {
        if (!terms.length || matchesTerms(terms, g.name, item.label)) {
          out.push({ host: item, group: g })
        }
      }
    }
    return out
  }, [usable, terms])

  const total = projectItems.length + setItems.length

  return (
    <Sheet title={t('切换项目或集', 'Switch project or set')} close={close}>
      {(total > 5 || !!search) && (
        <View style={{ paddingTop: 12 }}>
          <SearchBar
            placeholder={t('搜索项目、集或电脑', 'Find a project, set or computer')}
            value={search}
            onChange={setSearch}
          />
        </View>
      )}
      {!!projectItems.length && (
        <>
          <Section title={t('项目', 'Projects')} />
          {projectItems.map(({ host: item, group: g }) => {
            const active = item.key === currentHostKey && g.id === currentProjectId && !currentSetId
            return (
              <Row
                key={`p:${item.key}:${g.id}`}
                title={g.name}
                titleLines={2}
                leading={<ProjectBadge name={g.name} size={24} />}
                subtitle={join(multi && item.label, shortWorkspacePath(g.workspaceRoot), freshness(item, t))}
                chevron={false}
                selected={active}
                right={active && <Check color={c.accent} size={20} />}
                onPress={() => {
                  feedback('select')
                  onSelect(item, g, false)
                }}
              />
            )
          })}
        </>
      )}
      {!!setItems.length && (
        <>
          <Section title={t('集', 'Sets')} />
          {setItems.map(({ host: item, group: g }) => {
            const active = item.key === currentHostKey && g.id === currentSetId && !currentProjectId
            return (
              <Row
                key={`s:${item.key}:${g.id}`}
                title={g.name}
                titleLines={2}
                leading={<ProjectBadge name={g.name} size={24} round icon={Layers} />}
                subtitle={join(multi && item.label, freshness(item, t))}
                chevron={false}
                selected={active}
                right={active && <Check color={c.accent} size={20} />}
                onPress={() => {
                  feedback('select')
                  onSelect(item, g, true)
                }}
              />
            )
          })}
        </>
      )}
      {!total && (
        <Empty
          icon={query ? Search : Folder}
          title={query ? t('没有匹配结果', 'No matches') : t('暂无可用项目或集', 'No projects or sets yet')}
        >
          {!!query && <Button variant="plain" label={t('清空搜索', 'Clear search')} onPress={() => setSearch('')} />}
        </Empty>
      )}
    </Sheet>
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
