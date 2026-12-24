import { corners } from '../ui/corners'
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useIsFocused } from '@react-navigation/native'
import { usePageBack } from '../ui/usePageBack'
import { useKeyboardOpen, useTypingViewport } from '../ui/keyboardView'
import { phone } from '../../modules/kivio-agent'
import { terminalLayout } from './controls'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import {
  AppState,
  FlatList,
  Image,
  Platform,
  ScrollView,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from 'react-native'
import {
  CheckSquare,
  ChevronDown,
  ChevronRight,
  ChevronUp,
  Copy,
  FileCode,
  FileText,
  Folder,
  FolderOpen,
  MessageSquareQuote,
  RefreshCw,
  Square,
  WrapText,
  X,
} from 'lucide-react-native'
import * as Clipboard from 'expo-clipboard'
import {SourceText,sourceGutter,lineStyle} from './sourceLines'
import { OfflineProjectFile } from '../ui/OfflineProjectFile'
import { mobile, type FileEntry as Entry, type FileLocation, type FileResult } from '../core'
import { FocusablePressable as Pressable } from '../ui/gestures'
import { check, object } from '../core/decode'
import {
  Button,
  Empty,
  Field,
  Header,
  InsideSheet,
  DetailAtRoot,
  IconButton,
  ListPaneWidth,
  Row,
  SearchBar,
  SurfaceCard,
  Txt,
  styles,
  useKit,
  useLayoutMetrics,
} from '../ui/kit'
import { Loading, RunStatus, join, problem, stamp, useAction, useHost, useLoad } from '../ui/flow'
import { ImageLightBox } from '../ui/richMedia'
import {
  canUseDock,
  codeSelection,
  continueFile,
  contextLines,
  filePage,
  parsePatch,
  previewAddress,
  reviewQuote,
  workspaceAccess,
  type ChangeLine,
  type Page,
  type PatchFile,
} from './diff'
import { Terminal } from './terminal'
import { routesOf } from '../core/devices'
import { retryToolHost } from '../ui/quickAccess'
import { stage } from '../stage'

export type Dock = (
  cmd: `dock_${string}` | 'chat_get_turn_diff',
  args?: Record<string, unknown>,
) => Promise<unknown>
type Props = {
  hostId: string
  conversationId: string
  onBack: () => void
  onQuote: (s: string) => void
  initial?: 'files' | 'diff' | 'terminal' | 'output' | 'preview'
  diffId?: string
  initialPath?: string
  initialFolder?: string
}
type FilePosition = { owner: string; folder: string; file: string }
type Panel = { dock: Dock; props: Props; cap: Record<string, unknown>; online: boolean }

function formatBytes(bytes: number) {
  if (!Number.isFinite(bytes) || bytes < 1024) return `${Math.max(0, Math.round(bytes || 0))} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(bytes < 10 * 1024 ? 1 : 0)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

export default function Development(props: Props) {
  const { hostId, conversationId, initial = 'files', onBack } = props
  const { c, t, notice } = useKit()
  const insets = useSafeAreaInsets()
  const keyboard = useKeyboardOpen()
  const typing=useTypingViewport()
  const {fontScale} = useWindowDimensions()
  const inSheet = React.useContext(InsideSheet)
  const splitRoot = React.useContext(DetailAtRoot)
  const focusedTerminal=initial==='terminal' && terminalLayout(typing.usable,fontScale).focus
  const host = useHost(hostId)
  const reconnect = useAction()
  const online = host?.status === 'online'
  const historical = initial === 'diff' && !!props.diffId
  const interactive = initial === 'terminal' || initial === 'preview'
  // Preserve navigation only. File data and watches stay with the socket that verified them.
  const [position, move] = useState<FilePosition>()
  const permitted = !!host?.full && !!host?.writable
  const owner=JSON.stringify([hostId,host?.environmentId,host?.hostKeyId,conversationId])
  const [verified,keep]=useState<{owner:string;workdir:string;cap:Record<string,unknown>}>()
  const state = useLoad(
    () => workspaceAccess(mobile.development, hostId, conversationId),
    // A verified reconnect replaces capabilities, even if React coalesced the offline state.
    [owner, historical, initial, (initial === 'files' || interactive) && host?.capabilities],
    online && !historical && initial !== 'output' && (!interactive || permitted),
  )
  // Keep the *view* while renegotiating a connection, but never trust the
  // previous grant for input. A new peer, root or conversation resets it.
  useEffect(()=>{
    if(initial!=='terminal')return
    if(state.data && !state.busy && !state.failure && online && permitted && canUseDock('terminal',state.data.cap,stage,true))
      keep({owner,...state.data})
    else if(state.failure||verified?.owner!==owner||(online&&!permitted))keep(undefined)
  },[owner,initial,state.data,state.busy,state.failure,online,permitted])
  const previous = initial==='terminal' && verified?.owner===owner && !state.failure ? verified : undefined
  const visible = state.data ?? previous
  const root = visible?.workdir
  const dock = useCallback<Dock>(
    (cmd, args = {}) => mobile.development(hostId, cmd, { ...args, workdir: root, conversationId }),
    [root, hostId, conversationId],
  )
  const panel = { props, online: online && !!state.data && !state.busy && !state.failure, dock, cap: visible?.cap ?? {} }
  const title = {
    files: t('项目文件', 'Project files'),
    diff: props.diffId ? t('本轮改动', 'Turn changes') : t('当前改动', 'Current changes'),
    output: t('工具输出', 'Tool output'),
    terminal: t('交互终端', 'Terminal'),
    preview: t('开发预览', 'Preview'),
  }[initial]
  const [goBack] = useState<ProjectBack>(()=>({}))
  const stepBack = () => goBack.selection?.() || goBack.location?.() || false
  const back = () => {
    if (!stepBack()) onBack()
  }
  usePageBack(true, stepBack)
  if (!host || ['revoked', 'login', 'approval', 'upgrade', 'mismatch'].includes(host.status))
    return <Header title={t('请重新核验设备', 'Verify access again')} onBack={onBack} />
  const chat = initial === 'output' ? host.chats[conversationId] : undefined
  const tools = (chat?.messages ?? [])
    .flatMap((m) => (m.tools ?? []).map((tool) => ({ ...tool, at: m.createdAt })))
    .reverse()
  const subtitle = join(
    host.label,
    host.status === 'connecting' ? t('正在连接', 'Connecting')
      : !online && (host.lastSync ? t('离线 · ', 'Offline · ') + stamp(host.lastSync, true) : t('离线', 'Offline')),
  )
  const mergeTitle = !!(phone && !inSheet && !splitRoot && online && permitted && root &&
    initial === 'terminal' && !state.failure && canUseDock('terminal', panel.cap, stage, true))
  const pageHeader = focusedTerminal && online ? <View style={{height:insets.top,backgroundColor:c.bg}}/> : <Header
        title={title}
        subtitle={subtitle}
        onBack={back}
        right={host.status === 'offline' ? (
          <Button
            label={t('重连', 'Retry')}
            variant="plain"
            busy={reconnect.busy}
            onPress={() => reconnect.run(async () => {
              const key = retryToolHost(routesOf(mobile.snapshot()), host)
              if (key) await mobile.retry(key)
            })}
          />
        ) : undefined}
      />
  return (
    <View style={[styles.page, {paddingBottom: keyboard || initial==='terminal' ? 0 : insets.bottom}]}>
      {!mergeTitle && pageHeader}
      {initial === 'output' ? (
        <FlatList
          data={tools}
          contentContainerStyle={{ paddingBottom: 24, flexGrow: 1 }}
          keyExtractor={(r, i) => r.id + i}
          ListEmptyComponent={
            <Empty
              icon={FileCode}
              title={t('此对话没有可读取的工具输出', 'No tool output in this conversation')}
            />
          }
          renderItem={({ item }) => (
            <SurfaceCard style={{ marginHorizontal: 20, marginTop: 12, padding: 14, gap: 10 }}>
              <View style={[styles.row, { justifyContent: 'space-between', gap: 8 }]}>
                <Txt kind="mono" numberOfLines={1} ellipsizeMode="tail" style={{ flex: 1, minWidth: 0, fontWeight: '600', color: c.text }}>
                  {item.name}
                </Txt>
                <RunStatus value={item.status} />
              </View>
              <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail">
                {join(stamp(item.at, true), t('只读输出摘要', 'Read-only excerpt'))}
              </Txt>
              <View
                style={{
                  backgroundColor: c.surface,
                  borderRadius: corners.inset,
                  borderCurve: 'continuous',
                  padding: 10,
                }}
              >
                <Txt selectable kind="mono">
                  {item.output || item.error || '—'}
                </Txt>
              </View>
              <Button
                label={t('复制输出', 'Copy output')}
                variant="secondary"
                icon={Copy}
                disabled={!item.output && !item.error}
                onPress={() =>
                  Clipboard.setStringAsync(item.output || item.error || '')
                    .then(() => notice(t('已复制输出', 'Output copied')))
                    .catch(() => notice(t('复制失败', 'Could not copy')))
                }
              />
            </SurfaceCard>
          )}
        />
      ) : historical ? (
        <Changes key={props.diffId} {...panel} goBack={goBack} />
      ) : interactive && online && !permitted ? (
        <Empty title={t('此操作需要电脑授予完整控制权限', 'Full access is required on this computer')} />
      ) : (
        <>
          {!(initial==='terminal' && previous && !state.failure) && <Loading state={state} variant="code"
            label={initial==='terminal'?t('正在核验终端权限…','Checking terminal access…'):t('正在读取文件…', 'Reading file…')} />}
          {!online && !root && (
            <Empty
              title={t('等待电脑重新连接', 'Waiting for reconnection')}
              body={t(
                '连接恢复后将核验工作目录和权限。',
                'Workspace access will be verified when the host reconnects.',
              )}
            />
          )}
          {!state.failure &&
            root &&
            (initial === 'files' ? (
              <Files
                key={root}
                workdir={root}
                {...panel}
                goBack={goBack}
                position={position}
                move={move}
              />
            ) : initial === 'diff' ? (
              <Changes key={root} {...panel} goBack={goBack} />
            ) : initial === 'terminal' && canUseDock(initial, panel.cap, stage, permitted || !online) ? (
              <Terminal key={owner+root} dock={dock} online={panel.online && permitted}
                top={mergeTitle ? { label: host.label || host.machine, back, waiting: pageHeader } : undefined}
                windows={/^(windows|win32)$/i.test(host.os)}
                target={host.hostKeyId ? { phoneDock: 'terminal', hostId, conversationId,
                  phoneEnvironment: host.environmentId, phonePeer: host.hostKeyId } : undefined}
                connecting={host.status === 'connecting' || (online && state.busy)}
                workspace={host.threads.find(row=>row.id===conversationId)?.title || host.label || host.machine}
                workdir={root} quote={props.onQuote}/>
            ) : initial === 'preview' && canUseDock(initial, panel.cap, stage, permitted || !online) ? (
              <Preview {...panel} />
            ) : (
              <Empty
                title={t('这台电脑未授权该操作', 'Not authorized on this computer')}
                body={t(
                  '请更新电脑端并检查此工作区的权限。',
                  'Update the Host and check workspace permissions.',
                )}
              />
            ))}
        </>
      )}
    </View>
  )
}

type ProjectBack = {
  selection?: () => boolean
  location?: () => boolean
}
type Navigable = Panel & { goBack: ProjectBack }
const entryKey = (value: Entry) => value.path
const compactHeight = Platform.OS === 'android' ? 48 : 44
const fileLayout = (_: ArrayLike<Entry> | null | undefined, index: number) => ({
  length: compactHeight,
  offset: compactHeight * index,
  index,
})
const fileStyles = StyleSheet.create({
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    paddingHorizontal: 20,
    minHeight: compactHeight,
  },
  normal: { height: compactHeight },
  flexible: { paddingVertical: 10 },
  label: { flex: 1, fontWeight: '500' },
})

const FileEntry = React.memo(function FileEntry({
  entry,
  select,
  search,
  large,
  selected,
}: {
  entry: Entry
  select: (entry: Entry) => void
  search: boolean
  large: boolean
  selected?: boolean
}) {
  const { c } = useKit()
  const Icon = entry.dir ? Folder : FileText
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={search ? entry.path : entry.title}
      accessibilityState={{ selected }}
      style={({ pressed }) => [
        fileStyles.row,
        search || large ? fileStyles.flexible : fileStyles.normal,
        selected && { backgroundColor: c.soft },
        pressed && { backgroundColor: c.surface },
      ]}
      onPress={() => select(entry)}
    >
      {selected && (
        <View
          pointerEvents="none"
          style={{
            position: 'absolute',
            start: 0,
            top: 8,
            bottom: 8,
            width: 3,
            borderTopEndRadius: 3,
            borderBottomEndRadius: 3,
            backgroundColor: c.prominent,
          }}
        />
      )}
      <Icon size={17} color={entry.dir || selected ? c.accent : c.muted} strokeWidth={1.75} />
      <Text
        style={[styles.body, fileStyles.label, { color: c.text, fontSize: 14.5 }]}
        numberOfLines={large ? undefined : search ? 3 : 1}
      >
        {entry.title}
        {search && (
          <Text style={[styles.meta, { color: c.muted }]}>
            {'\n'}
            {entry.path}
          </Text>
        )}
      </Text>
      {entry.dir && <ChevronRight size={15} strokeWidth={1.75} color={c.muted} style={{ opacity: 0.55 }} />}
      <View
        pointerEvents="none"
        style={{
          position: 'absolute',
          height: StyleSheet.hairlineWidth,
          backgroundColor: c.border,
          start: 47,
          end: 20,
          bottom: 0,
        }}
      />
    </Pressable>
  )
})

function Breadcrumbs({ folder, onSelect }: { folder: string; onSelect: (path: string) => void }) {
  const { c, t } = useKit()
  const segments = folder ? folder.split('/').filter(Boolean) : []
  const trail = useRef<React.ComponentRef<typeof ScrollView>>(null)
  if (!segments.length) return null
  return (
    <ScrollView
      ref={trail}
      onContentSizeChange={() => trail.current?.scrollToEnd({animated:false})}
      horizontal
      showsHorizontalScrollIndicator={false}
      contentContainerStyle={[styles.row, { paddingHorizontal: 20, paddingBottom: 8, gap: 4 }]}
    >
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('根目录', 'Workspace root')}
        onPress={() => onSelect('')}
        style={({ pressed }) => ({
          paddingHorizontal: 9,
          justifyContent:'center',
          minHeight:40,
          borderRadius: corners.pill,
          borderCurve: 'continuous',
          backgroundColor: pressed ? c.hover : undefined,
        })}
      >
        <Folder size={17} color={c.secondary}/>
      </Pressable>
      {segments.map((seg, i) => {
        const target = segments.slice(0, i + 1).join('/')
        const isLast = i === segments.length - 1
        return (
          <React.Fragment key={target}>
            <ChevronRight size={12} strokeWidth={1.75} color={c.muted} />
            <Pressable
              accessibilityRole="button"
              disabled={isLast}
              onPress={() => onSelect(target)}
              style={({ pressed }) => ({
                paddingHorizontal: 10,
                minHeight: 38,
                justifyContent:'center',
                borderRadius: corners.pill,
                borderCurve: 'continuous',
                backgroundColor: isLast ? c.surface : pressed ? c.hover : undefined,
              })}
            >
              <Txt
                kind="mono"
                style={{
                  fontSize: 12,
                  fontWeight: isLast ? '600' : '400',
                  color: isLast ? c.text : c.secondary,
                }}
              >
                {seg}
              </Txt>
            </Pressable>
          </React.Fragment>
        )
      })}
    </ScrollView>
  )
}

function useFileListing(
  hostId: string,
  conversationId: string,
  workdir: string,
  path: string,
  search: string,
  visible: boolean,
) {
  const { t } = useKit()
  const focused = useIsFocused()
  const active = visible && focused
  const location = useMemo(
    () => ({ conversationId, workdir, path, search }),
    [hostId, conversationId, workdir, path, search],
  )
  const [revision, reload] = React.useReducer((n: number) => n + 1, 0)
  const [reply, setReply] = useState<{ location: FileLocation; result: FileResult; revision: number }>()
  useEffect(() => {
    if (!active) return
    return mobile.watchFiles(hostId, location, (result) => setReply({ location, result, revision }))
  }, [hostId, location, revision, active])
  const current = reply?.location === location ? reply : undefined
  const busy = active && current?.revision !== revision
  return {
    data: current?.result.data,
    busy,
    failure: active && !busy && current && !current.result.data ? problem(current.result.error, t) : '',
    reload,
  }
}

function Files({
  dock, props, workdir, goBack, online, cap, position, move,
}: Navigable & { workdir: string; position?: FilePosition; move: (next: FilePosition) => void }) {
  const owner = JSON.stringify([props.hostId, props.conversationId, workdir])
  const initialDir =
    props.initialFolder ??
    (props.initialPath && props.initialPath.includes('/')
      ? props.initialPath.slice(0, props.initialPath.lastIndexOf('/'))
      : '')
  const folder = position?.owner === owner ? position.folder : initialDir
  const file = position?.owner === owner ? position.file : props.initialPath ?? ''
  const enter = useCallback((path: string) => move({ owner, folder: path, file: '' }), [owner, move])
  const open = useCallback((path: string) => move({ owner, folder, file: path }), [owner, folder, move])
  const [query, type] = useState('')
  const [search, find] = useState('')
  const { t, c } = useKit()
  const { detailWidth } = useLayoutMetrics()
  const split = detailWidth >= 700
  const listWidth = Math.min(300, Math.max(240, Math.round(detailWidth * 0.34)))
  const large = useWindowDimensions().fontScale > 1.25
  const searching = !!search
  const select = useCallback((item: Entry) => {
    if (item.dir) {
      enter(item.path)
      type('')
      find('')
    } else open(item.path)
  }, [enter, open])
  const renderEntry = useCallback(
    ({ item }: { item: Entry }) => (
      <FileEntry
        entry={item}
        select={select}
        search={searching}
        large={large}
        selected={split && !item.dir && item.path === file}
      />
    ),
    [large, searching, select, split, file],
  )
  useEffect(() => {
    const timer = setTimeout(() => find(query.trim()), 250)
    return () => clearTimeout(timer)
  }, [query])
  useEffect(() => {
    goBack.location = () => {
      if (!split && file) open('')
      else if (query) type('')
      else if (folder) enter(folder.split('/').slice(0, -1).join('/'))
      else return false
      return true
    }
    return () => {
      goBack.location = undefined
    }
  }, [goBack, split, file, folder, query, enter, open])
  const listing = useFileListing(
    props.hostId,
    props.conversationId,
    workdir,
    folder,
    search,
    online && (split || !file),
  )
  const listPane = (
    <View
      style={
        split
          ? { width: listWidth, borderRightWidth: StyleSheet.hairlineWidth, borderColor: c.border }
          : { flex: 1, display: file ? 'none' : 'flex' }
      }
    >
      <ListPaneWidth.Provider value={split ? listWidth : null}>
        <View style={{ paddingTop: 10 }}>
          <SearchBar placeholder={t('在项目中搜索文件', 'Search files in project')} value={query} onChange={type} />
          <Breadcrumbs
            folder={folder}
            onSelect={(next) => {
              enter(next)
              type('')
              find('')
            }}
          />
          {listing.data?.more && (
            <Txt kind="meta" style={{ color: c.muted, paddingHorizontal: 20, paddingBottom: 6 }}>
              {t('电脑仅返回部分结果，请搜索文件名。', 'Partial results from host. Search by filename.')}
            </Txt>
          )}
        </View>
        <Loading state={listing} />
        {!listing.data && !online && <Empty title={t('重新连接后查看文件', 'Reconnect to view files')} />}
        {!!listing.data && (
          <FlatList
            key={JSON.stringify([folder, search])}
            data={listing.data.entries}
            refreshing={listing.busy}
            onRefresh={online ? listing.reload : undefined}
            keyExtractor={entryKey}
            contentContainerStyle={{ paddingBottom: 24, flexGrow: 1 }}
            initialNumToRender={14}
            maxToRenderPerBatch={8}
            updateCellsBatchingPeriod={24}
            windowSize={5}
            getItemLayout={!searching && !large ? fileLayout : undefined}
            keyboardShouldPersistTaps="handled"
            ListEmptyComponent={
              <Empty
                icon={FolderOpen}
                title={
                  online ? t('未找到文件', 'No files found') : t('重新连接后查看', 'Reconnect to view files')
                }
              >
                {searching && (
                  <Button
                    variant="secondary"
                    label={t('清空搜索', 'Clear search')}
                    onPress={() => {
                      type('')
                      find('')
                    }}
                  />
                )}
              </Empty>
            }
            renderItem={renderEntry}
          />
        )}
      </ListPaneWidth.Provider>
    </View>
  )
  if (split) {
    return (
      <View style={{ flex: 1, flexDirection: 'row' }}>
        {listPane}
        <View style={{ flex: 1 }}>
          {file ? (
            <Document
              key={file}
              dock={dock}
              path={file}
              quote={props.onQuote}
              goBack={goBack}
              project={{workdir,hostId:props.hostId,conversationId:props.conversationId}}
              online={online}
              pages={cap.filePages === true}
            />
          ) : (
            <Empty
              icon={FileCode}
              title={t('选择文件以查看', 'Select a file to view')}
              body={t(
                '点选左侧文件即可在此阅读代码并引用行号到对话。',
                'Choose a file on the left to inspect code or quote lines into chat.',
              )}
            />
          )}
        </View>
      </View>
    )
  }
  return (
    <>
      {listPane}
      {file && (
        <Document
          key={file}
          dock={dock}
          path={file}
          quote={props.onQuote}
          goBack={goBack}
          project={{workdir,hostId:props.hostId,conversationId:props.conversationId}}
          online={online}
          pages={cap.filePages === true}
        />
      )}
    </>
  )
}

async function readFile(dock: Dock, path: string, pages: boolean, offset = 0): Promise<Page> {
  const data = await (pages ? dock('dock_fs_page', { path, offset }) : dock('dock_fs_read', { path }))
  return filePage(data, pages, offset)
}

function Document({
  project,
  goBack,
  dock,
  path,
  quote,
  online,
  pages,
}: {
  dock: Dock
  path: string
  quote: Props['onQuote']
  project: {workdir:string;hostId:string;conversationId:string}
  goBack: ProjectBack
  online: boolean
  pages: boolean
}) {
  const { c, t, notice } = useKit()
  const { busy, run } = useAction()
  const host=useHost(project.hostId)
  const [loaded, append] = useState<{ source: Page; pages: Page[] }>()
  const state = useLoad(async () => readFile(dock, path, pages), [dock, path, pages], online)
  const source = state.data
  const sections = useMemo(
    () => (source ? (loaded?.source === source ? loaded.pages : [source]) : []),
    [source, loaded],
  )
  const first = sections[0]
  const last = sections.at(-1)
  const lines = useMemo(
    () =>
      sections
        .map((x) => x.text)
        .join('')
        .split('\n')
        .map((text, i): ChangeLine => ({ text, mark: ' ', right: i + 1 })),
    [sections],
  )
  return (
    <>
      <Loading state={state} variant="code" label={t('正在读取文件…', 'Reading file…')} />
      {!first && !online && <Empty title={t('重新连接后读取文件', 'Reconnect to read this file')} />}
      {first && last && (
        <>
          <View
            style={{
              paddingHorizontal: 20,
              paddingVertical: 8,
              backgroundColor: c.surface,
              borderBottomWidth: StyleSheet.hairlineWidth,
              borderColor: c.border,
            }}
          >
            <Txt kind="mono" style={{ fontSize: 12, color: c.secondary }} selectable>
              {path} ·{' '}
              {!last.binary && last.next < last.size
                ? `${formatBytes(last.next)} / ${formatBytes(last.size)}`
                : formatBytes(last.size)}
            </Txt>
          </View>
          {online&&pages&&host?.full&&!first.binary&&<OfflineProjectFile host={host} project={{path,workdir:project.workdir,conversationId:project.conversationId}}/>}
          {!first.size ? (
            <Empty icon={FileCode} title={t('空文件', 'Empty file')} />
          ) : last.binary ? (
            <Empty
              icon={FileCode}
              title={t('二进制文件', 'Binary file')}
              body={join(path.split('.').pop()?.toUpperCase(), formatBytes(first.size))}
            />
          ) : (
            <Code goBack={goBack} lines={lines} path={path} quote={quote} revision={first} />
          )}
          {!pages && (
            <Txt kind="meta" style={{ paddingHorizontal: 20, paddingVertical: 6 }}>
              {t('分段读取大文件需要更新电脑端。', 'Update the Host to read large files in pages.')}
            </Txt>
          )}
          {!last.binary && last.next < last.size && (
            <View style={{ paddingHorizontal: 20, paddingVertical: 10 }}>
              <Button
                busy={busy}
                variant="secondary"
                disabled={!online || state.busy || !!state.failure}
                label={t('继续读取', 'Read more') + ' · ' + formatBytes(last.size-last.next)}
                onPress={() =>
                  run(async () => {
                    if (!source) return
                    const next = await continueFile(sections, (offset) => readFile(dock, path, pages, offset))
                    append({ source, pages: next })
                    if (next[0] !== first)
                      notice(t('文件已变化，已从头读取。', 'File changed. Reloaded from the start.'))
                  })
                }
              />
            </View>
          )}
        </>
      )}
    </>
  )
}

function Changes({ dock, props, goBack, online, cap }: Navigable) {
  const { t, c } = useKit()
  const { detailWidth } = useLayoutMetrics()
  const split = detailWidth >= 700
  const listWidth = Math.min(300, Math.max(240, Math.round(detailWidth * 0.34)))
  const { busy, run } = useAction()
  const [path, choose] = useState<string>()
  const [context, expand] = useState<{ file: PatchFile; source: string[] }>()
  const state = useLoad(
    async () => {
      const current = props.diffId ? undefined : object(await dock('dock_git_diff', { mode: 'working_tree' }))
      const patch = current ? current.patch : await dock('chat_get_turn_diff', { diffId: props.diffId })
      check(typeof patch === 'string')
      return { files: parsePatch(patch), truncated: current?.truncated === true, patch }
    },
    [dock, props.diffId],
    online,
  )
  const chosenFile = state.data?.files.find((x) => x.path === path)
  const file = chosenFile ?? (split ? state.data?.files[0] : undefined)
  useEffect(() => {
    goBack.location = () => {
      if (split || !chosenFile) return false
      choose(undefined)
      expand(undefined)
      return true
    }
    return () => {
      goBack.location = undefined
    }
  }, [goBack, split, chosenFile])
  useEffect(() => {
    if (!state.busy && state.data && !chosenFile && path) choose(undefined)
  }, [state.data, state.busy, chosenFile, path])
  const expanded = context && context.file === file ? context.source : undefined
  const lines = useMemo(
    () => (file && expanded ? contextLines(file.lines, expanded) : file?.lines),
    [file, expanded],
  )
  if (!state.data && !online) return <Empty title={t('重新连接后查看改动', 'Reconnect to view changes')} />
  if (!state.data || state.failure)
    return <Loading state={state} variant="code" label={t('正在读取改动…', 'Loading diff…')} />
  const diffView = file && lines ? (
    <View style={styles.page}>
      <View
        style={[
          styles.row,
          {
            paddingHorizontal: 20,
            paddingVertical: 8,
            backgroundColor: c.surface,
            borderBottomWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
          },
        ]}
      >
        <Txt kind="mono" selectable style={{ flex: 1, fontSize: 12, color: c.secondary }}>
          {file.path}
        </Txt>
        <Txt kind="mono" style={{ fontSize: 12 }}>
          <Txt kind="mono" style={{ fontSize: 12, color: c.success }}>
            +{file.adds}
          </Txt>{' '}
          <Txt kind="mono" style={{ fontSize: 12, color: c.danger }}>
            −{file.deletes}
          </Txt>
        </Txt>
      </View>
      {file.binary ? (
        <Empty icon={FileCode} title={t('二进制文件', 'Binary file')} />
      ) : !lines.length ? (
        <Empty icon={FileCode} title={t('没有文本改动', 'No text changes')} />
      ) : (
        <>
          {!props.diffId && !expanded && (
            <View style={{ paddingHorizontal: 20, paddingTop: 8, paddingBottom: 4 }}>
              <Button
                label={t('展开前后 8 行上下文', 'Expand 8 context lines')}
                variant="secondary"
                busy={busy}
                disabled={!online}
                onPress={() =>
                  run(async () => {
                    const page = await readFile(dock, file.path, cap.filePages === true)
                    const latest = object(await dock('dock_git_diff', { mode: 'working_tree' }))
                    if (latest.patch !== state.data?.patch || page.binary || page.next < page.size)
                      throw Error('STALE')
                    expand({ file, source: page.text.split('\n') })
                  })
                }
              />
            </View>
          )}
          <Code
            goBack={goBack}
            lines={lines}
            revision={lines}
            original={file.lines}
            path={file.path}
            quote={props.onQuote}
          />
        </>
      )}
    </View>
  ) : null
  const fileList = (
    <FlatList
      data={state.data.files}
      contentContainerStyle={{ paddingBottom: 24, flexGrow: 1 }}
      keyExtractor={(x, i) => i + x.path}
      ListEmptyComponent={
        <Empty icon={FolderOpen} title={t('没有可显示的改动', 'No changes to display')} />
      }
      renderItem={({ item }) => (
        <Row
          icon={FileCode}
          title={item.path.split('/').pop() || item.path}
          subtitle={item.path}
          selected={split && item.path === file?.path ? true : undefined}
          right={
            <Txt kind="mono" style={{ fontSize: 12.5 }}>
              <Txt kind="mono" style={{ fontSize: 12.5, color: c.success }}>
                +{item.adds}
              </Txt>{' '}
              <Txt kind="mono" style={{ fontSize: 12.5, color: c.danger }}>
                −{item.deletes}
              </Txt>
            </Txt>
          }
          onPress={() => choose(item.path)}
        />
      )}
    />
  )
  return (
    <>
      {state.data.truncated && (
        <Txt style={{ color: c.danger, paddingHorizontal: 20, paddingVertical: 6 }}>
          {t('电脑截断了这份差异', 'Patch truncated by host')}
        </Txt>
      )}
      {split && state.data.files.length > 0 ? (
        <View style={{ flex: 1, flexDirection: 'row' }}>
          <View style={{ width: listWidth, borderRightWidth: StyleSheet.hairlineWidth, borderColor: c.border }}>
            <ListPaneWidth.Provider value={listWidth}>{fileList}</ListPaneWidth.Provider>
          </View>
          <View style={{ flex: 1 }}>{diffView}</View>
        </View>
      ) : diffView ? (
        diffView
      ) : (
        fileList
      )}
    </>
  )
}

function Code({
  goBack,
  lines,
  path,
  quote,
  revision,
  original,
}: {
  original?: ChangeLine[]
  goBack: ProjectBack
  lines: ChangeLine[]
  path: string
  quote: Props['onQuote']
  revision: object
}) {
  const { c, dark, t, feedback, notice } = useKit()
  const [blocks, mark] = useState<{ original: ChangeLine[]; selected: Set<number> }>()
  const chosen = blocks && blocks.original === original ? blocks.selected : undefined
  const toggleBlock = (n: number) => {
    if (!original) return
    const selected = new Set(chosen)
    if (selected.has(n)) selected.delete(n)
    else selected.add(n)
    mark({ original, selected })
    select(undefined)
    feedback('select')
  }
  const [wrap, toggle] = useState(true)
  const [range, select] = useState<{ revision: object; start: number; end?: number }>()
  const { fontScale } = useWindowDimensions()
  const gutterWidth = sourceGutter(fontScale)
  const start = range?.revision === revision ? range.start : undefined
  const end = range?.revision === revision ? range.end : undefined
  const clearSelection = useCallback(() => {
    mark(undefined)
    select(undefined)
  }, [])
  const selecting = start != null || !!chosen?.size
  useEffect(() => {
    if (!selecting) return
    goBack.selection = () => {
      clearSelection()
      return true
    }
    return () => { goBack.selection = undefined }
  }, [selecting, clearSelection, goBack])
  const list = useRef<FlatList<ChangeLine>>(null)
  const hunks = useMemo(() => lines.flatMap((l, i) => (l.mark === '@' ? [i] : [])), [lines])
  const hunkAt = useMemo(() => new Map(hunks.map((line, n) => [line, n])), [hunks])
  const [position, jump] = useState(0)
  const hunk = Math.max(0, Math.min(position, hunks.length - 1))
  const go = (i: number) => {
    feedback('select')
    jump(i)
    list.current?.scrollToIndex({ index: hunks[i], animated: false })
  }
  const lo = Math.min(start ?? 0, end ?? start ?? 0)
  const hi = Math.max(start ?? 0, end ?? start ?? 0)
  const selected = () => codeSelection(lines, path, lo, hi)
  const copy = async () => {
    if (await Clipboard.setStringAsync(selected().text).catch(() => false)) {
      feedback('confirm')
      notice(t('已复制选区', 'Selection copied'))
    } else notice(t('无法复制选区', 'Could not copy selection'))
  }

  return (
    <View style={styles.page}>
      <View
        style={[
          styles.wrap,
          {
            paddingHorizontal: 12,
            paddingVertical: 2,
            backgroundColor: c.surface,
            borderBottomWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
          },
        ]}
      >
        {hunks.length > 1 && (
          <>
            <IconButton
              icon={ChevronUp}
              disabled={!hunk}
              label={t('上一处', 'Previous change')}
              onPress={() => go(hunk - 1)}
            />
            <Txt kind="meta" style={{ fontWeight: '500' }}>
              {hunk + 1} / {hunks.length}
            </Txt>
            <IconButton
              icon={ChevronDown}
              disabled={hunk >= hunks.length - 1}
              label={t('下一处', 'Next change')}
              onPress={() => go(hunk + 1)}
            />
          </>
        )}
        <IconButton
          icon={WrapText}
          fill={wrap ? c.soft : undefined}
          color={wrap ? c.accent : c.secondary}
          size={18}
          label={t('切换换行', 'Toggle wrapping')}
          onPress={() => toggle(!wrap)}
        />
        {selecting && <IconButton icon={X} size={18} label={t('清除选择', 'Clear selection')} onPress={clearSelection}/>}
        {start == null ? (
          <Txt kind="meta" style={{ flexShrink: 1 }}>
            {hunks.length
              ? chosen?.size
                ? t('已选 ' + chosen.size + ' 个改动块', chosen.size + ' selected')
                : t('点 @@ 选块，点行选取', 'Tap @@ for a block or select lines')
              : t('点行选取代码', 'Tap lines to select')}
          </Txt>
        ) : (
          <>
            <IconButton icon={Copy} size={18} label={t('复制选区', 'Copy selection')} onPress={copy} />
            <IconButton
              icon={MessageSquareQuote}
              size={18}
              color={c.accent}
              label={t('引用到原对话', 'Quote in chat')}
              onPress={() => quote(selected().quote)}
            />
          </>
        )}
      </View>
      <FlatList
        data={lines}
        ref={list}
        windowSize={7}
        keyExtractor={(_, i) => String(i)}
        initialNumToRender={32}
        onScrollToIndexFailed={(info) => {
          list.current?.scrollToOffset({ offset: info.averageItemLength * info.index, animated: false })
        }}
        renderItem={({ item, index }) => {
          const block = hunkAt.get(index)
          const checked = block != null && !!chosen?.has(block)
          const inRange = start != null && index >= lo && index <= hi
          const { color, rowBg } = lineStyle({c,dark},item,checked||inRange)
          return (
            <Pressable
              accessibilityRole={block == null ? 'button' : 'checkbox'}
              accessibilityLabel={
                block == null ? undefined : t('改动块 ', 'Change ') + (block + 1) + ' · ' + item.text
              }
              accessibilityState={block == null ? { selected: inRange } : { checked }}
              onPress={() => {
                if (block != null) return toggleBlock(block)
                mark(undefined)
                if (start != null && end == null && index !== start) select({ revision, start, end: index })
                else select(start === index ? undefined : { revision, start: index })
              }}
              style={{
                flexDirection: 'row',
                minHeight: compactHeight - 4,
                alignItems: 'center',
                backgroundColor: rowBg,
                paddingVertical: 4,
              }}
            >
              <SourceText item={item} wrap={wrap} muted={c.muted} color={color} gutterWidth={gutterWidth}
                marker={block != null ? (
                  <View style={[styles.centered, { width: gutterWidth }]}>
                    {checked ? (
                      <CheckSquare color={c.accent} strokeWidth={1.85} size={18} />
                    ) : (
                      <Square color={c.muted} strokeWidth={1.75} size={18} />
                    )}
                  </View>
                ) : undefined}
              />
            </Pressable>
          )
        }}
      />
      {original && !!chosen?.size && (
        <View
          style={{
            paddingHorizontal: 20,
            paddingVertical: 12,
            gap: 8,
            backgroundColor: c.card,
            borderTopWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
          }}
        >
          <Txt kind="meta">
            {t('只加入原对话草稿，不修改文件。', 'Adds to the original draft. Files stay unchanged.')}
          </Txt>
          <Button
            label={t('引用 ' + chosen.size + ' 个改动块', 'Quote selected changes (' + chosen.size + ')')}
            icon={MessageSquareQuote}
            onPress={() => quote(reviewQuote(path, original, chosen))}
          />
        </View>
      )}
    </View>
  )
}

function Preview({ dock, online }: Panel) {
  const { t, c } = useKit()
  const [url, type] = useState('')
  const { busy, run } = useAction()
  const [image, set] = useState<{ uri: string; ratio: number; cut: boolean }>()
  const epoch = useRef(0)
  const [zoomed, setZoomed] = useState(false)
  useEffect(() => {
    const listener = AppState.addEventListener('change', (s) => {
      if (s === 'background') {
        epoch.current++
        set(undefined)
        setZoomed(false)
      }
    })
    return () => listener.remove()
  }, [])
  useEffect(() => {
    if (!online) {
      set(undefined)
      setZoomed(false)
    }
    return () => {
      epoch.current++
    }
  }, [online, dock])
  useEffect(() => {
    if (image) {
      const expire = setTimeout(() => {
        set(undefined)
        setZoomed(false)
      }, 60000)
      return () => clearTimeout(expire)
    }
  }, [image])
  return (
    <ScrollView contentContainerStyle={styles.pad} keyboardShouldPersistTaps="handled">
      <Txt kind="meta">
        {t(
          '由电脑浏览器读取此项目的本地服务。截图保留一分钟。',
          'The host browser captures this project’s loopback service. Images expire in one minute.',
        )}
      </Txt>
      <Field
        label={t('端口或本地地址', 'Port or loopback URL')}
        value={url}
        onChangeText={(v) => {
          type(v)
          set(undefined)
          epoch.current++
        }}
        autoCapitalize="none"
        autoCorrect={false}
        placeholder="5173"
      />
      <Button
        icon={RefreshCw}
        label={t('获取预览', 'Capture preview')}
        busy={busy}
        disabled={!online || !url.trim()}
        onPress={() =>
          run(async () => {
            set(undefined)
            const n = ++epoch.current
            const data = object(await dock('dock_project_preview', { action: { url: previewAddress(url) } }))
            check(typeof data.imagePngBase64 === 'string')
            const uri = 'data:image/png;base64,' + data.imagePngBase64
            const { width, height } = await Image.getSize(uri)
            if (n === epoch.current) set({ uri, ratio: width / height, cut: data.truncated === true })
          })
        }
      />
      {online && image && (
        <SurfaceCard style={{ borderRadius: corners.field, padding: 8, gap: 6 }}>
          {image.cut && <Txt kind="meta" style={{ color: c.muted }}>{t('长页面已截断', 'Long page truncated')}</Txt>}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('全屏查看预览截图', 'View preview fullscreen')}
            onPress={() => setZoomed(true)}
            style={({ pressed }) => ({ opacity: pressed ? 0.88 : 1 })}
          >
            <Image
              source={{ uri: image.uri }}
              resizeMode="contain"
              style={{ width: '100%', aspectRatio: image.ratio, borderRadius: corners.inset, borderCurve: 'continuous' }}
            />
          </Pressable>
        </SurfaceCard>
      )}
      {zoomed && online && image && (
        <ImageLightBox
          uri={image.uri}
          title={t('开发预览', 'Project preview')}
          onClose={() => setZoomed(false)}
        />
      )}
    </ScrollView>
  )
}
