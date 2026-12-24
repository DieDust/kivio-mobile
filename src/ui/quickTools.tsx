import { corners } from './corners'
import { MotionPress as Pressable } from './phoneMotion'
import { useCallback, useDeferredValue, useMemo, useState } from 'react'
import { ScrollView, StyleSheet, View } from 'react-native'
import { FileDiff, FolderOpen, Monitor, Search, Terminal, X } from 'lucide-react-native'
import { mobile, type Host } from '../core'
import { currentDirectory, useDirectory, useFlow, useAction, deviceStatus } from './flow'
import {
  Button,
  DelayedSpinner,
  Empty,
  Header,
  Row,
  SearchToggle,
  Txt,
  useKit,
  useReadingExtraPad,
} from './kit'
import { DirectoryList } from './directoryList'
import { useRefresh } from './home'
import type { DesktopTool } from './phoneRemote'
import {
  openToolRow,
  retryToolHost,
  toolAvailability,
  toolHostId,
  toolHosts,
  toolRows,
  toolsAvailable,
  type ToolRow,
} from './quickAccess'

// Keep the same touch target for each computer through reconnect, sync and
// loss of access. A device control filters chats or reconnects. It never opens
// a tool or executes a command, including if the connection changes mid-tap.
function ComputerButton({
  host,
  tool,
  selected,
  filter,
  multiple,
}: {
  host: Host
  tool: DesktopTool
  selected: boolean
  filter: (id?: string) => void
  multiple: boolean
}) {
  const { open } = useFlow()
  const { c, t, feedback } = useKit()
  const { run, busy } = useAction()
  const id = toolHostId(host)
  const state = toolAvailability(host, tool)
  const ready = state === 'available'
  const loading = state === 'connecting' || busy
  const name = host.label || host.machine
  const status = loading
    ? host.status === 'online'
      ? t('同步中', 'Syncing')
      : t('正在连接', 'Connecting')
    : state === 'offline'
      ? t('离线 · 重连', 'Offline · Retry')
      : state === 'readOnly'
        ? t('需完全访问', 'Needs full access')
        : deviceStatus(host, t)
  const press = () => {
    const current = currentDirectory().hosts
    const live = current.find((h) => toolHostId(h) === id)
    if (!live || state !== toolAvailability(live, tool)) return
    feedback('select')
    if (ready) {
      if (multiple) filter(selected ? undefined : id)
      return
    }
    if (state === 'offline') {
      const key = retryToolHost(current, host)
      if (key) run(() => mobile.retry(key))
      return
    }
    if (!loading) open({ name: 'device', hostId: host.key })
  }
  const passive = ready && !multiple
  return (
    <Pressable
      accessibilityRole={passive ? 'text' : 'button'}
      accessibilityLabel={name + ' · ' + status}
      accessibilityHint={
        ready && multiple
          ? selected
            ? t('取消筛选', 'Clear filter')
            : t('只看这台电脑', 'Only show this computer')
          : undefined
      }
      accessibilityState={{ selected, busy: loading }}
      onPress={press}
      disabled={loading || passive}
      style={({ pressed }) => ({
        flex: 1,
        minWidth: multiple ? 148 : 0,
        minHeight: 52,
        flexDirection: 'row',
        paddingHorizontal: 12,
        paddingVertical: 8,
        gap: 10,
        alignItems: 'center',
        borderRadius: corners.pill,
        backgroundColor: selected ? c.soft : pressed ? c.hover : c.surface,
        borderWidth: StyleSheet.hairlineWidth,
        borderColor: selected ? c.accent : c.border,
      })}
    >
      <Monitor size={18} color={selected ? c.accent : c.secondary} strokeWidth={1.7} />
      <View style={{ flex: 1, gap: 2 }}>
        <Txt
          numberOfLines={1}
          ellipsizeMode="middle"
          style={{ fontSize: 14, fontWeight: '600', color: selected ? c.accent : c.text }}
        >
          {name}
        </Txt>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: 5 }}>
          {ready && !loading && (
            <View style={{ width: 6, height: 6, borderRadius: corners.pill, backgroundColor: c.success }} />
          )}
          <Txt
            numberOfLines={1}
            kind="meta"
            style={{ flexShrink: 1, color: ready || loading ? c.muted : c.accent }}
          >
            {status}
          </Txt>
        </View>
      </View>
      {loading ? (
        <DelayedSpinner color={c.accent} />
      ) : selected && ready ? (
        <X size={16} color={c.accent} />
      ) : null}
    </Pressable>
  )
}

