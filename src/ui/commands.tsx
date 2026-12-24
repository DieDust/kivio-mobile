import { corners } from './corners'
import { createContext, useContext, useDeferredValue, useEffect, useMemo, useRef, useState } from 'react'
import { Platform, StyleSheet, View, useWindowDimensions } from 'react-native'
import { ArrowUpRight, Command, Laptop, MessageSquare, Search } from 'lucide-react-native'
import { navigationGlyphs } from './glyphs'
import { mobile } from '../core'
import { stage } from '../stage'
import { type Destination, findCommands } from './commandSearch'
import { useDirectory, type Page } from './flow'
import { BotFace, resolveEntryBot } from './home'
import { Button, Empty, IconButton, Row, SearchBar, Section, Sheet, Txt, styles, useKit, useLayoutMetrics } from './kit'

export const CommandContext = createContext<
  (button?: React.ElementRef<typeof View> | null, viaKeyboard?: boolean) => void
>(() => {})
export function CommandButton() {
  const { t } = useKit()
  const open = useContext(CommandContext)
  return <IconButton icon={Command} label={t('快速前往', 'Quick switcher')} onPress={() => open()} />
}

export function Commands({
  close,
  navigate,
  context,
  instant = false,
}: {
  context?: Page
  close: () => void
  navigate: (destination: Destination) => void
  instant?: boolean
}) {
  const { c, t, feedback } = useKit()
  const { rail } = useLayoutMetrics()
  const { hosts } = useDirectory()
  const { width, height, fontScale } = useWindowDimensions()
  const compact = width / fontScale < 300 || height / fontScale < 470
  const showShortcut = width >= 600 && !compact
  const [input, change] = useState('')
  const [activeIndex, setActiveIndex] = useState(0)
  const query = useDeferredValue(input)
  const choices = useMemo(
    () => findCommands(hosts, query, t, stage >= 2, context),
    [hosts, query, t, context],
  )
  const choosing = useRef(false)
  const restore = useRef(false)
  const choose = (to: Destination) => {
    if (choosing.current) return
    choosing.current = true
    feedback('select')
    close()
    navigate(to)
  }
  const hasQuery = !!query.trim()
  const actions = useMemo(
    () => (hasQuery ? [] : choices.filter((x) => !x.detail)),
    [choices, hasQuery],
  )
  const list = hasQuery ? choices : actions
  useEffect(() => {
    setActiveIndex(0)
  }, [query])
  const clampedIndex = list.length > 0 ? Math.min(activeIndex, list.length - 1) : 0
  return (
    <Sheet
      title={t('快速前往', 'Quick switcher')}
      instant={instant}
      restoreFocus={restore}
      close={() => {
        restore.current = true
        close()
      }}
      toolbar={
        <View style={{ paddingTop: 10 }}>
          <SearchBar
            autoFocus
            value={input}
            onChange={change}
            onKeyPress={({ nativeEvent: { key } }) => {
              if (!list.length) return
              if (key === 'ArrowDown') {
                setActiveIndex((prev) => (prev + 1) % list.length)
              } else if (key === 'ArrowUp') {
                setActiveIndex((prev) => (prev - 1 + list.length) % list.length)
              }
            }}
            onSubmit={() => {
              const items =
                input === query
                  ? list
                  : (() => {
                      const fresh = findCommands(hosts, input, t, stage >= 2, context)
                      return input.trim() ? fresh : fresh.filter((x) => !x.detail)
                    })()
              const picked = items[Math.min(clampedIndex, Math.max(0, items.length - 1))] ?? items[0]
              if (picked) choose(picked.destination)
            }}
            placeholder={t('搜功能、对话、Bot 或任务', 'Find actions, chats, bots or tasks')}
          />
          {showShortcut && (
            <View
              style={[
                styles.row,
                { paddingHorizontal: 20, paddingBottom: 6, justifyContent: 'space-between' },
              ]}
            >
              <Txt kind="meta">
                {rail > 0
                  ? t('↑↓ 选择 · ↵ 打开 · Esc 关闭', '↑↓ Navigate · ↵ Open · Esc Close')
                  : t('长按底部导航也能打开', 'Long press a navigation tab to open')}
              </Txt>
              <View
                style={{
                  paddingHorizontal: 7,
                  paddingVertical: 2,
                  borderRadius: corners.icon,
                  backgroundColor: c.surface,
                  borderWidth: StyleSheet.hairlineWidth,
                  borderColor: c.border,
                }}
              >
                <Txt kind="mono" style={{ fontSize: 11.5, lineHeight: 15, color: c.muted }}>
                  {Platform.OS === 'ios' ? '⌘K' : 'Ctrl+K'}
                </Txt>
              </View>
            </View>
          )}
        </View>
      }
    >
      {!hasQuery && list.length > 0 && <Section title={t('快捷操作', 'Quick actions')} />}
      {hasQuery && list.length > 0 && (
        <Section title={t('匹配结果', 'Matches')} count={list.length} />
      )}
      {!choices.length && (
        <Empty
          icon={Search}
          title={t('没有匹配项', 'No matches')}
          body={t('试试更短的名称或电脑名。', 'Try a shorter name or a computer name.')}
        >
          <Button
            variant="secondary"
            label={t('查看全部功能', 'Show all actions')}
            onPress={() => change('')}
          />
        </Empty>
      )}
      {list.map(({ destination, title, detail }, idx) => {
        const name = typeof destination === 'string' ? destination : destination.name
        const matchedBot =
          typeof destination === 'object'
            ? destination.name === 'bot'
              ? hosts.find((h) => h.key === destination.hostId)?.bots.find((b) => b.id === destination.id)
              : destination.name === 'chat'
                ? (() => {
                    const h = hosts.find((item) => item.key === destination.hostId)
                    if (!h) return undefined
                    const thread = h.threads.find((th) => th.id === destination.conversationId)
                    return resolveEntryBot(h, { thread, cid: destination.conversationId })
                  })()
                : undefined
            : undefined
        return (
          <Row
            key={JSON.stringify(destination)}
            title={title}
            subtitle={detail}
            selected={showShortcut && idx === clampedIndex}
            leading={matchedBot ? <BotFace bot={matchedBot} size={24} /> : undefined}
            icon={
              matchedBot
                ? undefined
                : typeof destination === 'string'
                  ? navigationGlyphs[destination]
                  : name === 'chat'
                    ? MessageSquare
                    : name === 'bot'
                      ? navigationGlyphs.Bots
                      : name === 'task'
                        ? navigationGlyphs.Tasks
                        : name === 'device'
                          ? Laptop
                          : name === 'settings'
                            ? navigationGlyphs.Settings
                            : ArrowUpRight
            }
            disabled={query !== input}
            chevron={false}
            onIntent={
              typeof destination === 'object' && destination.name === 'chat'
                ? () => mobile.prefetch(destination.hostId, destination.conversationId)
                : undefined
            }
            onPress={() => choose(destination)}
          />
        )
      })}
    </Sheet>
  )
}
