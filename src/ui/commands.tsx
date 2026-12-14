import { createContext, useContext, useDeferredValue, useMemo, useRef, useState } from 'react'
import { Platform, View, useWindowDimensions } from 'react-native'
import { ArrowUpRight, Command, MessageSquare, Search } from 'lucide-react-native'
import { navigationGlyphs } from './glyphs'
import { mobile } from '../core'
import { stage } from '../stage'
import { type Destination, findCommands } from './commandSearch'
import { useDirectory, type Page } from './flow'
import { Button, Empty, IconButton, Row, SearchBar, Sheet, Txt, useKit } from './kit'

export const CommandContext = createContext<(button?: React.ElementRef<typeof View> | null) => void>(
  () => {},
)
export function CommandButton() {
  const { t } = useKit()
  const open = useContext(CommandContext)
  return <IconButton icon={Command} label={t('快速前往', 'Quick switcher')} onPress={open} />
}

export function Commands({
  close,
  navigate,
  context,
}: {
  context?: Page
  close: () => void
  navigate: (destination: Destination) => void
}) {
  const { t, feedback } = useKit()
  const { hosts } = useDirectory()
  const { width, height, fontScale } = useWindowDimensions()
  const compact = width / fontScale < 300 || height / fontScale < 470
  const [input, change] = useState('')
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
  return (
    <Sheet
      title={
        t('快速前往', 'Quick switcher') + (compact ? '' : Platform.OS === 'ios' ? '   ⌘K' : '   Ctrl+K')
      }
      restoreFocus={restore}
      close={() => {
        restore.current = true
        close()
      }}
      toolbar={
        <View style={{ paddingTop: 12 }}>
          <SearchBar
            autoFocus
            value={input}
            onChange={change}
            onSubmit={() => {
              const first = (
                input === query ? choices : findCommands(hosts, input, t, stage >= 2, context)
              )[0]
              if (first) choose(first.destination)
            }}
            placeholder={t('搜功能、对话、Bot 或任务', 'Find actions, chats, bots or tasks')}
          />
        </View>
      }
    >
      {!query && !compact && (
        <Txt kind="meta" style={{ paddingHorizontal: 20, paddingVertical: 6 }}>
          {t('长按导航标签也能打开', 'Long press a navigation tab to open this list')}
        </Txt>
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
      {choices.map(({ destination, title, detail }) => {
        const name = typeof destination === 'string' ? destination : destination.name
        return (
          <Row
            key={JSON.stringify(destination)}
            title={title}
            subtitle={detail}
            icon={
              typeof destination === 'string'
                ? navigationGlyphs[destination]
                : name === 'chat'
                  ? MessageSquare
                  : name === 'bot'
                    ? navigationGlyphs.Bots
                    : name === 'task'
                      ? navigationGlyphs.Tasks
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
