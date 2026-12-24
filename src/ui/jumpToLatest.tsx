import { corners } from './corners'
import { memo, useCallback, useEffect, useMemo } from 'react'
import { Animated, StyleSheet, View } from 'react-native'
import { FocusablePressable as Pressable } from './gestures'
import { ArrowDown } from 'lucide-react-native'
import { styles, useKit, usePresence, useScalePress } from './kit'

// Shared by conversations on this phone and a paired computer.
export const JumpToLatest = memo(function JumpToLatest({
  visible,
  hasUnread,
  jumpLabel,
  onJumpLatest,
  onHidden,
}: {
  visible: boolean
  hasUnread: boolean
  jumpLabel: string
  onJumpLatest: () => void
  onHidden?: () => void
}) {
  const { c, feedback, reduceMotion } = useKit()
  const presence = usePresence(visible, reduceMotion, { animateOnMount: true })
  const spring = useScalePress(reduceMotion, 0.94)
  useEffect(() => {
    if (!visible && !presence.mounted) onHidden?.()
  }, [visible, presence.mounted, onHidden])

  const handlePress = useCallback(() => {
    feedback('select')
    onJumpLatest()
  }, [feedback, onJumpLatest])

  const translateY = useMemo(
    () => presence.progress.interpolate({ inputRange: [0, 1], outputRange: [10, 0] }),
    [presence.progress],
  )
  const scale = useMemo(
    () =>
      Animated.multiply(
        presence.progress.interpolate({ inputRange: [0, 1], outputRange: [0.92, 1] }),
        spring.scale,
      ),
    [presence.progress, spring.scale],
  )

  if (!presence.mounted) return null

  return (
    <Animated.View
      pointerEvents={visible ? 'box-none' : 'none'}
      style={{
        position: 'absolute',
        bottom: 10,
        alignSelf: 'center',
        zIndex: 12,
        opacity: presence.progress,
        transform: [{ translateY }, { scale }],
      }}
    >
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={jumpLabel}
        hitSlop={{ top: 6, bottom: 6, left: 6, right: 6 }}
        onPressIn={spring.onPressIn}
        onPressOut={spring.onPressOut}
        onPress={handlePress}
        style={({ pressed }) => [
          styles.centered,
          {
            width: 36,
            height: 36,
            borderRadius: corners.pill,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : c.elevated,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
            boxShadow: `0 2px 10px ${c.shadow}`,
          },
        ]}
      >
        <ArrowDown size={17} strokeWidth={2.05} color={c.text} />
        {hasUnread && (
          <View
            pointerEvents="none"
            style={{
              position: 'absolute',
              top: 5,
              right: 5,
              width: 6,
              height: 6,
              borderRadius: corners.pill,
              backgroundColor: c.accent,
            }}
          />
        )}
      </Pressable>
    </Animated.View>
  )
})
