import { corners } from './corners'
import React, { useMemo, useSyncExternalStore } from 'react'
import { SectionList, StyleSheet, Text, View } from 'react-native'
import { ArrowUpRight, Clock, RefreshCw, SquarePen } from 'lucide-react-native'
import { mobile, type Host } from '../core'
import type { Thread } from '../core/types'
import { routesOf } from '../core/devices'
import { stamp, type Target } from './flow'
import { row, useColors } from './phoneKit'
import { useKit } from './kit'
import { MotionPress as Pressable } from './phoneMotion'
import { makeWorkSnapshot, savedTarget, type SavedWork } from './savedWork'

export function useSavedWork(host?: Host) {
  const key = host?.key,
    peer = host?.hostKeyId,
    env = host?.environmentId
  const read = useMemo(() => {
    const snapshot = makeWorkSnapshot()
    return () =>
      snapshot(
        key
          ? routesOf(mobile.snapshot()).find(
              (h) => h.key === key && h.hostKeyId === peer && h.environmentId === env,
            )
          : undefined,
      )
  }, [key, peer, env])
  return useSyncExternalStore(mobile.subscribe, read)
}

// Only display a thread whose editor still has local work. This is not
// an offline directory or search, and no remote actions are offered here.
export function ComputerDrafts({
  host,
  sections,
  work,
  waiting,
  retry,
  go,
}: {
  host: Host
  sections: { key: string; data: Thread[] }[]
  work: SavedWork
  waiting: boolean
  retry: () => void
  go: (target: Target) => void
}) {
  const { t, feedback } = useKit()
  const c = useColors()
  return (
    <SectionList<Thread>
      style={{ flex: 1 }}
      contentContainerStyle={{ paddingTop: 12, paddingHorizontal: 18, paddingBottom: 118 }}
      sections={sections}
      stickySectionHeadersEnabled={false}
      renderSectionHeader={({ section }) => section.key === 'bots' ? (
        <Text accessibilityRole="header" style={{ color: c.sub, fontSize: 14, fontWeight: '500', paddingVertical: 9 }}>
          {t('数字员工暂存', 'Saved Bot chats')}
        </Text>
      ) : null}
      keyExtractor={(item) => item.id}
      ListHeaderComponent={
        <View style={[row, { gap: 12, paddingBottom: 9 }]}>
          <Text style={{ color: c.sub, fontSize: 14, flex: 1, fontWeight: '500' }}>
            {t('本机暂存', 'Saved on this device')}
          </Text>
          <Pressable
            accessibilityRole="button"
            disabled={waiting}
            onPress={retry}
            style={({ pressed }) => [
              row,
              { gap: 5, minHeight: 44, paddingHorizontal: 5, opacity: pressed ? 0.6 : 1 },
            ]}
          >
            <RefreshCw size={15} color={waiting ? c.sub : c.blue} />
            <Text style={{ fontSize: 14, color: waiting ? c.sub : c.blue, fontWeight: '500' }}>
              {waiting ? t('正在连接', 'Connecting…') : t('重新连接', 'Reconnect')}
            </Text>
          </Pressable>
        </View>
      }
      renderItem={({ item }) => {
        const kind = work.get(item.id)
        const Icon = kind === 'draft' ? SquarePen : Clock
        const color = kind === 'review' ? c.warning : c.blue
        return (
          <Pressable
            accessibilityRole="button"
            onPress={() => {
              feedback('select')
              go(savedTarget(host, item.id))
            }}
            style={({ pressed }) => ({
              paddingHorizontal: 15,
              paddingVertical: 15,
              borderRadius: corners.card,
              backgroundColor: c.surface,
              opacity: pressed ? 0.68 : 1,
              borderColor: c.line,
              borderWidth: StyleSheet.hairlineWidth,
              marginBottom: 10,
              gap: 9,
            })}
          >
            <View style={[row, { gap: 7 }]}>
              <Icon color={color} size={16} />
              <Text style={{ color, fontWeight: '500', fontSize: 13, flex: 1 }}>
                {kind === 'review'
                  ? t('待确认', 'Review before sending')
                  : kind === 'queued'
                    ? t('等待连接', 'Waiting for connection')
                    : t('继续编辑', 'Continue editing')}
              </Text>
              <ArrowUpRight color={c.sub} size={17} />
            </View>
            <Text style={{ fontSize: 17, color: c.text, fontWeight: '600' }} numberOfLines={2}>
              {item.title || t('新对话', 'New chat')}
            </Text>
          </Pressable>
        )
      }}
      ListFooterComponent={
        host.lastSync ? (
          <Text style={{ color: c.sub, fontSize: 12, marginTop: 4 }}>
            {t('上次同步 ', 'Last synced ') + stamp(host.lastSync)}
          </Text>
        ) : undefined
      }
    />
  )
}
