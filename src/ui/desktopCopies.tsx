import { corners } from './corners'
import { MotionPress as Pressable } from './phoneMotion'
import { useEffect, useMemo, useRef, useState } from 'react'
import { Keyboard, Text, TextInput, View } from 'react-native'
import {
  Check,
  ChevronDown,
  ChevronRight,
  CloudDownload,
  Folder,
  Layers,
  MessageSquare,
  Minus,
  Monitor,
  Search,
  X,
} from 'lucide-react-native'
import { mobile, type Host } from '../core'
import { libraryDevice } from '../core/libraryRemote'
import {
  chosen,
  effectiveSelection,
  importClusters,
  importCopies,
  type Cluster,
  type CopyWriter,
  type ImportTarget,
  type ImportSummary,
  type Progress,
} from '../core/desktopImport'
import { Button, Sheet, Toggle, useKit } from './kit'
import { Group, Item, row, useColors } from './phoneKit'
import { useDirectory } from './flow'
import { animateLayout } from './gestures'

type Request = { host?: Host; target?: ImportTarget }
type Actions = {
  busy: boolean
  write: CopyWriter
  changed?: () => Promise<void>
  openChat: (id: string) => void
  connect: () => void
}
export function useDesktopCopies(actions: Actions) {
  const [request, show] = useState<Request>()
  const { notice, t } = useKit()
  return {
    open: (host?: Host, target?: ImportTarget) => {
      if (actions.busy) return notice(t('请等当前任务结束后再导入', 'Finish the current task before importing'))
      Keyboard.dismiss()
      show({ host, target })
    },
    panel: request ? <DesktopImport request={request} actions={actions} close={() => show(undefined)} /> : null,
  }
}

const allowed = (h: Host) => h.full && h.status === 'online'
function current(host: Host) {
  const dir = mobile.snapshot()
  return [...dir.hosts, ...(dir.routes ?? [])].find(
    (h) => h.key === host.key && allowed(h) && libraryDevice(h) === libraryDevice(host),
  )
}
function shape(cluster: Cluster) {
  return cluster.folder?.source ?? 'ungrouped'
}