const key = (item: ToolRow) => item.key
export function QuickTools({ tool }: { tool: DesktopTool }) {
  const { hosts } = useDirectory()
  const { back, open, tab } = useFlow()
  const { t, notice } = useKit()
  const [search, set] = useState<string | null>(null)
  const query = useDeferredValue(search?.trim() || '')
  const pad = useReadingExtraPad()
  const refresh = useRefresh()
  const [choice, filter] = useState<string>()
  const devices = useMemo(() => toolHosts(hosts), [hosts])
  const selected = devices.length > 1 ? devices.find((h) => h.id === choice) : undefined
  const targets = useMemo(() => (selected ? [selected.host] : hosts), [hosts, selected])
  const rows = useMemo(() => toolRows(targets, tool, query), [targets, tool, query])
  const ready = targets.some((h) => toolsAvailable(h, tool))
  const terminal = tool === 'terminal'
  const title = terminal
    ? t('电脑终端', 'Computer terminal')
    : tool === 'files'
      ? t('项目文件', 'Project files')
      : t('当前改动', 'Current changes')
  const icon = terminal ? Terminal : tool === 'files' ? FolderOpen : FileDiff
  const renderItem = useCallback(
    ({ item }: { item: ToolRow }) => (
      <Row
        icon={icon}
        title={item.title || t('未命名对话', 'Untitled chat')}
        subtitle={[item.device, item.detail].filter(Boolean).join(' · ')}
        chevron
        onPress={() => {
          const page = openToolRow(currentDirectory().hosts, item, tool)
          if (page) open(page)
          else notice(t('连接或对话已变化，请重新选择。', 'The connection or chat changed. Choose again.'))
        }}
      />
    ),
    [tool, icon, t, open, notice],
  )
  return (
    <>
      <Header
        title={title}
        onBack={back}
        right={<SearchToggle value={search} change={set} />}
        search={{
          value: search,
          onChange: set,
          placeholder: t('搜索电脑、项目或对话', 'Computer, project or chat'),
        }}
      />
      {devices.length > 0 && (
        <View style={{ paddingHorizontal: pad }}>
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{
              flexGrow: 1,
              paddingHorizontal: 16,
              paddingTop: 6,
              paddingBottom: 12,
              gap: 8,
            }}
          >
            {devices.map(({ id, host }) => (
              <ComputerButton
                key={id}
                host={host}
                tool={tool}
                selected={id === selected?.id}
                multiple={devices.length > 1}
                filter={filter}
              />
            ))}
          </ScrollView>
        </View>
      )}
      <DirectoryList
        filter={selected ? selected.id + query : query}
        refreshControl={refresh}
        contentContainerStyle={{ paddingHorizontal: pad, paddingBottom: 28 }}
        data={rows}
        keyExtractor={key}
        renderItem={renderItem}
        ListEmptyComponent={
          query && ready ? (
            <Empty icon={Search} title={t('没有匹配结果', 'No matches')}>
              <Button variant="plain" label={t('清空搜索', 'Clear search')} onPress={() => set('')} />
            </Empty>
          ) : ready ? (
            <Empty
              icon={icon}
              title={t('暂无可用对话', 'No available chats')}
              body={t(
                '在项目里开始一次对话，就能从这里打开它的工作区。',
                'Start a conversation in a project to open its workspace here.',
              )}
            >
              <Button label={t('查看项目', 'View projects')} onPress={() => tab('Workspace')} />
            </Empty>
          ) : selected ? (
            <Empty icon={Monitor} title={selected.host.label || selected.host.machine}>
              <Button
                variant="plain"
                label={t('查看全部电脑', 'Show all computers')}
                onPress={() => filter(undefined)}
              />
            </Empty>
          ) : !hosts.length ? (
            <Empty icon={Monitor} title={t('还未连接电脑', 'No paired computers')}>
              <Button label={t('连接电脑', 'Connect a computer')} onPress={() => tab('Home')} />
            </Empty>
          ) : undefined
        }
      />
    </>
  )
}
