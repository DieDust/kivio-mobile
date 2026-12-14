import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useFocusEffect } from '@react-navigation/native'
import {
  BackHandler,
  FlatList,
  Image,
  ScrollView,
  View,
  Text,
  Platform,
  StyleSheet,
  useWindowDimensions,
  AppState,
} from 'react-native'
import {
  CheckSquare,
  Square,
  ChevronDown,
  ChevronUp,
  Copy,
  FileCode,
  Folder,
  FolderOpen,
  MessageSquareQuote,
  RefreshCw,
  WrapText,
} from 'lucide-react-native'
import * as Clipboard from 'expo-clipboard'
import { mobile } from '../core'
import { FocusablePressable as Pressable } from '../ui/gestures'
import { check, object, rows } from '../core/decode'
import { Header, IconButton, Button, Txt, Empty, Field, Row, SearchBar, styles, useKit } from '../ui/kit'
import { Loading, stamp, useAction, useLoad, useHost } from '../ui/flow'
import {
  contextLines,
  parsePatch,
  reviewQuote,
  previewAddress,
  codeSelection,
  continueFile,
  filePage,
  canUseDock,
  workspaceAccess,
  type ChangeLine,
  type PatchFile,
  type Page,
} from './diff'
import { Terminal } from './terminal'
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
}
type Panel = { dock: Dock; props: Props; cap: Record<string, unknown>; online: boolean }
export default function Development(props: Props) {
  const { hostId, conversationId, initial = 'files', onBack } = props
  const { t } = useKit()
  const host = useHost(hostId)
  const online = host?.status === 'online'
  const historical = initial === 'diff' && !!props.diffId
  const interactive = initial === 'terminal' || initial === 'preview'
  const permitted = !!host?.full && !!host?.writable
  const state = useLoad(
    () => workspaceAccess(mobile.development, hostId, conversationId),
    [hostId, conversationId, historical],
    online && !historical && initial !== 'output' && (!interactive || permitted),
  )
  const root = state.data?.workdir
  const dock = useCallback<Dock>(
    (cmd, args = {}) => mobile.development(hostId, cmd, { ...args, workdir: root, conversationId }),
    [root, hostId, conversationId],
  )
  const panel = { props, online: online && !state.busy, dock, cap: state.data?.cap ?? {} }
  const title = {
    files: t('文件', 'Files'),
    diff: props.diffId ? t('本轮改动', 'Turn changes') : t('当前改动', 'Current changes'),
    output: t('工具输出', 'Tool output'),
    terminal: t('终端', 'Terminal'),
    preview: t('开发预览', 'Preview'),
  }[initial]
  const goBack = useRef<(() => boolean) | null>(null)
  const back = () => {
    if (!goBack.current?.()) onBack()
  }
  useFocusEffect(
    useCallback(() => {
      const listener = BackHandler.addEventListener('hardwareBackPress', () => goBack.current?.() ?? false)
      return () => listener.remove()
    }, []),
  )
  if (!host || ['revoked', 'login', 'approval', 'upgrade'].includes(host.status))
    return <Header title={t('请重新核验设备', 'Verify access again')} onBack={onBack} />
  const chat = initial === 'output' ? host.chats[conversationId] : undefined
  const tools = (chat?.messages ?? [])
    .flatMap((m) => (m.tools ?? []).map((tool) => ({ ...tool, at: m.createdAt })))
    .reverse()
  return (
    <View style={styles.page}>
      <Header title={title} subtitle={host.label} onBack={back} />
      {!online && (
        <Txt kind="meta" style={{ paddingHorizontal: 16 }}>
          {t('离线 · 更新于 ', 'Offline · Updated ')}
          {stamp(host.lastSync, true)}
        </Txt>
      )}
      {initial === 'output' ? (
        <FlatList
          data={tools}
          keyExtractor={(r, i) => r.id + i}
          ListEmptyComponent={
            <Empty title={t('此对话没有可读取的工具输出', 'No tool output in this conversation')} />
          }
          renderItem={({ item }) => (
            <View style={styles.pad}>
              <Txt kind="label">
                {item.name} · {item.status}
              </Txt>
              <Txt kind="meta">
                {stamp(item.at, true)} ·{' '}
                {t('只读摘要，电脑端可能已截断', 'Read-only summary, may be truncated by host')}
              </Txt>
              <Txt selectable kind="mono">
                {item.output || item.error || '—'}
              </Txt>
              <Button
                label={t('复制输出', 'Copy output')}
                variant="secondary"
                disabled={!item.output && !item.error}
                onPress={() => Clipboard.setStringAsync(item.output || item.error || '')}
              />
            </View>
          )}
        />
      ) : historical ? (
        <Changes key={props.diffId} {...panel} goBack={goBack} />
      ) : interactive && online && !permitted ? (
        <Empty title={t('此操作需要电脑授予完整控制权限', 'Full access is required on this computer')} />
      ) : (
        <>
          <Loading state={state} />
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
              <Files key={root} {...panel} goBack={goBack} />
            ) : initial === 'diff' ? (
              <Changes key={root} {...panel} goBack={goBack} />
            ) : initial === 'terminal' && canUseDock(initial, panel.cap, stage, permitted || !online) ? (
              <Terminal key={root} dock={dock} online={panel.online && permitted} />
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
type Navigable = Panel & { goBack: React.MutableRefObject<(() => boolean) | null> }
type Entry = { path: string; title: string; dir: boolean }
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
    gap: 12,
    paddingHorizontal: 16,
    minHeight: compactHeight,
  },
  normal: { height: compactHeight },
  flexible: { paddingVertical: 10 },
  label: { flex: 1, fontWeight: '500' },
})
// The directory can contain a thousand sibling files. Use one native text
// node per ordinary row. Only folders need an icon, and search adds a path.
const FileEntry = React.memo(function FileEntry({
  entry,
  select,
  search,
  large,
}: {
  entry: Entry
  select: (entry: Entry) => void
  search: boolean
  large: boolean
}) {
  const { c } = useKit()
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={search ? entry.path : entry.title}
      style={({ pressed }) => [
        fileStyles.row,
        search || large ? fileStyles.flexible : fileStyles.normal,
        pressed && { backgroundColor: c.hover },
      ]}
      onPress={() => select(entry)}
    >
      {entry.dir && <Folder size={18} color={c.muted} strokeWidth={1.8} />}
      <Text
        style={[styles.body, fileStyles.label, { color: entry.dir ? c.accent : c.text }]}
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
    </Pressable>
  )
})
function Files({ dock, props, goBack, online, cap }: Navigable) {
  const [folder, enter] = useState(''),
    [file, open] = useState('')
  const [query, type] = useState(''),
    [search, find] = useState('')
  const { t, c } = useKit()
  const large = useWindowDimensions().fontScale > 1.25
  const searching = !!search
  const select = useCallback((item: Entry) => {
    if (item.dir) {
      enter(item.path)
      type('')
      find('')
    } else open(item.path)
  }, [])
  const renderEntry = useCallback(
    ({ item }: { item: Entry }) => (
      <FileEntry entry={item} select={select} search={searching} large={large} />
    ),
    [large, searching, select],
  )
  useEffect(() => {
    const timer = setTimeout(() => find(query.trim()), 250)
    return () => clearTimeout(timer)
  }, [query])
  useEffect(() => {
    goBack.current = () => {
      if (file) open('')
      else if (query) type('')
      else if (folder) enter(folder.split('/').slice(0, -1).join('/'))
      else return false
      return true
    }
    return () => {
      goBack.current = null
    }
  }, [file, folder, query])
  const listing = useLoad(
    async () => {
      const response = object(
        await (search
          ? dock('dock_fs_search', { query: search, maxResults: 300 })
          : dock('dock_fs_list', { path: folder, maxResults: 1000 })),
      )
      const entries = rows(response.entries).map((r) => {
        check(typeof r.path === 'string' && (r.kind === 'file' || r.kind === 'dir'))
        return { path: r.path, title: r.path.slice(r.path.lastIndexOf('/') + 1), dir: r.kind === 'dir' }
      })
      if (!search) entries.sort((a, b) => Number(b.dir) - Number(a.dir))
      return { more: !!(response.hasMore || response.truncated), entries }
    },
    [dock, folder, search],
    online,
  )
  return (
    <>
      <View style={{ flex: 1, display: file ? 'none' : 'flex' }}>
        <View style={{ padding: 16, gap: 8 }}>
          <SearchBar placeholder={t('在项目中搜索', 'Search project')} value={query} onChange={type} />
          <Txt kind="meta" selectable>
            {folder || '/'}
          </Txt>
          {listing.data?.more && (
            <Txt kind="meta" style={{ color: c.muted }}>
              {t('电脑仅返回部分结果，请搜索文件名。', 'Partial results from host. Search by filename.')}
            </Txt>
          )}
        </View>
        <Loading state={listing} />
        {!listing.data && !online && <Empty title={t('重新连接后查看文件', 'Reconnect to view files')} />}
        {!!listing.data && (
          <FlatList
            key={JSON.stringify([folder, search])}
            data={listing.data?.entries}
            keyExtractor={entryKey}
            initialNumToRender={14}
            maxToRenderPerBatch={8}
            updateCellsBatchingPeriod={24}
            windowSize={5}
            getItemLayout={!searching && !large ? fileLayout : undefined}
            keyboardShouldPersistTaps="handled"
            ListEmptyComponent={
              <Empty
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
      </View>
      {file && (
        <Document
          key={file}
          dock={dock}
          path={file}
          quote={props.onQuote}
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
  dock,
  path,
  quote,
  online,
  pages,
}: {
  dock: Dock
  path: string
  quote: Props['onQuote']
  online: boolean
  pages: boolean
}) {
  const { t, notice } = useKit()
  const { busy, run } = useAction()
  const [loaded, append] = useState<{ source: Page; pages: Page[] }>()
  const state = useLoad(async () => readFile(dock, path, pages), [dock, path, pages], online)
  const source = state.data
  // A continuation is only valid for the exact first page it extends.
  // A reconnect can return a different version while a page is in flight.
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
      <Loading state={state} />
      {!first && !online && <Empty title={t('重新连接后读取文件', 'Reconnect to read this file')} />}
      {first && last && (
        <>
          <Txt style={{ paddingHorizontal: 16 }} kind="meta" selectable>
            {path} · {last.next}/{last.size} B
          </Txt>
          {!first.size ? (
            <Empty icon={FileCode} title={t('空文件', 'Empty file')} />
          ) : last.binary ? (
            <Empty
              icon={FileCode}
              title={t('二进制文件', 'Binary file')}
              body={path.split('.').pop() + ' · ' + first.size + ' B'}
            />
          ) : (
            <Code lines={lines} path={path} quote={quote} revision={first} />
          )}
          {!pages && (
            <Txt kind="meta" style={{ paddingHorizontal: 16 }}>
              {t('分段读取大文件需要更新电脑端。', 'Update the Host to read large files in pages.')}
            </Txt>
          )}
          {!last.binary && last.next < last.size && (
            <Button
              busy={busy}
              variant="secondary"
              disabled={!online || state.busy || !!state.failure}
              label={t('继续读取', 'Read more')}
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
          )}
        </>
      )}
    </>
  )
}
function Changes({ dock, props, goBack, online, cap }: Navigable) {
  const { t, c } = useKit()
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
  const file = state.data?.files.find((x) => x.path === path)
  useEffect(() => {
    goBack.current = () => {
      if (!file) return false
      choose(undefined)
      expand(undefined)
      return true
    }
    return () => {
      goBack.current = null
    }
  }, [file])
  useEffect(() => {
    if (!state.busy && state.data && !file) choose(undefined)
  }, [state.data, state.busy, file])
  const expanded = context && context.file === file ? context.source : undefined
  const lines = useMemo(
    () => (file && expanded ? contextLines(file.lines, expanded) : file?.lines),
    [file, expanded],
  )
  if (!state.data && !online) return <Empty title={t('重新连接后查看改动', 'Reconnect to view changes')} />
  if (!state.data || state.failure) return <Loading state={state} />
  return (
    <>
      {state.data.truncated && (
        <Txt style={{ color: c.danger, paddingHorizontal: 16 }}>
          {t('电脑截断了这份差异', 'Patch truncated by host')}
        </Txt>
      )}
      {file && lines ? (
        <View style={styles.page}>
          <Txt kind="meta" selectable style={{ padding: 12 }}>
            {file.path}
          </Txt>
          {file.binary ? (
            <Empty title={t('二进制文件', 'Binary file')} />
          ) : !lines.length ? (
            <Empty title={t('没有文本改动', 'No text changes')} />
          ) : (
            <>
              {!props.diffId && !expanded && (
                <Button
                  label={t('展开前后 8 行', 'Expand 8 context lines')}
                  variant="plain"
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
              )}
              <Code
                lines={lines}
                revision={lines}
                original={file.lines}
                path={file.path}
                quote={props.onQuote}
              />
            </>
          )}
        </View>
      ) : (
        <FlatList
          data={state.data.files}
          keyExtractor={(x, i) => i + x.path}
          ListEmptyComponent={
            <Empty icon={FolderOpen} title={t('没有可显示的改动', 'No changes to display')} />
          }
          renderItem={({ item }) => (
            <Row
              icon={FileCode}
              title={item.path.split('/').pop() || item.path}
              subtitle={item.path}
              right={
                <Txt kind="meta">
                  <Txt kind="meta" style={{ color: c.success }}>
                    +{item.adds}
                  </Txt>{' '}
                  <Txt kind="meta" style={{ color: c.danger }}>
                    −{item.deletes}
                  </Txt>
                </Txt>
              }
              onPress={() => choose(item.path)}
            />
          )}
        />
      )}
    </>
  )
}
function Code({
  lines,
  path,
  quote,
  revision,
  original,
}: {
  original?: ChangeLine[]
  lines: ChangeLine[]
  path: string
  quote: Props['onQuote']
  revision: object
}) {
  const { c, t, feedback, notice } = useKit()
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
  const start = range?.revision === revision ? range.start : undefined
  const end = range?.revision === revision ? range.end : undefined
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
  const lo = Math.min(start ?? 0, end ?? start ?? 0),
    hi = Math.max(start ?? 0, end ?? start ?? 0)
  const selected = () => codeSelection(lines, path, lo, hi)
  const copy = async () => {
    if (await Clipboard.setStringAsync(selected().text).catch(() => false)) {
      feedback('confirm')
      notice(t('已复制选区', 'Selection copied'))
    } else notice(t('无法复制选区', 'Could not copy selection'))
  }
  return (
    <View style={styles.page}>
      <View style={[styles.wrap, { paddingHorizontal: 8 }]}>
        {hunks.length > 0 && (
          <>
            <IconButton
              icon={ChevronUp}
              disabled={!hunk}
              label={t('上一处', 'Previous change')}
              onPress={() => go(hunk - 1)}
            />
            <Txt kind="meta">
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
        <IconButton icon={WrapText} label={t('切换换行', 'Toggle wrapping')} onPress={() => toggle(!wrap)} />
        {start == null ? (
          <Txt kind="meta" style={{ flexShrink: 1 }}>
            {hunks.length
              ? t('点 @@ 选块，点行选取', 'Tap @@ for a block or select lines')
              : t('点行选取', 'Tap lines to select')}
          </Txt>
        ) : (
          <>
            <IconButton icon={Copy} label={t('复制选区', 'Copy selection')} onPress={copy} />
            <IconButton
              icon={MessageSquareQuote}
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
          const color =
            item.mark === '+'
              ? c.success
              : item.mark === '-'
                ? c.danger
                : item.mark === '@'
                  ? c.accent
                  : c.text
          const text = (
            <Txt kind="mono" style={{ color, flex: wrap ? 1 : undefined, paddingRight: 10 }}>
              {item.text || ' '}
            </Txt>
          )
          return (
            <Pressable
              accessibilityRole={block == null ? 'button' : 'checkbox'}
              accessibilityLabel={
                block == null ? undefined : t('改动块 ', 'Change ') + (block + 1) + ' · ' + item.text
              }
              accessibilityState={
                block == null ? { selected: start != null && index >= lo && index <= hi } : { checked }
              }
              onPress={() => {
                if (block != null) return toggleBlock(block)
                mark(undefined)
                if (start != null && end == null && index !== start) select({ revision, start, end: index })
                else select(start === index ? undefined : { revision, start: index })
              }}
              style={{
                flexDirection: 'row',
                minHeight: compactHeight,
                alignItems: 'center',
                backgroundColor:
                  checked || (start != null && index >= lo && index <= hi)
                    ? c.soft
                    : item.mark === ' '
                      ? c.bg
                      : color + '12',
                paddingVertical: 4,
              }}
            >
              {block != null ? (
                <View style={[styles.centered, { width: 54 }]}>
                  {checked ? (
                    <CheckSquare color={c.accent} size={19} />
                  ) : (
                    <Square color={c.muted} size={19} />
                  )}
                </View>
              ) : (
                <Txt
                  kind="mono"
                  style={{
                    width: Math.max(64, Math.min(140, Math.ceil(64 * fontScale))),
                    textAlign: 'right',
                    paddingRight: 8,
                    color: item.mark === ' ' ? c.muted : color,
                  }}
                >
                  {item.right ?? item.left} {item.mark}
                </Txt>
              )}
              {wrap ? (
                text
              ) : (
                <ScrollView horizontal directionalLockEnabled>
                  {text}
                </ScrollView>
              )}
            </Pressable>
          )
        }}
      />
      {original && !!chosen?.size && (
        <View style={{ padding: 12, gap: 6 }}>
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
  useEffect(() => {
    const listener = AppState.addEventListener('change', (s) => {
      if (s === 'background') {
        epoch.current++
        set(undefined)
      }
    })
    return () => listener.remove()
  }, [])
  useEffect(() => {
    if (!online) set(undefined)
    return () => {
      epoch.current++
    }
  }, [online, dock])
  useEffect(() => {
    if (image) {
      const expire = setTimeout(() => set(undefined), 60000)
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
        <>
          {image.cut && <Txt style={{ color: c.muted }}>{t('长页面已截断', 'Long page truncated')}</Txt>}
          <Image
            source={{ uri: image.uri }}
            resizeMode="contain"
            style={{ width: '100%', aspectRatio: image.ratio }}
          />
        </>
      )}
    </ScrollView>
  )
}
