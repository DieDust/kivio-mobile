import { corners, innerCorner } from './corners'
import React, { useEffect, useRef, useState } from 'react'
import { ScrollView, StyleSheet, Text, View } from 'react-native'
import { Check, ChevronDown, Languages } from 'lucide-react-native'
import { appLanguage, appLanguages } from './appLanguage'
import { useKit, useWindowMetrics } from './kit'
import { AnchorPopup, MotionPress } from './phoneMotion'
import type { AnchorRect } from './popupPlacement'

export function LanguageMenu({ inset = 0 }: { inset?: number }) {
  const { c, t, feedback, settings, change } = useKit()
  const { width, height, fontScale } = useWindowMetrics()
  const valueRef = useRef<React.ElementRef<typeof View>>(null)
  const [anchor, show] = useState<AnchorRect>()
  useEffect(() => show(undefined), [width, height])
  const label = t('语言', 'Language')
  const system = t('跟随系统', 'System default')
  const current = appLanguage(settings.language)
  const name = current.name || system
  const toggle = () => {
    if (anchor) return show(undefined)
    valueRef.current?.measureInWindow((x, y, w, h) => {
      if (!w || !h) return
      feedback('select')
      show({ x, y, width: w, height: h })
    })
  }
  const rowHeight = Math.max(46, Math.ceil(fontScale * 22 + 18))
  return (
    <>
      <MotionPress
        accessibilityRole="button"
        accessibilityLabel={label}
        accessibilityValue={{ text: name }}
        accessibilityState={{ expanded: !!anchor }}
        onPress={toggle}
        style={({ pressed }) => [
          styles.row,
          {
            marginHorizontal: inset ? 5 : -8,
            paddingHorizontal: inset ? Math.max(0, inset - 5) : 8,
            borderRadius: inset ? innerCorner(corners.card, 5) : corners.inset,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : 'transparent',
          },
        ]}
      >
        <Languages size={18} color={c.muted} strokeWidth={1.8} />
        <View style={[styles.body, { borderColor: c.border }]}>
          <Text numberOfLines={2} style={[styles.label, { color: c.text }]}>
            {label}
          </Text>
          <View ref={valueRef} collapsable={false} style={styles.value}>
            <Text numberOfLines={1} style={{ color: anchor ? c.accent : c.muted, fontSize: 14, flexShrink: 1 }}>
              {name}
            </Text>
            <ChevronDown color={anchor ? c.accent : c.muted} size={16} strokeWidth={1.8} />
          </View>
        </View>
      </MotionPress>
      {anchor && (
        <AnchorPopup
          anchor={anchor}
          intent="details"
          cardWidth={Math.min(306, 204 * Math.max(1, fontScale))}
          estimatedHeight={appLanguages.length * rowHeight + 12}
          onClose={() => show(undefined)}
        >
          {(close, maxHeight) => (
            <ScrollView
              style={{ maxHeight }}
              contentContainerStyle={{ padding: 6 }}
              keyboardShouldPersistTaps="handled"
            >
              {appLanguages.map(({ code, name: autonym }) => {
                const selected = code === current.code
                return (
                  <MotionPress
                    key={code}
                    accessibilityRole="menuitem"
                    accessibilityState={{ selected }}
                    onPress={() => {
                      if (!selected) {
                        feedback('select')
                        change({ language: code })
                      }
                      close()
                    }}
                    style={({ pressed }) => [
                      styles.option,
                      {
                        minHeight: rowHeight,
                        backgroundColor: selected ? c.soft : pressed ? c.hover : 'transparent',
                      },
                    ]}
                  >
                    <Text
                      style={{
                        flex: 1,
                        fontSize: 15,
                        color: selected ? c.accent : c.text,
                        fontWeight: selected ? '600' : '400',
                      }}
                    >
                      {autonym || system}
                    </Text>
                    {selected && <Check size={17} strokeWidth={2} color={c.accent} />}
                  </MotionPress>
                )
              })}
            </ScrollView>
          )}
        </AnchorPopup>
      )}
    </>
  )
}
const styles = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: 11 },
  body: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    minHeight: 48,
    flex: 1,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  label: { fontSize: 15.5, fontWeight: '500', flex: 1 },
  value: { flexDirection: 'row', alignItems: 'center', gap: 6, maxWidth: '59%', minHeight: 46 },
  option: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingVertical: 8,
    paddingHorizontal: 13,
    gap: 8,
    borderRadius: corners.field,
  },
})
