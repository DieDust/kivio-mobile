import { useMemo, useState } from 'react'
import { FlatList, Text, TextInput, View } from 'react-native'
import {
  CalendarDays, ChevronsDownUp, ChevronsUpDown, Cloud, CloudDownload, Dot, Ellipsis,
  Folder, FolderOpen, Layers, Plus, Search, Settings, Sparkles, SquarePen, X,
} from 'lucide-react-native'
import type { ApplePrefs, AppleThread } from './applePreferences'
import { appleDirectory } from './appleDirectory'
import { DirectoryTabs } from './directoryTabs'
import { corners } from './corners'
import { useKit } from './kit'
import { Icon, row, useColors } from './phoneKit'
import { MotionPress } from './phoneMotion'

type Props = {
  prefs: ApplePrefs
  selected: string
  busy: boolean
  keyboard: boolean
  create: (folder?: string) => void
  open: (thread: AppleThread) => void
  manage: (thread: AppleThread) => void
  importCopies: () => void
  models: () => void
  skills: () => void
  tasks: () => void
  settings: () => void
}

export function AppleDrawer(props: Props) {
  const { prefs, selected, busy, keyboard, create, open, manage } = props
  const { t, settings, change, feedback } = useKit()
  const c = useColors()
  const tab = settings.localDirectory ?? 'recent'
  const [room, resize] = useState({ width: 320, height: 600 })
  const [query, search] = useState('')
  const [folded, fold] = useState(new Set<string>())
  const [temporary, adjust] = useState(new Set<string>())
  const finding = !!query.trim()
  const visible = finding ? temporary : folded
  const update = finding ? adjust : fold
  const { rows, folders, allClosed } = useMemo(
    () => appleDirectory(prefs, tab, query, visible, selected),
    [prefs, tab, query, visible, selected],
  )
  const filter = (s: string) => {
    search(s)
    adjust((old) => old.size ? new Set() : old)
  }
  const toggle = (keys: string[], collapse?: boolean) => {
    feedback('select')
    update((old) => {
      const next = new Set(old)
      for (const key of keys) {
        if (collapse ?? !old.has(key)) next.add(key)
        else next.delete(key)
      }
      return next
    })
  }
  const short = room.height < 356
  const compact = short && keyboard
  const shortcuts = !finding && !compact ? (
    <View style={[row, { marginHorizontal: short ? 1 : 13, padding: 4,
      marginBottom: 8, borderRadius: corners.card, backgroundColor: c.paper }]}>
      {([
        [Cloud, t('模型', 'Model'), props.models],
        [Sparkles, t('技能', 'Skills'), props.skills],
        [CalendarDays, t('定时任务', 'Schedules'), props.tasks],
      ] as const).map(([Glyph, label, press]) => (
        <MotionPress key={label} accessibilityRole="button" onPress={press}
          style={({ pressed }) => ({ flex: 1, gap: 5, minHeight: 48, paddingVertical: 9,
            alignItems: 'center', justifyContent: 'center', borderRadius: corners.field,
            backgroundColor: pressed ? c.pill : 'transparent' })}>
          <Glyph size={19} color={c.text} strokeWidth={1.8} />
          <Text numberOfLines={1} adjustsFontSizeToFit minimumFontScale={0.85}
            style={{ fontSize: 12.5, color: c.text, fontWeight: '500' }}>{label}</Text>
        </MotionPress>
      ))}
    </View>
  ) : undefined
  return (
    <View style={{ flex: 1 }} onLayout={(e) => resize(e.nativeEvent.layout)}>
      {!compact && (
        <View style={[row, { paddingHorizontal: 16, marginBottom: 10 }]}>
          <Text accessibilityRole="header" style={{ fontSize: 21, fontWeight: '700', flex: 1, color: c.text }}>Kivio</Text>
          <Icon icon={SquarePen} fill={c.paper} label={t('新建对话', 'New chat')} disabled={busy} onPress={() => create()} />
        </View>
      )}
      {!short && shortcuts}
      {(!compact || room.height >= 182) && (
        <DirectoryTabs value={tab} onChange={(localDirectory) => change({ localDirectory })}
          compact={short || room.width < 340}>
          {!!folders.length && (
            <Icon icon={allClosed ? ChevronsUpDown : ChevronsDownUp} width={40} size={18} color={c.sub}
              label={allClosed ? t('展开全部', 'Expand all') : t('收起全部', 'Collapse all')}
              onPress={() => toggle(folders, !allClosed)} />
          )}
          <Icon icon={CloudDownload} width={40} color={c.sub} label={t('导入对话与项目', 'Import chats & projects')}
            disabled={busy} onPress={props.importCopies} />
        </DirectoryTabs>
      )}
      <FlatList
        key={tab}
        data={rows}
        style={{ flex: 1 }}
        contentContainerStyle={{ paddingHorizontal: 12, paddingBottom: 18 }}
        keyboardShouldPersistTaps="handled"
        keyExtractor={(entry) => entry.key}
        initialNumToRender={16}
        windowSize={5}
        showsVerticalScrollIndicator={false}
        ListHeaderComponent={short ? shortcuts : undefined}
        ListEmptyComponent={
          <Text style={{ color: c.sub, textAlign: 'center', fontSize: 14, padding: 18 }}>
            {finding ? t('没有匹配结果', 'No matches')
              : tab === 'set' ? t('暂无集', 'No sets yet')
              : tab === 'project' ? t('暂无项目', 'No projects yet') : t('暂无对话', 'No chats yet')}
          </Text>
        }
        renderItem={({ item }) => {
          if (item.type === 'folder') {
            const { folder, count, expanded } = item
            const Glyph = folder.kind === 'set' ? Layers : expanded ? FolderOpen : Folder
            const add = () => create(folder.source)
            return (
              <View style={[row, { marginTop: 4 }]}>
                <MotionPress accessibilityRole="button" accessibilityState={{ expanded: count ? expanded : undefined }}
                  disabled={!count && busy} onPress={count ? () => toggle([item.key]) : add}
                  style={({ pressed }) => [row, { flex: 1, minHeight: 46, paddingLeft: 6, gap: 9, opacity: pressed ? 0.6 : 1 }]}>
                  <Glyph size={19} color={c.sub} />
                  <Text numberOfLines={1} ellipsizeMode="middle" style={{ flex: 1, fontSize: 15.5, color: c.text, fontWeight: '500' }}>
                    {folder.name}
                  </Text>
                  <Text style={{ color: c.sub, fontSize: 13 }}>{count}</Text>
                </MotionPress>
                <Icon icon={Plus} label={folder.name + t('，新建对话', ', new chat')} disabled={busy}
                  width={44} size={18} color={c.sub} onPress={add} />
              </View>
            )
          }
          if (item.type === 'more') return (
            <MotionPress accessibilityRole="button" accessibilityState={{ expanded: item.expanded }}
              onPress={() => toggle([item.key])}
              style={({ pressed }) => [row, { minHeight: 44, paddingLeft: 34, opacity: pressed ? 0.6 : 1 }]}>
              <Text style={{ fontSize: 13.5, color: c.blue }}>
                {item.expanded ? t('收起更多对话', 'Show fewer chats')
                  : t('显示其余 ' + item.count + ' 条对话', 'Show ' + item.count + ' more')}
              </Text>
            </MotionPress>
          )
          const th = item.thread
          const active = selected === th.id
          const name = [prefs.bots[th.bot]?.name, th.title].filter(Boolean).join(' · ') || t('新对话', 'New chat')
          const more = () => manage(th)
          return (
            <View style={[row, { borderRadius: corners.inset, backgroundColor: active ? c.tint : 'transparent' }]}>
              <MotionPress accessibilityRole="button" accessibilityState={{ selected: active }}
                disabled={busy} onPress={() => open(th)} onLongPress={more} delayLongPress={320}
                style={({ pressed }) => [row, { flex: 1, minHeight: 46, paddingLeft: 6, gap: 9, opacity: pressed ? 0.6 : 1 }]}>
                {tab !== 'recent' && <Dot size={19} strokeWidth={6} color={active ? c.blue : c.sub} opacity={active ? 1 : 0.52} />}
                <Text numberOfLines={1} style={{ flex: 1, color: active ? c.blue : c.text, fontSize: 15.5, fontWeight: active ? '600' : '400' }}>
                  {name}
                </Text>
              </MotionPress>
              <Icon icon={Ellipsis} label={name + t('，更多操作', ', more actions')} disabled={busy}
                width={44} color={c.sub} onPress={more} />
            </View>
          )
        }}
      />
      <View style={[row, { gap: 7, paddingHorizontal: 13, paddingTop: 8 }]}>
        <View style={[row, { flex: 1, paddingLeft: 12, gap: 7, backgroundColor: c.paper, borderRadius: corners.field }]}>
          <Search size={17} color={c.sub} />
          <TextInput
            autoCapitalize="none"
            autoCorrect={false}
            returnKeyType="search"
            accessibilityLabel={t('搜索对话', 'Search chats')}
            placeholder={tab === 'set' ? t('搜索集和对话', 'Search sets and chats')
              : tab === 'project' ? t('搜索项目和对话', 'Search projects and chats') : t('搜索对话', 'Search chats')}
            placeholderTextColor={c.sub}
            style={{ flex: 1, minHeight: 44, fontSize: 15, color: c.text }}
            value={query}
            onChangeText={filter}
          />
          {!!query && <Icon icon={X} label={t('清除搜索', 'Clear search')} width={40} size={16} onPress={() => filter('')} />}
        </View>
        <Icon icon={Settings} fill={c.paper} label={t('设置', 'Settings')} onPress={props.settings} />
      </View>
    </View>
  )
}
