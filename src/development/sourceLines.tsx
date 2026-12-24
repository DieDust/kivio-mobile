import { corners } from '../ui/corners'
import { ScrollView, Text, View, useWindowDimensions } from 'react-native'
import { useKit, Txt } from '../ui/kit'
import type { ChangeLine } from './diff'
import type { ReactNode } from 'react'

export const sourceGutter = (scale: number) => Math.max(64, Math.min(140, Math.ceil(64 * scale)))
export function lineStyle(
  { c, dark }: Pick<ReturnType<typeof useKit>, 'c' | 'dark'>,
  line: ChangeLine,
  highlight = false,
) {
  const addBg = dark ? 'rgba(111, 220, 163, 0.13)' : 'rgba(11, 110, 80, 0.09)'
  const delBg = dark ? 'rgba(255, 135, 122, 0.13)' : 'rgba(180, 46, 30, 0.09)'
  const mark = line.mark
  return {
    color: mark === '+' ? c.success : mark === '-' ? c.danger : mark === '@' ? c.accent : c.text,
    rowBg: highlight ? c.soft : mark === '+' ? addBg : mark === '-' ? delBg : mark === '@' ? c.surface : c.bg,
  }
}
export function SourceText({
  item,
  color,
  gutterWidth,
  muted,
  wrap,
  marker,
  selectable,
}: {
  item: ChangeLine
  color: string
  gutterWidth: number
  muted: string
  wrap: boolean
  marker?: ReactNode
  selectable?: boolean
}) {
  const text = (
    <Txt kind="mono" selectable={selectable} style={{ color, flex: wrap ? 1 : undefined, paddingRight: 14 }}>
      {item.text || ' '}
    </Txt>
  )
  return (
    <>
      {marker ?? (
        <Txt
          kind="mono"
          style={{
            width: gutterWidth,
            textAlign: 'right',
            paddingRight: 10,
            color: item.mark === ' ' ? muted : color,
          }}
        >
          {item.right ?? item.left} {item.mark}
        </Txt>
      )}
      {wrap ? (
        text
      ) : (
        <ScrollView horizontal directionalLockEnabled>
          {text}
        </ScrollView>
      )}
    </>
  )
}

export function LocalCode({ lines, changes = false }: { lines: ChangeLine[]; changes?: boolean }) {
  const theme = useKit()
  const { c, t } = theme
  const { fontScale } = useWindowDimensions()
  const adds = lines.filter((x) => x.mark === '+').length
  const removed = lines.filter((x) => x.mark === '-').length
  return (
    <View style={{ gap: 8 }}>
      {changes && (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: 10 }}>
          <Text style={{ color: c.text, fontSize: 14, fontWeight: '600' }}>
            {adds + removed === 0 ? t('正文相同', 'Same content') : t('电脑相对手机', 'Computer vs phone')}
          </Text>
          {!!adds && <Text style={{ color: c.success, fontSize: 14 }}>+{adds}</Text>}
          {!!removed && <Text style={{ color: c.danger, fontSize: 14 }}>−{removed}</Text>}
        </View>
      )}
      <View style={{ borderColor: c.border, borderRadius: corners.field, overflow: 'hidden', borderWidth: 0.5 }}>
        {lines.map((item, i) => {
          const { color, rowBg } = lineStyle(theme, item)
          return (
            <View
              key={i}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                minHeight: 36,
                paddingVertical: 4,
                backgroundColor: rowBg,
              }}
            >
              <SourceText
                item={item}
                color={color}
                wrap
                muted={c.muted}
                selectable
                gutterWidth={sourceGutter(fontScale)}
              />
            </View>
          )
        })}
      </View>
    </View>
  )
}
