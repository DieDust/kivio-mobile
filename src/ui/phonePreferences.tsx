import { useState } from 'react'
import { Text, useWindowDimensions, View } from 'react-native'
import {
  Clock,
  Moon,
  Smartphone,
  ListChecks,
  Sparkles,
  PanelLeft,
  SlidersHorizontal,
  type LucideIcon,
} from 'lucide-react-native'
import { LanguageMenu } from './languageMenu'
import { Segments, Toggle, useKit } from './kit'
import { Group, Item, row, useColors } from './phoneKit'
import { ReplyEditor } from './replyBar'
import { skinName } from './desktopPalette'
export function FollowUpChoices({ close }: { close: () => void }) {
  const { t, settings, change } = useKit()
  const c = useColors()
  const select = (followUp: 'queue' | 'guide') => {
    change({ followUp })
    close()
  }
  return (
    <Group>
      <Item
        icon={ListChecks}
        title={t('排队', 'Queue')}
        sub={t('等任务完成后，按发送顺序执行', 'Send in order after the current task finishes')}
        selected={settings.followUp !== 'guide'}
        onPress={() => select('queue')}
      />
      <Item
        icon={Sparkles}
        title={t('引导', 'Guide')}
        sub={t(
          '优先补充当前任务，电脑不支持时保留排队。',
          'Guide the current task. Queue the message if guidance is unavailable.',
        )}
        selected={settings.followUp === 'guide'}
        onPress={() => select('guide')}
      />
      <Text style={{ color: c.sub, fontSize: 13, lineHeight: 20, padding: 12 }}>
        {t('长按发送可临时换一种方式。', 'Hold Send to switch modes for one message.')}
      </Text>
    </Group>
  )
}

export function ReplySettings() {
  const { t } = useKit()
  const [open, setOpen] = useState(false)
  return (
    <>
      <Item icon={SlidersHorizontal} title={t('回复操作', 'Reply actions')} onPress={() => setOpen(true)} />
      {open && <ReplyEditor switchable close={() => setOpen(false)} />}
    </>
  )
}

function PreferencePicker({
  icon: Icon,
  label,
  labels,
  index,
  choose,
  cell,
  minCell,
}: {
  icon: LucideIcon
  label: string
  labels: string[]
  index: number
  choose: (index: number) => void
  cell: number
  minCell: number
}) {
  const c = useColors()
  const { width, fontScale } = useWindowDimensions()
  const [space, setSpace] = useState(Math.min(width, 680) - 62)
  const preferred = 8 + labels.length * Math.ceil(cell * Math.max(1, fontScale))
  const caption = 33 + (label.length > 8 ? label.length * 8.4 : label.length * 16) * fontScale
  const stacked = preferred + caption + 12 > space
  const controlWidth = stacked ? space : preferred
  return (
    <View
      onLayout={({ nativeEvent }) => setSpace(Math.max(0, nativeEvent.layout.width - 30))}
      style={{
        borderBottomWidth: 0.5,
        borderColor: c.line,
        minHeight: 56,
        paddingHorizontal: 15,
        gap: stacked ? 7 : 10,
        paddingVertical: stacked ? 11 : 8,
        ...(!stacked ? row : {}),
      }}
    >
      <View style={[row, { gap: 11, ...(!stacked && { flex: 1 }) }]}>
        <Icon size={18} color={c.sub} strokeWidth={1.8} />
        <Text style={{ fontSize: 15.5, fontWeight: '500', color: c.text, flexShrink: 1 }}>{label}</Text>
      </View>
      <View style={{ width: controlWidth, maxWidth: '100%' }}>
        <Segments
          variant="pill"
          noMargin
          index={index}
          items={labels}
          onChange={choose}
          preference={{ label, width: controlWidth, minWidth: minCell }}
        />
      </View>
    </View>
  )
}

export function GeneralSettings({ left, choose, appearance }: {
  left: boolean
  choose: (side: 'left' | 'right') => void
  appearance: () => void
}) {
  const { t, settings, change } = useKit()
  const resumeLabel = t('启动时回到上次页面', 'Resume where I left off')
  const hapticsLabel = t('触感反馈', 'Haptics')
  const resume = () => change({
    resume: !settings.resume, phoneHome: settings.resume ? undefined : 'settings', workspace: undefined
  })
  const haptics = () => change({ haptics: !settings.haptics })
  return (
    <Group title={t('通用', 'General')}>
      <LanguageMenu inset={15} />
      <ReplySettings />
      <Item icon={Clock} title={resumeLabel} onPress={resume}
        right={<Toggle accessibilityLabel={resumeLabel} value={settings.resume} onValueChange={resume} />} />
      <Item icon={Moon} title={t('外观与主题', 'Appearance')} value={skinName(settings.skin, t)} onPress={appearance}/>
      <DockSide left={left} choose={choose} />
      <Item icon={Smartphone} title={hapticsLabel} onPress={haptics}
        right={<Toggle accessibilityLabel={hapticsLabel} value={settings.haptics} onValueChange={haptics} />} />
    </Group>
  )
}

export function DockSide({ left, choose }: { left: boolean; choose: (side: 'left' | 'right') => void }) {
  const { t } = useKit()
  return (
    <PreferencePicker
      icon={PanelLeft}
      label={t('对话胶囊位置', 'Chat dock')}
      labels={[t('左', 'Left'), t('右', 'Right')]}
      cell={56}
      minCell={44}
      index={left ? 0 : 1}
      choose={(next) => choose(next === 0 ? 'left' : 'right')}
    />
  )
}
