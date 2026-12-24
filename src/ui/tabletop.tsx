import { corners } from './corners'
import React from 'react'
import { MotionPress as Pressable } from './phoneMotion'
import { Keyboard, ScrollView, Text, View } from 'react-native'
import {
  Bot,
  FolderOpen,
  ListChecks,
  MessageSquare,
  Monitor,
  Search,
  Settings,
  SquarePen,
  type LucideIcon,
} from 'lucide-react-native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { useDirectory, type Page, type TabName } from './flow'
import { useKeyboardOpen } from './keyboardView'
import { useKit, useWindowMetrics } from './kit'

export type TrayAction = {
  label: string
  onPress: () => void
  icon: LucideIcon
  detail?: string
  id?: string
}
type Section = { title: string; rows: TrayAction[] }

/** The hinge and IME are outside the active screen's layout. Reserving the
 * full height when the keyboard is up keeps both navigation and focus stable. */
export function Tabletop({
  primary,
  secondary,
  blocked,
}: {
  primary: Section
  secondary: Section
  blocked?: boolean
}) {
  const { c, feedback } = useKit()
  const keyboard = useKeyboardOpen()
  const { tray, width } = useWindowMetrics()
  const safe = useSafeAreaInsets()
  if (!tray) return null
  const visible = !keyboard && !blocked && tray.height - tray.gap - tray.bottom >= 125
  return (
    <View
      style={{ height: tray.height, paddingTop: tray.gap, backgroundColor: c.bg }}
      pointerEvents={visible ? 'auto' : 'none'}
    >
      {visible && (
        <ScrollView
          style={{ backgroundColor: c.surface }}
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{
            paddingLeft: safe.left + 22,
            paddingRight: safe.right + 22,
            paddingBottom: tray.bottom + 12,
            paddingTop: 16,
            flexDirection: width > 534 ? 'row' : 'column',
            gap: 22,
          }}
        >
          {[primary, secondary].map((section) => (
            <View key={section.title} style={width > 534 ? { flex: 1, minWidth: 0 } : undefined}>
              <Text
                style={{ color: c.muted, fontSize: 14, fontWeight: '600', paddingLeft: 4, marginBottom: 10 }}
              >
                {section.title}
              </Text>
              <View style={{ borderRadius: corners.card, backgroundColor: c.bg, overflow: 'hidden' }}>
                {section.rows.map(({ label, onPress, icon: Icon, detail, id }, index) => (
                  <Pressable
                    key={id || label}
                    accessibilityRole="button"
                    onPress={() => {
                      Keyboard.dismiss()
                      feedback('select')
                      onPress()
                    }}
                    style={({ pressed }) => ({
                      flexDirection: 'row',
                      alignItems: 'center',
                      gap: 14,
                      paddingHorizontal: 17,
                      minHeight: 58,
                      backgroundColor: pressed ? c.soft : 'transparent',
                    })}
                  >
                    <Icon size={20} color={c.accent} />
                    <View
                      style={{
                        flex: 1,
                        justifyContent: 'center',
                        minHeight: 58,
                        paddingVertical: 9,
                        borderTopWidth: index ? 0.5 : 0,
                        borderColor: c.border,
                      }}
                    >
                      <Text style={{ fontSize: 16, fontWeight: '500', color: c.text }} numberOfLines={1}>
                        {label}
                      </Text>
                      {!!detail && (
                        <Text style={{ fontSize: 12, color: c.muted, marginTop: 3 }} numberOfLines={1}>
                          {detail}
                        </Text>
                      )}
                    </View>
                  </Pressable>
                ))}
              </View>
            </View>
          ))}
        </ScrollView>
      )}
    </View>
  )
}

export function DesktopTabletop({
  open,
  go,
  search,
  compose,
}: {
  open: (p: Page) => void
  go: (name: TabName) => void
  search: () => void
  compose: () => void
}) {
  const { t } = useKit()
  const { hosts } = useDirectory()
  const available = hosts.filter((h) => h.status === 'online' && h.directoryReady !== false)
  const recent = available
    .flatMap((h) => h.threads.filter((chat) => !chat.archived).map((chat) => ({ h, chat })))
    .sort((a, b) => b.chat.updatedAt - a.chat.updatedAt)
    .slice(0, 4)
  const primary: TrayAction[] = [
    { label: t('搜索电脑内容', 'Search computers'), icon: Search, onPress: search },
    { label: t('项目', 'Projects'), icon: FolderOpen, onPress: () => go('Workspace') },
    { label: t('数字员工', 'Bots'), icon: Bot, onPress: () => go('Bots') },
    { label: t('任务', 'Tasks'), icon: ListChecks, onPress: () => go('Tasks') },
  ]
  const secondary: TrayAction[] = recent.map(({ h, chat }) => ({
    id: JSON.stringify([h.key, chat.id]),
    label: chat.title || t('未命名对话', 'Untitled'),
    detail: h.label,
    icon: MessageSquare,
    onPress: () => open({ name: 'chat', hostId: h.key, conversationId: chat.id }),
  }))
  const manage: TrayAction[] = [
    { label: t('扫码配对', 'Pair a computer'), icon: Monitor, onPress: () => open({ name: 'pair' }) },
    { label: t('设置', 'Settings'), icon: Settings, onPress: () => go('Settings') },
  ]
  if (available.some((h) => h.writable))
    primary.unshift({ label: t('新建对话', 'New chat'), icon: SquarePen, onPress: compose })
  return (
    <Tabletop
      primary={{ title: t('电脑协同', 'Computers'), rows: available.length ? primary : manage }}
      secondary={
        secondary.length
          ? { title: t('最近对话', 'Recent chats'), rows: secondary }
          : available.length
            ? { title: t('连接', 'Connection'), rows: manage }
            : {
                title: t('访问', 'Access'),
                rows: [
                  { label: t('账号登录', 'Sign in'), icon: Monitor, onPress: () => open({ name: 'link' }) },
                ],
              }
      }
    />
  )
}
