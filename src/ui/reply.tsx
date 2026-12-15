import { createContext, memo, useContext, useEffect, useMemo, useState } from 'react'
import { Alert, Linking, ScrollView, StyleSheet, Text, View, useWindowDimensions } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import { Check, Code, Copy } from 'lucide-react-native'
import { IconButton, Txt, styles, useKit } from './kit'
import { createReader, fileLink, tableRows, webLink, type Block, type FileLink } from './markdown'
import { StreamingCursor, ThinkingOrb } from './chatLoading'
import { sanitizeStreamingInlineMarkdown } from './streamMotion'

export const ReplyFileHandlerContext = createContext<((link: FileLink) => void) | undefined>(undefined)

const HEADING_STYLES = {
  1: { fontSize: 19, lineHeight: 26, fontWeight: '600' as const, letterSpacing: -0.25 },
  2: { fontSize: 17, lineHeight: 24, fontWeight: '600' as const, letterSpacing: -0.15 },
  3: { fontSize: 15.5, lineHeight: 22, fontWeight: '600' as const },
}

function RichSpan({
  text,
  headingLevel,
  quote,
  weight,
}: {
  text: string
  headingLevel?: number
  quote?: boolean
  weight?: '500' | '600'
}) {
  const { c, t, feedback, notice } = useKit()
  const onOpenFile = useContext(ReplyFileHandlerContext)
  const open = (url: string) =>
    Alert.alert(t('在浏览器打开？', 'Open in browser?'), url, [
      { text: t('取消', 'Cancel'), style: 'cancel' },
      {
        text: t('打开', 'Open'),
        onPress: () => Linking.openURL(url).catch(() => notice(t('无法打开链接', 'Cannot open link'))),
      },
    ])
  const openFile = (fl: FileLink) => {
    feedback('select')
    if (onOpenFile) {
      onOpenFile(fl)
      return
    }
    Clipboard.setStringAsync(fl.path)
      .then(() => notice(t('已复制路径 · ', 'Copied path · ') + fl.displayName))
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }
  const parts = text.split(
    /(\[[^\]\n]{1,240}\]\((?:https:\/\/|file:\/\/|sandbox:|\/[^\s/]|[A-Za-z]:[\\/])[^\s()]{0,2048}\)|\*\*[^*\n]+\*\*|\x60[^\x60\n]+\x60)/gi,
  )
  const headingStyle = headingLevel
    ? HEADING_STYLES[headingLevel === 1 ? 1 : headingLevel === 2 ? 2 : 3]
    : undefined
  return (
    <Txt
      kind={headingLevel ? 'title' : 'body'}
      selectable
      accessibilityRole={headingLevel ? 'header' : undefined}
      style={[headingStyle, weight && { fontWeight: weight }, quote && { color: c.secondary }]}
    >
      {parts.map((part, i) => {
        if (i % 2 === 0) return part
        if (part.startsWith('**'))
          return (
            <Text key={i} style={{ fontWeight: '600', color: c.text }}>
              {part.slice(2, -2)}
            </Text>
          )
        if (part.startsWith('\x60'))
          return (
            <Text
              key={i}
              style={[
                styles.mono,
                {
                  fontSize: 13.5,
                  backgroundColor: c.surface,
                  color: c.text,
                },
              ]}
            >
              {'\u2009' + part.slice(1, -1) + '\u2009'}
            </Text>
          )
        const link = webLink(part)
        if (link) {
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
        }
        const fl = fileLink(part)
        if (fl) {
          const lineSuffix =
            fl.line && !/(?::|#L)\d+(?:-L?\d+)?$/i.test(fl.displayName)
              ? fl.endLine && fl.endLine !== fl.line
                ? `:${fl.line}-${fl.endLine}`
                : `:${fl.line}`
              : ''
          return (
            <Text
              key={i}
              accessibilityRole="button"
              onPress={() => openFile(fl)}
              style={{
                color: c.accent,
                fontWeight: '500',
                backgroundColor: c.soft,
              }}
            >
              {'\u2009' + fl.displayName + lineSuffix + '\u2009'}
            </Text>
          )
        }
        return part
      })}
    </Txt>
  )
}

type TextSegment =
  | { kind: 'paragraph'; text: string }
  | { kind: 'list'; marker: string; indent: number; text: string }

function splitListSegments(raw: string): TextSegment[] {
  const lines = raw.split(/\r?\n/)
  if (!lines.some((line) => /^[ \t]*(?:[-*]|\d+\.)\s+/.test(line))) {
    return [{ kind: 'paragraph', text: raw }]
  }
  const segments: TextSegment[] = []
  let paragraph: string[] = []
  const flushParagraph = () => {
    if (paragraph.length) {
      segments.push({ kind: 'paragraph', text: paragraph.join('\n') })
      paragraph = []
    }
  }
  for (const line of lines) {
    const match = line.match(/^([ \t]*)([-*]|\d+\.)\s+(.*)$/)
    if (match) {
      flushParagraph()
      const spaces = match[1]!.replace(/\t/g, '  ').length
      const marker = match[2] === '-' || match[2] === '*' ? '•' : match[2]!
      segments.push({
        kind: 'list',
        marker,
        indent: Math.min(3, Math.floor(spaces / 2)) * 14,
        text: match[3]!,
      })
    } else if (segments.at(-1)?.kind === 'list' && /^[ \t]{2,}\S/.test(line)) {
      const prev = segments.at(-1) as Extract<TextSegment, { kind: 'list' }>
      prev.text += '\n' + line.trim()
    } else {
      paragraph.push(line)
    }
  }
  flushParagraph()
  return segments
}

