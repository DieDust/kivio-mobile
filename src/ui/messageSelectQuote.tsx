import React, { useMemo, useState } from 'react'
import { TextInput, View } from 'react-native'
import { Copy, MessageSquareQuote } from 'lucide-react-native'
import { Button, Sheet, SurfaceCard, Txt, styles, useKit } from './kit'
import { extractQuotablePassages } from './followUpQueue'

export function MessageSelectQuoteSheet({
  message,
  archived,
  phone = false,
  quoteBlocked,
  onCopy,
  onQuote,
  onClose,
}: {
  message: { content: string }
  archived: boolean
  phone?: boolean
  quoteBlocked?: string
  onCopy: (text: string) => void
  onQuote: (passage: string) => void
  onClose: () => void
}) {
  const { c, dark, t } = useKit()
  const [range, setRange] = useState<{ start: number; end: number }>({ start: 0, end: 0 })
  const passages = useMemo(() => extractQuotablePassages(message.content), [message.content])
  const selectedSlice =
    range.end > range.start ? message.content.slice(range.start, range.end).trim() : ''
  const activeText = selectedSlice || message.content

  return (
    <Sheet title={t('自由选词与引用', 'Select & quote')} tall close={onClose}>
      <View style={[styles.pad, { gap: 12 }]}>
        <View style={[styles.row, { justifyContent: 'space-between', flexWrap: 'wrap', gap: 8 }]}>
          <Txt kind="meta" style={{ color: selectedSlice ? c.accent : c.muted, fontWeight: selectedSlice ? '600' : '400' }}>
            {selectedSlice
              ? t(`已选中 ${selectedSlice.length} 字`, `${selectedSlice.length} chars selected`)
              : t('长按下方文本可自由拖选词句', 'Long-press below to drag-select any text')}
          </Txt>
          <View style={[styles.row, { gap: 8 }]}>
            <Button
              variant="secondary"
              icon={Copy}
              label={selectedSlice ? t('复制所选', 'Copy selected') : t('复制全文', 'Copy all')}
              onPress={() => onCopy(activeText)}
            />
            {!archived && (
              <Button
                variant="primary"
                icon={MessageSquareQuote}
                disabled={!!quoteBlocked}
                label={selectedSlice ? t('引用所选', 'Quote selected') : t('引用全文', 'Quote all')}
                onPress={() => onQuote(activeText)}
              />
            )}
          </View>
        </View>
        {!!quoteBlocked && !archived && <Txt kind="meta">{quoteBlocked}</Txt>}

        <SurfaceCard style={{ padding: 12 }}>
          {/* On Android editable=false disables native selection. Keep the
              phone text controlled by the message, without opening an IME. */}
          <TextInput
            editable={phone}
            showSoftInputOnFocus={!phone}
            autoCorrect={phone ? false : undefined}
            multiline
            scrollEnabled={false}
            selectTextOnFocus={false}
            contextMenuHidden={false}
            cursorColor={c.accent}
            selectionColor={c.accent}
            keyboardAppearance={dark ? 'dark' : 'light'}
            value={message.content}
            onSelectionChange={({ nativeEvent: { selection } }) => {
              const start = Math.min(selection.start, selection.end)
              const end = Math.max(selection.start, selection.end)
              setRange((prev) => (prev.start === start && prev.end === end ? prev : { start, end }))
            }}
            style={[
              styles.body,
              {
                color: c.text,
                fontSize: 15,
                lineHeight: 22,
                padding: 0,
              },
            ]}
          />
        </SurfaceCard>

        {passages.length > 1 && (
          <View style={{ gap: 8, paddingTop: 4 }}>
            <Txt kind="meta" style={{ fontWeight: '600', color: c.muted }}>
              {t('按段落或代码块快捷操作', 'Quick passages & code blocks')}
            </Txt>
            {passages.map((p, idx) => (
              <SurfaceCard key={p.id} style={{ padding: 11, gap: 8 }}>
                <View style={[styles.row, { justifyContent: 'space-between' }]}>
                  <Txt kind="meta" style={{ fontSize: 11.5, color: c.muted, fontWeight: '600' }}>
                    {p.kind === 'code'
                      ? (p.label ? `${t('代码', 'Code')} · ${p.label}` : t('代码块', 'Code block'))
                      : t(`段落 ${idx + 1}`, `Passage ${idx + 1}`)}
                  </Txt>
                  <View style={[styles.row, { gap: 4 }]}>
                    <Button
                      variant="plain"
                      label={t('复制', 'Copy')}
                      onPress={() => onCopy(p.text)}
                    />
                    {!archived && (
                      <Button
                        variant="secondary"
                        label={t('引用', 'Quote')}
                        disabled={!!quoteBlocked}
                        onPress={() => onQuote(p.text)}
                      />
                    )}
                  </View>
                </View>
                <Txt
                  kind={p.kind === 'code' ? 'mono' : 'body'}
                  numberOfLines={4}
                  style={{ fontSize: p.kind === 'code' ? 12.5 : 14, lineHeight: p.kind === 'code' ? 18 : 20, color: c.secondary }}
                >
                  {p.text}
                </Txt>
              </SurfaceCard>
            ))}
          </View>
        )}
      </View>
    </Sheet>
  )
}