function DesktopImport({ request, actions, close }: { request: Request; actions: Actions; close: () => void }) {
  const { t, feedback, reduceMotion } = useKit()
  const c = useColors()
  const { hosts } = useDirectory()
  const [host, setHost] = useState(() => request.host ?? (hosts.length === 1 ? hosts[0] : undefined))
  const [source, catalog] = useState<Host>()
  const [loading, load] = useState(false)
  const [problem, fail] = useState(false)
  const [retry, again] = useState(0)
  const [chosenIds, pick] = useState<Set<string>>(() => new Set())
  const [expanded, toggle] = useState<Set<string>>(() => new Set())
  const [filter, find] = useState('')
  const [copies, keepCopies] = useState(true)
  const [progress, report] = useState<Progress>()
  const [result, finish] = useState<ImportSummary>()
  const [limit, more] = useState(52)
  const [stopping, stoppingState] = useState(false)
  const mounted = useRef(true)
  const stop = useRef(false)
  const running = useRef(false)
  const liveActions = useRef(actions)
  liveActions.current = actions
  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
      stop.current = true
    }
  }, [])
  useEffect(() => {
    let live = true
    catalog(undefined)
    fail(false)
    finish(undefined)
    pick(new Set())
    find('')
    if (host) {
      load(true)
      void (async () => {
        try {
          const h = current(host)
          if (!h) throw Error('offline')
          if (h.hasOlder) await mobile.loadAll(h.key)
          if (!live) return
          const ready = current(host)
          if (!ready) throw Error('offline')
          const list = importClusters(ready)
          const seed = effectiveSelection(list, request.target)
          pick(seed)
          const initial = list
            .filter((g) => list.length === 1 || g.rows.some((r) => seed.has('t:' + r.thread.id)))
            .map(shape)
          toggle(new Set(initial))
          catalog(ready)
        } catch {
          if (live) fail(true)
        } finally {
          if (live) load(false)
        }
      })()
    } else load(false)
    return () => {
      live = false
    }
  }, [host, retry, request])
  const groups = useMemo(() => (source ? importClusters(source) : []), [source])
  const sel = useMemo(() => chosen(groups, chosenIds), [groups, chosenIds])
  const term = filter.trim().toLocaleLowerCase()
  const visible = useMemo(
    () =>
      groups.flatMap((g) => {
        const rows =
          !term || g.folder?.name.toLocaleLowerCase().includes(term)
            ? g.rows
            : g.rows.filter((r) => r.thread.title.toLocaleLowerCase().includes(term))
        if (!rows.length && (g.rows.length || (term && !g.folder?.name.toLocaleLowerCase().includes(term))))
          return []
        const ids = rows.map((r) => 't:' + r.thread.id)
        if (!ids.length && g.folder) ids.push('f:' + g.folder.source)
        return [{ ...g, rows, ids }]
      }),
    [groups, term],
  )
  const all = visible.flatMap((g) => g.ids)
  const checked = all.length > 0 && all.every((id) => chosenIds.has(id))
  const select = (ids: string[]) => {
    if (running.current) return
    feedback('select')
    pick((old) => {
      const next = new Set(old)
      const unselected = ids.every((id) => old.has(id))
      for (const key of ids)
        if (unselected) next.delete(key)
        else next.add(key)
      return next
    })
  }
  const back = () => {
    if (!running.current) setHost(undefined)
  }
  const exit = () => {
    if (!running.current) return close()
    stop.current = true
    stoppingState(true)
  }
  async function run() {
    if (!source || !sel.length || running.current || liveActions.current.busy) return
    Keyboard.dismiss()
    running.current = true
    stop.current = false
    stoppingState(false)
    report({ complete: 0, total: sel.length, label: '', pages: 0 })
    try {
      const { read } = mobile.library(source.key)
      const done = await importCopies({
        host: source,
        entries: sel,
        onChange: copies ? 'copy' : 'keep',
        read,
        write: (data) => liveActions.current.write(data),
        live: () => !!current(source),
        cancel: () => stop.current || !mounted.current || liveActions.current.busy,
        progress: (p) => {
          if (mounted.current) report(p)
        },
      })
      await liveActions.current.changed?.()
      if (!mounted.current) return
      finish(done)
      feedback('select')
    } catch {
      if (mounted.current) fail(true)
    } finally {
      running.current = false
      if (mounted.current) report(undefined)
    }
  }
  const hint = {
    changed: t('电脑内容已更新，请重试', 'Changed on computer, retry'),
    oversize: t('单条消息或对话过大', 'Message or history too large'),
    empty: t('没有可导入的问答', 'No text to copy'),
    offline: t('连接已断开', 'Disconnected'),
    busy: t('电脑仍在生成回复', 'Still running'),
    read: t('读取失败，请重试', 'Read failed'),
    save: t('未能保存到手机', 'Could not save on phone'),
  }
  const pad = { paddingHorizontal: 18, paddingVertical: 12 }
  const status = { fontSize: 14, color: c.sub, lineHeight: 21 }
  const groupName = host?.label || host?.machine || 'Kivio'
  const doneTitle = result?.stopped
    ? t('已停止导入', 'Import stopped')
    : result?.issues.length
      ? t('部分内容未导入', 'Some items not imported')
      : result && !result.chats && !result.folders
        ? result.kept
          ? t('已保留本机版本', 'Kept the version on this phone')
          : t('本机已有相同内容', 'Already on this phone')
        : t('已保存到本机', 'Saved on phone')
  const footer = progress ? (
    <Button
      label={stopping ? t('正在停止…', 'Stopping…') : t('停止导入', 'Stop importing')}
      onPress={exit}
      disabled={stopping}
      variant="secondary"
    />
  ) : result ? (
    <View style={{ gap: 8 }}>
      {result.first && (
        <Button
          label={t('打开本机对话', 'Open local chat')}
          onPress={() => {
            close()
            actions.openChat(result.first!)
          }}
        />
      )}
      {result.issues.length > 0 || result.stopped ? (
        <Button label={t('重新选择', 'Choose again')} variant="secondary" onPress={() => again((x) => x + 1)} />
      ) : null}
      <Button label={t('完成', 'Done')} variant={result.first ? 'plain' : 'primary'} onPress={close} />
    </View>
  ) : problem ? (
    <Button
      label={t('重新连接', 'Reconnect')}
      onPress={() => {
        close()
        actions.connect()
      }}
    />
  ) : source ? (
    <View style={{ gap: 9 }}>
      <View style={[row, { gap: 12 }]}>
        <Text style={{ color: c.text, fontSize: 14, flex: 1 }}>
          {t('电脑有更新时另存一份', 'Save changed chats as new copies')}
        </Text>
        <Toggle
          value={copies}
          onValueChange={keepCopies}
          accessibilityLabel={t('另存新版本', 'Save a new version')}
        />
      </View>
      <Button
        label={
          sel.length
            ? t('导入到本机 · ' + sel.length, 'Import to phone · ' + sel.length)
            : t('选择要导入的内容', 'Select items to import')
        }
        disabled={!sel.length || actions.busy}
        icon={CloudDownload}
        onPress={() => void run()}
      />
    </View>
  ) : null

  let count = 0
  const list = visible.map((g) => {
    const key = shape(g)
    const start = count++
    const open = !!term || expanded.has(key)
    if (open) count += g.rows.length
    if (start >= limit) return null
    const n = g.ids.filter((id) => chosenIds.has(id)).length
    const full = n === g.ids.length
    const Icon = g.folder?.kind === 'project' ? Folder : g.folder ? Layers : MessageSquare
    const label = g.folder?.name || t('其他对话', 'Other chats')
    const icon = (active: boolean, some = false) => (
      <View
        style={{
          height: 22,
          width: 22,
          alignItems: 'center',
          justifyContent: 'center',
          borderRadius: corners.pill,
          backgroundColor: active || some ? c.blue : 'transparent',
          borderWidth: 1.35,
          borderColor: active || some ? c.blue : c.sub,
        }}
      >
        {active ? (
          <Check color={c.onAccent} size={15} strokeWidth={2.5} />
        ) : some ? (
          <Minus color={c.onAccent} size={14} />
        ) : null}
      </View>
    )
    return (
      <View key={key}>
        <View style={[row, { minHeight: 59, borderBottomWidth: 0.5, borderColor: c.line }]}>
          <Pressable
            accessibilityRole="checkbox"
            accessibilityState={{ checked: full ? true : n > 0 ? 'mixed' : false }}
            accessibilityLabel={t('选择', 'Select ') + label}
            onPress={() => select(g.ids)}
            style={{ width: 43, minHeight: 50, justifyContent: 'center' }}
          >
            {icon(full, n > 0)}
          </Pressable>
          <Pressable
            style={({ pressed }) => [row, { flex: 1, minHeight: 52, gap: 10, opacity: pressed ? 0.56 : 1 }]}
            accessibilityRole="button"
            accessibilityState={{ expanded: open }}
            onPress={() => {
              if (!g.rows.length || term) return select(g.ids)
              feedback('select')
              animateLayout(reduceMotion)
              toggle((old) => {
                const next = new Set(old)
                if (next.has(key)) next.delete(key)
                else next.add(key)
                return next
              })
            }}
          >
            <Icon color={c.sub} size={19} />
            <Text
              numberOfLines={2}
              style={{ fontSize: 16, lineHeight: 22, fontWeight: '600', color: c.text, flex: 1 }}
            >
              {label}
            </Text>
            <Text style={{ fontSize: 13, color: n ? c.blue : c.sub }}>
              {n && g.rows.length ? n + '/' : ''}
              {g.rows.length || t('空', 'Empty')}
            </Text>
            {g.rows.length > 0 && !term ? (
              open ? (
                <ChevronDown size={17} color={c.sub} />
              ) : (
                <ChevronRight size={17} color={c.sub} />
              )
            ) : null}
          </Pressable>
        </View>
        {open &&
          g.rows.slice(0, Math.max(0, limit - start - 1)).map(({ thread }) => {
            const id = 't:' + thread.id
            return (
              <Pressable
                accessibilityRole="checkbox"
                accessibilityState={{ checked: chosenIds.has(id) }}
                key={id}
                style={({ pressed }) => [
                  row,
                  { marginLeft: 20, paddingVertical: 10, gap: 13, minHeight: 48, opacity: pressed ? 0.55 : 1 },
                ]}
                onPress={() => select([id])}
              >
                {icon(chosenIds.has(id))}
                <Text numberOfLines={2} style={{ fontSize: 15, color: c.text, flex: 1 }}>
                  {thread.title || t('新对话', 'New chat')}
                </Text>
                {thread.status === 'running' ? <Text style={status}>{t('进行中', 'Running')}</Text> : null}
              </Pressable>
            )
          })}
      </View>
    )
  })
  const toolbar =
    source && !result && !progress && !problem ? (
      <View style={{ paddingHorizontal: 18, paddingTop: 12, gap: 6 }}>
        <View style={[row, { gap: 10, borderRadius: corners.field, backgroundColor: c.surface, paddingHorizontal: 12 }]}>
          <Search size={17} color={c.sub} />
          <TextInput
            accessibilityLabel={t('搜索项目、集或对话', 'Find projects, sets or chats')}
            value={filter}
            onChangeText={(v) => {
              find(v)
              more(52)
            }}
            placeholder={t('搜索项目、集或对话', 'Search projects, sets or chats')}
            placeholderTextColor={c.sub}
            style={{ minHeight: 46, fontSize: 16, flex: 1, color: c.text }}
          />
          {!!filter && (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t('清空搜索', 'Clear search')}
              hitSlop={9}
              onPress={() => find('')}
            >
              <X color={c.sub} size={17} />
            </Pressable>
          )}
        </View>
        <View style={[row, { gap: 10, minHeight: 44 }]}>
          <Monitor size={16} color={c.sub} />
          <Text style={[status, { flex: 1 }]} numberOfLines={1}>
            {groupName}
          </Text>
          {!!all.length && (
            <Pressable
              accessibilityRole="button"
              style={{ minHeight: 44, justifyContent: 'center' }}
              onPress={() => select(all)}
            >
              <Text style={{ fontSize: 14, color: c.blue, fontWeight: '600' }}>
                {checked
                  ? t('取消全选', 'Deselect all')
                  : term
                    ? t('全选匹配项', 'Select matches')
                    : t('全选', 'Select all')}
              </Text>
            </Pressable>
          )}
        </View>
      </View>
    ) : undefined
  return (
    <Sheet
      title={t('导入对话与项目', 'Import chats & projects')}
      close={exit}
      tall={!!source && !result && !progress && !problem}
      pageKey={progress ? 'busy' : result ? 'result' : (host?.key ?? 'pick')}
      toolbar={toolbar}
      onBack={!request.host && host && !progress && !result && hosts.length > 1 ? back : undefined}
      footer={
        footer ? <View style={[pad, { borderTopWidth: 0.5, borderColor: c.line }]}>{footer}</View> : undefined
      }
    >
      <View style={{ paddingHorizontal: 18, paddingTop: toolbar ? 0 : 14 }}>
        {!host ? (
          <Group title={t('选择电脑', 'Choose a computer')}>
            {hosts.map((h) => (
              <Item
                key={h.key}
                icon={Monitor}
                title={h.label || h.machine}
                value={allowed(h) ? t('已连接', 'Connected') : t('未连接', 'Disconnected')}
                onPress={() => setHost(h)}
              />
            ))}
            {!hosts.length && (
              <Item
                icon={Monitor}
                title={t('连接电脑', 'Connect computer')}
                onPress={() => {
                  close()
                  actions.connect()
                }}
              />
            )}
          </Group>
        ) : loading ? (
          <Button busy label={t('读取目录…', 'Loading…')} variant="plain" onPress={() => {}} />
        ) : problem ? (
          <View style={{ gap: 13 }}>
            <Text style={status}>
              {t('请检查电脑连接与访问权限。', 'Check the computer connection and access permissions.')}
            </Text>
            <Button label={t('重试', 'Try again')} onPress={() => again((x) => x + 1)} variant="secondary" />
          </View>
        ) : progress ? (
          <View style={{ gap: 16, paddingVertical: 12 }}>
            <Text style={{ fontSize: 18, color: c.text, fontWeight: '600' }}>
              {t('正在导入', 'Importing')} {progress.complete}/{progress.total}
            </Text>
            <View style={{ height: 6, borderRadius: corners.pill, backgroundColor: c.surface, overflow: 'hidden' }}>
              <View
                style={{
                  height: 6,
                  backgroundColor: c.blue,
                  width: `${(100 * progress.complete) / progress.total}%`,
                }}
              />
            </View>
            <Text numberOfLines={2} style={status}>
              {progress.label}
              {progress.pages > 1 ? ' · ' + t('第 ' + progress.pages + ' 页', 'Page ' + progress.pages) : ''}
            </Text>
          </View>
        ) : result ? (
          <View style={{ gap: 12 }}>
            <Text style={{ color: c.text, fontWeight: '600', fontSize: 19 }}>{doneTitle}</Text>
            <Text style={status}>
              {[
                result.chats ? t('新对话 ' + result.chats, result.chats + ' new chats') : '',
                result.folders ? t('新分组 ' + result.folders, result.folders + ' new folders') : '',
                result.existing ? t('相同 ' + result.existing, result.existing + ' unchanged') : '',
                result.kept ? t('保留本机 ' + result.kept, result.kept + ' kept on phone') : '',
              ]
                .filter(Boolean)
                .join(' · ')}
            </Text>
            {result.parts > result.chats && (
              <Text style={status}>{t('长对话已分段保存。', 'Long chats were saved in parts.')}</Text>
            )}
            {result.issues.map((issue, i) => (
              <Item key={i} title={issue.title} sub={hint[issue.code]} />
            ))}
          </View>
        ) : (
          <>
            {list}
            {count > limit && (
              <Button label={t('显示更多', 'Show more')} onPress={() => more((n) => n + 64)} variant="plain" />
            )}
            {!all.length && (
              <Text style={[status, { textAlign: 'center', marginTop: 24 }]}>
                {term
                  ? t('没有匹配的项目或对话', 'No matching projects or chats')
                  : t('这台电脑还没有项目和对话', 'No projects or chats on this computer')}
              </Text>
            )}
            {!!all.length && (
              <Text style={[status, { fontSize: 13, paddingTop: 16 }]}>
                {t(
                  '复制分组和问答正文。文件和记忆可在“资料同步”中单独选择。',
                  'Copies folders and chat text. Choose files and memories separately in Library & sync.',
                )}
              </Text>
            )}
          </>
        )}
      </View>
    </Sheet>
  )
}