function RichBlock({ text, quote }: { text: string; quote?: boolean }) {
  const { c } = useKit()
  const segments = useMemo(() => splitListSegments(text), [text])
  if (segments.length === 1 && segments[0]!.kind === 'paragraph') {
    return <RichSpan text={segments[0]!.text} quote={quote} />
  }
  return (
    <View style={{ gap: 6 }}>
      {segments.map((seg, i) =>
        seg.kind === 'paragraph' ? (
          <RichSpan key={i} text={seg.text} quote={quote} />
        ) : (
          <View
            key={i}
            style={{
              flexDirection: 'row',
              alignItems: 'flex-start',
              paddingStart: seg.indent,
              gap: 8,
            }}
          >
            <Txt
              style={{
                color: c.muted,
                minWidth: seg.marker === '•' ? 10 : 18,
                fontVariant: ['tabular-nums'],
              }}
            >
              {seg.marker}
            </Txt>
            <View style={{ flex: 1 }}>
              <RichSpan text={seg.text} quote={quote} />
            </View>
          </View>
        ),
      )}
    </View>
  )
}

function Table({ rows }: { rows: string[][] }) {
  const { c } = useKit()
  const { fontScale } = useWindowDimensions()
  const [width, measure] = useState(0)
  const column = Math.ceil(148 * Math.max(1, fontScale))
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
      <View
        style={{
          borderColor: c.border,
          borderWidth: StyleSheet.hairlineWidth,
          borderRadius: 12,
          borderCurve: 'continuous',
          overflow: 'hidden',
        }}
      >
        {rows.map((row, i) => (
          <View
            key={i}
            style={{
              flexDirection: 'row',
              backgroundColor: i ? c.card : c.surface,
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
                <RichSpan text={text} weight={i ? undefined : '600'} />
              </View>
            ))}
          </View>
        ))}
      </View>
    </ScrollView>
  )
}

const Part = memo(function Part({ block, active = false }: { block: Block; active?: boolean }) {
  const { c, t, feedback, notice } = useKit()
  const [copied, setCopied] = useState(false)
  useEffect(() => {
    if (!copied) return
    const timer = setTimeout(() => setCopied(false), 1600)
    return () => clearTimeout(timer)
  }, [copied])
  if (block.kind === 'table') {
    const rows = tableRows(block.body)
    if (rows) return <Table rows={rows} />
  }
  if (block.kind === 'code' || block.kind === 'table') {
    const copy = () =>
      Clipboard.setStringAsync(block.body)
        .then(() => {
          setCopied(true)
          feedback('confirm')
          notice(t('已复制', 'Copied'))
        })
        .catch(() => notice(t('复制失败', 'Could not copy')))
    return (
      <View
        style={{
          backgroundColor: c.surface,
          borderRadius: 14,
          borderCurve: 'continuous',
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: active ? c.softLine : c.border,
          overflow: 'hidden',
        }}
      >
        <View
          style={[
            styles.row,
            {
              paddingLeft: 12,
              paddingRight: 2,
              minHeight: 38,
              borderBottomWidth: StyleSheet.hairlineWidth,
              borderColor: c.border,
            },
          ]}
        >
          {active ? <ThinkingOrb size={13} color={c.accent} /> : <Code size={15} strokeWidth={1.75} color={c.muted} />}
          <Txt kind="mono" style={{ flex: 1, fontSize: 12, color: c.muted }}>
            {block.language || t('code', 'code')}
          </Txt>
          <IconButton
            icon={copied ? Check : Copy}
            size={16}
            color={copied ? c.success : c.muted}
            label={t('复制代码', 'Copy code')}
            onPress={copy}
          />
        </View>
        <ScrollView
          horizontal
          nestedScrollEnabled
          directionalLockEnabled
          showsHorizontalScrollIndicator={false}
          contentContainerStyle={{ paddingHorizontal: 14, paddingVertical: 12 }}
        >
          <Txt kind="mono" selectable style={{ writingDirection: 'ltr', textAlign: 'left' }}>
            {block.body}
          </Txt>
        </ScrollView>
      </View>
    )
  }
  const renderedBody = active ? sanitizeStreamingInlineMarkdown(block.body) : block.body
  if (block.kind === 'quote')
    return (
      <View
        style={{
          borderLeftColor: c.border,
          borderLeftWidth: 3,
          paddingLeft: 12,
          paddingVertical: 2,
        }}
      >
        <RichBlock text={renderedBody} quote />
      </View>
    )
  if (block.kind === 'heading') {
    return <RichSpan text={renderedBody} headingLevel={block.level || 2} />
  }
  return <RichBlock text={renderedBody} />
})

export const Reply = memo(function Reply({ body, streaming = false }: { body: string; streaming?: boolean }) {
  const read = useMemo(createReader, [])
  const blocks = read(body)
  const lastIndex = blocks.length - 1
  const lastBlock = lastIndex >= 0 ? blocks[lastIndex] : undefined
  const showTrailingCursor = streaming && lastBlock?.kind !== 'code'
  return (
    <View style={{ gap: 11 }}>
      {blocks.map((block, index) => (
        <Part key={block.start} block={block} active={streaming && index === lastIndex} />
      ))}
      {showTrailingCursor && (
        <View style={{ flexDirection: 'row', alignItems: 'center', marginTop: blocks.length ? -4 : 0 }}>
          <StreamingCursor />
        </View>
      )}
    </View>
  )
})
