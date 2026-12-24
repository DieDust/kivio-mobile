import { useEffect, useState } from 'react'
import { StyleSheet, Text, View, processColor, type ViewProps } from 'react-native'
import Svg, { Defs, Pattern, Circle, Rect } from 'react-native-svg'
import { LivingBot } from './botMotion'
export { LivingBot } from './botMotion'
import { requireNativeViewManager } from 'expo-modules-core'
import { phone } from '../../modules/kivio-agent'
import { useKit } from './kit'

const PhonePaper = phone
  ? requireNativeViewManager<ViewProps & { paperInk: number }>('KivioAgent', 'PhonePaper')
  : null

const greetings = ['想让我做什么？', '今天想聊点什么？', '想从哪里开始？']

export function ChatPaper() {
  const { c, dark } = useKit()
  return PhonePaper ? (
    <PhonePaper
      style={StyleSheet.absoluteFill}
      pointerEvents="none"
      importantForAccessibility="no"
      paperInk={(Number(processColor(c.muted)) & 0xffffff) | ((dark ? 41 : 33) << 24)}
    />
  ) : (
    <View style={StyleSheet.absoluteFill} pointerEvents="none" accessibilityElementsHidden>
      <Svg width="100%" height="100%">
        <Defs>
          <Pattern id="kivioPaper" width={20} height={20} patternUnits="userSpaceOnUse">
            <Circle cx={10} cy={10} r={0.82} fill={c.muted} opacity={dark ? 41 / 255 : 33 / 255} />
          </Pattern>
        </Defs>
        <Rect width="100%" height="100%" fill="url(#kivioPaper)" />
      </Svg>
    </View>
  )
}

export function ChatGreeting({ bot, mascot, portrait, inline = false, visible = true }: {
  bot?: string; mascot?: string; portrait?: string; inline?: boolean; visible?: boolean
}) {
  const { c, reduceMotion, t } = useKit()
  const [index, rotate] = useState(0)
  useEffect(() => {
    if (reduceMotion || bot || !visible) return
    const timer = setInterval(() => rotate((v) => v + 1), 70000)
    return () => clearInterval(timer)
  }, [bot, reduceMotion, visible])
  function poke() {
    rotate((v) => v + 1)
  }

  return (
    <View
      style={{
        flexDirection: inline ? 'row' : 'column',
        alignItems: 'center',
        gap: inline ? 10 : 15,
        paddingHorizontal: 12,
        maxWidth: '100%',
      }}
    >
      <LivingBot size={inline ? 34 : 60} visible={visible} mascot={mascot} portrait={portrait}
        accessibleLabel={bot ? t(`跟${bot}打招呼`,`Say hi to ${bot}`) : t('更换问候','Change greeting')}
        onTap={poke} />
      <Text onPress={bot ? undefined : poke}
        numberOfLines={inline ? 1 : 2}
        style={{
          color: c.text,
          fontWeight: '500',
          flexShrink: 1,
          fontSize: inline ? 19 : 23,
          letterSpacing: -0.4,
          textAlign: 'center',
        }}
      >
        {bot ||
          t(
            greetings[index % greetings.length],
            ['What can I do for you?', 'What’s on your mind?', 'Where shall we start?'][
              index % greetings.length
            ],
          )}
      </Text>
    </View>
  )
}
