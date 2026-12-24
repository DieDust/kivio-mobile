import React, { useRef } from 'react'
import { ScrollView, Text, View } from 'react-native'
import { useKit } from './kit'
import { MotionPress } from './phoneMotion'
import { row, useColors } from './phoneKit'
import type { DirectoryTab } from './phonePlaces'

export type { DirectoryTab } from './phonePlaces'

/** Shared by local and remote histories. Only the category is switched here.
 * The computer picker and the workspace target have separate lifetimes. */
export function DirectoryTabs({
  value,
  onChange,
  compact = false,
  children,
}: {
  value: DirectoryTab
  onChange: (next: DirectoryTab) => void
  compact?: boolean
  children?: React.ReactNode
}) {
  const { t, reduceMotion } = useKit()
  const c = useColors()
  const scroll = useRef<React.ElementRef<typeof ScrollView>>(null)
  const viewport = useRef(0)
  const positions = useRef(new Map<DirectoryTab, { x: number; width: number }>())
  const entries = [
    ['recent', t('最近', 'Recent')],
    ['set', t('集', 'Sets')],
    ['project', t('项目', 'Projects')],
  ] as const
  function reveal(key: DirectoryTab) {
    const rect = positions.current.get(key)
    if (!rect || !viewport.current || key !== value) return
    const x = Math.max(0, rect.x + rect.width / 2 - viewport.current / 2)
    scroll.current?.scrollTo?.({ x, animated: !reduceMotion })
  }
  React.useEffect(() => reveal(value), [value, reduceMotion])
  return (
    <View style={[row, { minHeight: 46, paddingHorizontal: 10 }]}>
      <ScrollView
        horizontal
        keyboardShouldPersistTaps="handled"
        showsHorizontalScrollIndicator={false}
        bounces={false}
        style={{ flex: 1, minWidth: 0 }}
        contentContainerStyle={row}
        onLayout={({nativeEvent}) => {
          viewport.current = nativeEvent.layout.width
          reveal(value)
        }}
        onContentSizeChange={() => reveal(value)}
      >
        {entries.map(([id, title], i) => (
          <React.Fragment key={id}>
            {i > 0 && (
              <Text accessible={false} importantForAccessibility="no" style={{ color: c.sub, opacity: 0.52, fontSize: 15, fontWeight: '600' }}>/</Text>
            )}
            <MotionPress
              accessibilityRole="tab"
              accessibilityLabel={title}
              accessibilityState={{ selected: id === value }}
              onPress={() => { if (id !== value) onChange(id) }}
              onLayout={({nativeEvent}) => {
                positions.current.set(id, nativeEvent.layout)
                if (id === value) reveal(value)
              }}
              style={({ pressed }) => ({
                paddingHorizontal: compact ? 6 : 8,
                minWidth: 44, minHeight: 46, alignItems: 'center', justifyContent: 'center',
                opacity: pressed ? 0.5 : 1,
              })}
            >
              <Text numberOfLines={1} style={{
                fontSize: compact ? 15 : 16,
                fontWeight: id === value ? '700' : '500',
                color: id === value ? c.text : c.sub,
              }}>
                {title}
              </Text>
            </MotionPress>
          </React.Fragment>
        ))}
      </ScrollView>
      {children}
    </View>
  )
}
