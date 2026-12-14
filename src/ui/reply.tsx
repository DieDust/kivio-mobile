import { memo, useMemo, useState } from 'react'
import { Alert, Linking, ScrollView, StyleSheet, Text, View, useWindowDimensions } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import { Code, Copy } from 'lucide-react-native'
import { IconButton, Txt, styles, useKit } from './kit'
import { createReader, tableRows, webLink, type Block } from './markdown'

function Rich({ text, heading, quote }: { text: string; heading?: boolean; quote?: boolean }) {
  const { c, t, notice } = useKit()
  const open = (url: string) =>
    Alert.alert(t('在浏览器打开？', 'Open in browser?'), url, [
      { text: t('取消', 'Cancel'), style: 'cancel' },
      {
        text: t('打开', 'Open'),
        onPress: () => Linking.openURL(url).catch(() => notice(t('无法打开链接', 'Cannot open link'))),
      },
    ])
  const parts = text
    .replace(/^([ \t]*)[-*] /gm, '$1• ')
    .split(/(\*\*[^*\n]+\*\*|\x60[^\x60\n]+\x60|\[[^\]\n]{1,240}\]\(https:\/\/[^\s()]{1,2048}\))/gi)
  return (
    <Txt
      kind={heading ? 'title' : 'body'}
      selectable
      accessibilityRole={heading ? 'header' : undefined}
      style={quote && { color: c.muted }}
    >
      {parts.map((part, i) => {
        if (i % 2 === 0) return part
        if (part.startsWith('**'))
          return (
            <Text key={i} style={{ fontWeight: '700' }}>
              {part.slice(2, -2)}
            </Text>
          )
        if (part.startsWith('\x60'))
          return (
            <Text key={i} style={[styles.mono, { backgroundColor: c.surface }]}>
              {part.slice(1, -1)}
            </Text>
          )
        const link = webLink(part)
        if (!link) return part
        return (
          <Text
            key={i}
            accessibilityRole="link"
            onPress={() => open(link.url)}
            style={{ color: c.accent, textDecorationLine: 'underline' }}
          >
            {link.label}
          </Text>
        )
      })}
    </Txt>
  )
}

function Table({ rows }: { rows: string[][] }) {
  const { c } = useKit()
  const { fontScale } = useWindowDimensions()
  const [width, measure] = useState(0)
  const column = Math.ceil(148 * Math.max(1, fontScale))
  // Keep fine scrolling when a large type size leaves less than a full column.
  const snap = width >= column
  return (
    <ScrollView
      horizontal
      nestedScrollEnabled
      directionalLockEnabled
      onLayout={({ nativeEvent }) => measure(nativeEvent.layout.width)}
      snapToInterval={snap ? column : undefined}
      decelerationRate={snap ? 'fast' : 'normal'}
    >
      <View style={{ borderColor: c.border, borderWidth: 1, borderRadius: 10, overflow: 'hidden' }}>
        {rows.map((row, i) => (
          <View
            key={i}
            style={{
              flexDirection: 'row',
              backgroundColor: i ? c.bg : c.surface,
              borderTopWidth: i ? StyleSheet.hairlineWidth : 0,
              borderColor: c.border,
            }}
          >
            {row.map((text, j) => (
              <View
                key={j}
                style={{
                  width: column,
                  paddingHorizontal: 12,
                  paddingVertical: 8,
                  borderLeftWidth: j ? StyleSheet.hairlineWidth : 0,
                  borderColor: c.border,
                }}
              >
                <Txt selectable accessibilityRole={i ? undefined : 'header'} kind={i ? 'body' : 'label'}>
                  {text}
                </Txt>
              </View>
            ))}
          </View>
        ))}
      </View>
    </ScrollView>
  )
}

const Part = memo(function Part({ block }: { block: Block }) {
  const { c, t, notice } = useKit()
  if (block.kind === 'table') {
    const rows = tableRows(block.body)
    if (rows) return <Table rows={rows} />
  }
  if (block.kind === 'code' || block.kind === 'table') {
    const copy = () =>
      Clipboard.setStringAsync(block.body)
        .then(() => notice(t('已复制', 'Copied')))
        .catch(() => notice(t('复制失败', 'Could not copy')))
    return (
      <View style={{ backgroundColor: c.surface, borderRadius: 14 }}>
        <View
          style={[
            styles.row,
            { paddingLeft: 12, borderBottomWidth: StyleSheet.hairlineWidth, borderColor: c.border },
          ]}
        >
          <Code size={18} color={c.muted} />
          <Txt kind="meta" style={{ flex: 1, fontWeight: '600' }}>
            {block.language || t('代码', 'Code')}
          </Txt>
          <IconButton icon={Copy} color={c.muted} label={t('复制代码', 'Copy code')} onPress={copy} />
        </View>
        <ScrollView
          horizontal
          nestedScrollEnabled
          directionalLockEnabled
          contentContainerStyle={{ padding: 12 }}
        >
          <Txt kind="mono" selectable style={{ writingDirection: 'ltr', textAlign: 'left' }}>
            {block.body}
          </Txt>
        </ScrollView>
      </View>
    )
  }
  if (block.kind === 'quote')
    return (
      <View style={{ borderLeftColor: c.strong, borderLeftWidth: 3, paddingLeft: 12 }}>
        <Rich text={block.body} quote />
      </View>
    )
  return <Rich text={block.body} heading={block.kind === 'heading'} />
})

export function Reply({ body }: { body: string }) {
  const read = useMemo(createReader, [])
  const blocks = read(body)
  return (
    <View style={{ gap: 12 }}>
      {blocks.map((block) => (
        <Part key={block.start} block={block} />
      ))}
    </View>
  )
}
