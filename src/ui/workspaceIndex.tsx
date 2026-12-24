import { corners } from './corners'
import React, { useMemo, useState } from 'react'
import { Keyboard, ScrollView, StyleSheet, Text, View } from 'react-native'
import { Check, Folder, Layers, MessagesSquare, Monitor, Settings2 } from 'lucide-react-native'
import { useDirectory, deviceStatus } from './flow'
import { useKit, SearchBar } from './kit'
import { Icon, row, useColors } from './phoneKit'
import { MotionPress } from './pressMotion'
import { defaultPlace, workspaceCounts, workspaceIndexChange, workspaceSections, type Place } from './phonePlaces'
import { useTypingViewport } from './keyboardView'

/** The left pane of the computer tab is scoped to linked workspaces.
 * The phone chat drawer (and its drafts) belongs to the Chat tab. */
export function WorkspaceIndex({ manage }: { manage: () => void }) {
  const { hosts } = useDirectory()
  const { settings, change, t, feedback } = useKit()
  const c = useColors()
  const [term, filter] = useState('')
  const selected = settings.workspace ?? defaultPlace(hosts)
  const all = t('全部对话', 'All chats')
  const count = hosts.reduce(
    (n, h) =>
      n + 1 + (h.status === 'online' && h.directoryReady !== false ? h.projects.length + h.sets.length : 0),
    0,
  )
  const many = count > 7
  const counts = useMemo(() => new Map(hosts.map(host => [host, workspaceCounts(host)])), [hosts])
  const sections = useMemo(() => workspaceSections(hosts, all, term), [hosts, all, term])
  const { usable } = useTypingViewport()
  const compact = (usable ?? Infinity) < 310 && (many || !!term)
  return (
    <View style={{ flex: 1 }}>
      {!compact && (
        <View style={[row, { height: 68, justifyContent: 'space-between', marginHorizontal: 16 }]}>
          <Text style={{ fontSize: 20, fontWeight: '600', color: c.text }}>{t('工作区', 'Workspaces')}</Text>
          <Icon icon={Settings2} width={40} label={t('管理连接', 'Manage connections')} onPress={manage} />
        </View>
      )}
      {(many || !!term) && (
        <View style={{ marginHorizontal: 13 }}>
          <SearchBar value={term} onChange={filter} placeholder={t('搜索工作区', 'Find workspace')} noMargin />
        </View>
      )}
      <ScrollView
        style={{ flex: 1 }}
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={{ paddingHorizontal: 11, paddingBottom: 22 }}
      >
        {!hosts.length && (
          <Text onPress={manage} style={{ padding: 10, color: c.blue }}>
            {t('连接电脑', 'Connect a computer')}
          </Text>
        )}
        {!!hosts.length && !sections.length && (
          <Text style={{ margin: 16, textAlign: 'center', color: c.sub, fontSize: 14 }}>
            {t('没有匹配的工作区', 'No matching workspaces')}
          </Text>
        )}
        {sections.map(({ host, online, items }) => {
          const label = host.label || host.machine
          const countFor = counts.get(host)
          const list = (at: Place, name: string) => {
            const Glyph = at.kind === 'set' ? Layers : at.kind === 'all' ? MessagesSquare : Folder
            const next = workspaceIndexChange(at, selected, settings.computerDirectory)
            const current = !next
            const n = countFor?.(at) ?? 0
            return (
              <MotionPress
                key={JSON.stringify([at.kind, at.id])}
                accessibilityRole="button"
                accessibilityState={{ selected: current }}
                onPress={() => {
                  Keyboard.dismiss()
                  feedback('select')
                  if (next) change(next)
                }}
                style={({ pressed }) => [
                  row,
                  {
                    minHeight: 48,
                    paddingHorizontal: 13,
                    paddingVertical: 9,
                    gap: 11,
                    backgroundColor: pressed ? c.pill : current ? c.paper : 'transparent',
                    borderRadius: corners.field,
                  },
                ]}
              >
                <Glyph size={17} color={current ? c.blue : c.secondary} />
                <Text
                  numberOfLines={2}
                  style={{
                    fontSize: 14.5,
                    color: current ? c.blue : c.text,
                    fontWeight: current ? '600' : '500',
                    flex: 1,
                  }}
                >
                  {name}
                </Text>
                {current ? (
                  <Check size={16} color={c.blue} />
                ) : (
                  !!n && <Text style={{ fontSize: 12, color: c.sub }}>{n}</Text>
                )}
              </MotionPress>
            )
          }
          return (
            <View key={host.key} style={{ gap: 3, marginBottom: 21 }}>
              <View
                style={[
                  row,
                  {
                    gap: 8,
                    marginHorizontal: 11,
                    paddingVertical: 11,
                    borderTopWidth: StyleSheet.hairlineWidth,
                    borderColor: c.line,
                  },
                ]}
              >
                <Monitor size={17} color={c.secondary} />
                <Text
                  numberOfLines={1}
                  style={{ flex: 1, color: c.secondary, fontWeight: '600', fontSize: 13.5 }}
                >
                  {label}
                </Text>
                <View
                  style={{ width: 6, height: 6, borderRadius: corners.pill, backgroundColor: online ? c.success : c.sub }}
                />
                <Text numberOfLines={1} style={{ color: c.secondary, fontSize: 12, maxWidth: '36%' }}>
                  {deviceStatus(host, t)}
                </Text>
              </View>
              {items.map(({ at, name }) => list(at, name))}
            </View>
          )
        })}
      </ScrollView>
    </View>
  )
}
