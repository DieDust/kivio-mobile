import { createContext, memo, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import { Alert, Image, Linking, ScrollView, StyleSheet, Text, View, useWindowDimensions } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import { Check, CheckSquare, Code, Copy, Eye, FileText, Folder, Image as ImageIcon, Square, WrapText } from 'lucide-react-native'
import { IconButton, Txt, styles, useKit, useLayoutMetrics } from './kit'
import { FocusablePressable as Pressable } from './gestures'
import { createReader, fileLink, imageLink, tableRows, webLink, type Block, type FileLink, type ImageLink } from './markdown'
import { formatCodeLanguage, highlightCode, syntaxTokenStyles } from './codeHighlight'
import { AttachmentImageTile, CodePreviewSheet, ImageLightBox } from './richMedia'
import { StreamingCursor, ThinkingOrb } from './chatLoading'
import { sanitizeStreamingInlineMarkdown } from './streamMotion'

export const ReplyFileHandlerContext = createContext<((link: FileLink) => void) | undefined>(undefined)
export const ReplyImageContext = createContext<{ hostId: string; conversationId: string; online: boolean } | undefined>(undefined)

const HEADING_STYLES = {
  1: { fontSize: 19, lineHeight: 26, fontWeight: '600' as const, letterSpacing: -0.25 },
  2: { fontSize: 17, lineHeight: 24, fontWeight: '600' as const, letterSpacing: -0.15 },
  3: { fontSize: 15.5, lineHeight: 22, fontWeight: '600' as const },
}

const WEIGHT_STYLES = {
  '500': { fontWeight: '500' as const },
  '600': { fontWeight: '600' as const },
}

const replyStyles = StyleSheet.create({
  root: { gap: 11 },
  blockStack: { gap: 6 },
  inlineIconWrap: {
    width: 14,
    height: 14,
    justifyContent: 'center',
    alignItems: 'center',
    transform: [{ translateY: 2 }],
  },
  bold: { fontWeight: '600' },
  strike: { textDecorationLine: 'line-through' },
  italic: { fontStyle: 'italic' },
  inlineCode: { fontSize: 13.5 },
  link: { textDecorationLine: 'underline' },
  fileLabel: { fontWeight: '500' },
  listRow: { flexDirection: 'row', alignItems: 'flex-start', gap: 8 },
  checkboxWrap: { paddingTop: 3 },
  bulletMarker: { minWidth: 10, fontVariant: ['tabular-nums'] },
  orderedMarker: { minWidth: 18, fontVariant: ['tabular-nums'] },
  listBody: { flex: 1 },
  listBodyChecked: { flex: 1, opacity: 0.72 },
  tableBorder: {
    borderWidth: StyleSheet.hairlineWidth,
    borderRadius: 12,
    borderCurve: 'continuous',
    overflow: 'hidden',
  },
  tableRow: { flexDirection: 'row' },
  tableCell: { paddingHorizontal: 12, paddingVertical: 8 },
  hr: { height: StyleSheet.hairlineWidth, marginVertical: 4 },
  quote: { borderLeftWidth: 3, paddingLeft: 12, paddingVertical: 2 },
  codeCard: {
    borderRadius: 14,
    borderCurve: 'continuous',
    borderWidth: StyleSheet.hairlineWidth,
    overflow: 'hidden',
  },
  codeHeader: {
    paddingLeft: 12,
    paddingRight: 2,
    minHeight: 38,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  codeLang: { flex: 1, fontSize: 12 },
  codeBodyPad: { paddingHorizontal: 14, paddingVertical: 12 },
  codeText: { writingDirection: 'ltr', textAlign: 'left' },
  cursorRow: { flexDirection: 'row', alignItems: 'center' },
  cursorRowTight: { flexDirection: 'row', alignItems: 'center', marginTop: -4 },
})

const INLINE_MD_RE =
  /(!\[[^\]\n]{0,240}\]\((?:[^()\n]|\([^()\n]{1,80}\)){1,4096}\)|\[[^\]\n]{1,240}\]\((?:https:\/\/[^\s()]{1,2048}|(?:<?(?:file:\/\/|sandbox:|\/[^\s/]|~[\\/]|[A-Za-z]:[\\/]))(?:[^()\n]|\([^()\n]{1,80}\)){0,2048})\)|\*\*[^*\n]+\*\*|~~[^~\n]+~~|\*(?!\s)[^*\n]+?(?<!\s)\*|\x60[^\x60\n]+\x60)/gi

function hasInlineMarkdownSyntax(text: string): boolean {
  return text.includes('*') || text.includes('\x60') || text.includes('[') || text.includes('~')
}

type RichSpanProps = {
  text: string
  headingLevel?: number
  quote?: boolean
  weight?: '500' | '600'
}

const PlainSpan = memo(function PlainSpan({ text, headingLevel, quote, weight }: RichSpanProps) {
  const { c } = useKit()
  const headingStyle = headingLevel
    ? HEADING_STYLES[headingLevel === 1 ? 1 : headingLevel === 2 ? 2 : 3]
    : undefined
  return (
    <Txt
      kind={headingLevel ? 'title' : 'body'}
      selectable
      accessibilityRole={headingLevel ? 'header' : undefined}
      style={[headingStyle, weight && WEIGHT_STYLES[weight], quote && { color: c.secondary }]}
    >
      {text}
    </Txt>
  )
})

const InlineImageLinkText = memo(function InlineImageLinkText({
  img,
  onOpenFile,
  onOpenLightBox,
}: {
  img: ImageLink
  onOpenFile: (fl: FileLink) => void
  onOpenLightBox: (box: { uri: string; title?: string }) => void
}) {
  const { c, t, feedback } = useKit()
  return (
    <Text
      accessibilityRole="button"
      onPress={() => {
        feedback('select')
        if (img.kind === 'web' || img.kind === 'data') {
          onOpenLightBox({ uri: img.src, title: img.alt })
        } else if (img.path) {
          onOpenFile({
            label: img.alt || 'image',
            path: img.path,
            displayName: img.alt || 'image',
            isDir: false,
            rawTarget: img.src,
          })
        }
      }}
      style={[replyStyles.fileLabel, { color: c.accent }]}
    >
      <View pointerEvents="none" collapsable={false} style={replyStyles.inlineIconWrap}>
        <ImageIcon size={13.5} strokeWidth={1.9} color={c.accent} />
      </View>
      {'\u2009' + (img.alt || t('图片', 'Image'))}
    </Text>
  )
})

const FormattedSpan = memo(function FormattedSpan({ text, headingLevel, quote, weight }: RichSpanProps) {
  const { c, t, feedback, notice } = useKit()
  const onOpenFile = useContext(ReplyFileHandlerContext)
  const [inlineLightBox, setInlineLightBox] = useState<{ uri: string; title?: string } | null>(null)
  const open = useCallback(
    (url: string) =>
      Alert.alert(t('在浏览器打开？', 'Open in browser?'), url, [
        { text: t('取消', 'Cancel'), style: 'cancel' },
        {
          text: t('打开', 'Open'),
          onPress: () => Linking.openURL(url).catch(() => notice(t('无法打开链接', 'Cannot open link'))),
        },
      ]),
    [t, notice],
  )
  const openFile = useCallback(
    (fl: FileLink) => {
      feedback('select')
      if (onOpenFile) {
        onOpenFile(fl)
        return
      }
      Clipboard.setStringAsync(fl.path)
        .then(() => notice(t('已复制路径 · ', 'Copied path · ') + fl.displayName))
        .catch(() => notice(t('复制失败', 'Could not copy')))
    },
    [feedback, onOpenFile, notice, t],
  )
  const parts = useMemo(() => text.split(INLINE_MD_RE), [text])
  const headingStyle = headingLevel
    ? HEADING_STYLES[headingLevel === 1 ? 1 : headingLevel === 2 ? 2 : 3]
    : undefined
  return (
    <>
      <Txt
        kind={headingLevel ? 'title' : 'body'}
        selectable
        accessibilityRole={headingLevel ? 'header' : undefined}
        style={[headingStyle, weight && WEIGHT_STYLES[weight], quote && { color: c.secondary }]}
      >
        {parts.map((part, i) => {
          if (i % 2 === 0) return part
          if (part.startsWith('![')) {
            const img = imageLink(part)
            if (img) {
              return (
                <InlineImageLinkText
                  key={i}
                  img={img}
                  onOpenFile={openFile}
                  onOpenLightBox={setInlineLightBox}
                />
              )
            }
            return part
          }
          if (part.startsWith('**'))
            return (
              <Text key={i} style={[replyStyles.bold, { color: c.text }]}>
                {part.slice(2, -2)}
              </Text>
            )
          if (part.startsWith('~~'))
            return (
              <Text key={i} style={[replyStyles.strike, { color: c.muted }]}>
                {part.slice(2, -2)}
              </Text>
            )
          if (part.startsWith('*') && part.endsWith('*') && part.length > 2)
            return (
              <Text key={i} style={replyStyles.italic}>
                {part.slice(1, -1)}
              </Text>
            )
          if (part.startsWith('\x60'))
            return (
              <Text
                key={i}
                style={[
                  styles.mono,
                  replyStyles.inlineCode,
                  { backgroundColor: c.surface, color: c.text },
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
                style={[replyStyles.link, { color: c.accent }]}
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
                style={[replyStyles.fileLabel, { color: c.accent }]}
              >
                <View pointerEvents="none" collapsable={false} style={replyStyles.inlineIconWrap}>
                  {fl.isDir ? (
                    <Folder size={13.5} strokeWidth={1.9} color={c.accent} />
                  ) : (
                    <FileText size={13.5} strokeWidth={1.9} color={c.accent} />
                  )}
                </View>
                {'\u2009' + fl.displayName + lineSuffix}
              </Text>
            )
          }
          return part
        })}
      </Txt>
      {inlineLightBox && (
        <ImageLightBox
          uri={inlineLightBox.uri}
          title={inlineLightBox.title}
          onClose={() => setInlineLightBox(null)}
        />
      )}
    </>
  )
})

const RichSpan = memo(function RichSpan(props: RichSpanProps) {
  if (!hasInlineMarkdownSyntax(props.text)) {
    return <PlainSpan {...props} />
  }
  return <FormattedSpan {...props} />
})

type TextSegment =
  | { kind: 'paragraph'; text: string }
  | { kind: 'list'; marker: string; indent: number; text: string; checked?: boolean }
  | { kind: 'image'; image: ImageLink }

const LIST_LINE_RE = /^([ \t]*)([-*]|\d+\.)\s+(.*)$/
const STANDALONE_IMG_RE = /^[ \t]*!\[[^\]\n]{0,240}\]\((?:[^()\n]|\([^()\n]{1,80}\)){1,4096}\)[ \t]*$/
const TASK_ITEM_RE = /^\[( |x|X)\]\s+(.*)$/
const LIST_CONT_RE = /^[ \t]{2,}\S/

function lineStartsListOrImg(line: string): boolean {
  let i = 0
  const len = line.length
  while (i < len) {
    const ch = line.charCodeAt(i)
    if (ch !== 32 && ch !== 9) break
    i++
  }
  if (i >= len) return false
  const ch = line.charCodeAt(i)
  if (ch === 45 || ch === 42) {
    // '-' or '*' followed by whitespace
    return i + 1 < len && (line.charCodeAt(i + 1) === 32 || line.charCodeAt(i + 1) === 9)
  }
  if (ch === 33 && i + 1 < len && line.charCodeAt(i + 1) === 91) {
    // '!['
    return STANDALONE_IMG_RE.test(line)
  }
  if (ch >= 48 && ch <= 57) {
    return LIST_LINE_RE.test(line)
  }
  return false
}

function splitListSegments(raw: string): TextSegment[] {
  if (!raw.includes('\n')) {
    if (!lineStartsListOrImg(raw)) {
      return [{ kind: 'paragraph', text: raw }]
    }
  }
  const lines = raw.split(/\r?\n/)
  let hasListOrImg = false
  for (let i = 0; i < lines.length; i++) {
    if (lineStartsListOrImg(lines[i]!)) {
      hasListOrImg = true
      break
    }
  }
  if (!hasListOrImg) {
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
    const trimmed = line.trim()
    if (trimmed.startsWith('![')) {
      const img = imageLink(trimmed)
      if (img && (img.kind === 'web' || img.kind === 'data' || (img.kind === 'host' && !!img.path))) {
        flushParagraph()
        segments.push({ kind: 'image', image: img })
        continue
      }
    }
    const match = line.match(LIST_LINE_RE)
    if (match) {
      flushParagraph()
      const spaces = match[1]!.replace(/\t/g, '  ').length
      const marker = match[2] === '-' || match[2] === '*' ? '•' : match[2]!
      let body = match[3]!
      let checked: boolean | undefined
      const task = marker === '•' ? body.match(TASK_ITEM_RE) : null
      if (task) {
        checked = task[1]!.toLowerCase() === 'x'
        body = task[2]!
      }
      segments.push({
        kind: 'list',
        marker,
        indent: Math.min(3, Math.floor(spaces / 2)) * 14,
        text: body,
        checked,
      })
    } else if (segments.at(-1)?.kind === 'list' && LIST_CONT_RE.test(line)) {
      const prev = segments.at(-1) as Extract<TextSegment, { kind: 'list' }>
      prev.text += '\n' + line.trim()
    } else {
      paragraph.push(line)
    }
  }
  flushParagraph()
  return segments
}

const StandaloneMarkdownImage = memo(function StandaloneMarkdownImage({ image }: { image: ImageLink }) {
  const { c, t, feedback } = useKit()
  const { detailWidth } = useLayoutMetrics()
  const imgCtx = useContext(ReplyImageContext)
  const onOpenFile = useContext(ReplyFileHandlerContext)
  const [open, setOpen] = useState(false)
  const clampedW = Math.min(360, Math.max(170, Math.min(detailWidth, 780) - 96))
  const clampedH = Math.round((clampedW * 180) / 260)
  const hostTileSize = Math.min(260, Math.max(150, Math.min(detailWidth, 780) - 96))

  if (image.kind === 'host' && image.path) {
    const baseName = image.alt || image.path.split(/[\\/]/).filter(Boolean).pop() || t('图片', 'Image')
    const fallbackFile = onOpenFile
      ? () =>
          onOpenFile({
            label: baseName,
            path: image.path!,
            displayName: baseName,
            isDir: false,
            rawTarget: image.src,
          })
      : undefined
    if (imgCtx) {
      return (
        <AttachmentImageTile
          hostId={imgCtx.hostId}
          conversationId={imgCtx.conversationId}
          name={baseName}
          path={image.path}
          online={imgCtx.online}
          size={hostTileSize}
          onFallbackPress={fallbackFile}
        />
      )
    }
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={baseName}
        disabled={!fallbackFile}
        onPress={() => {
          feedback('select')
          fallbackFile?.()
        }}
        style={({ pressed }) => ({
          alignSelf: 'flex-start',
          paddingHorizontal: 11,
          paddingVertical: 7,
          borderRadius: 10,
          borderCurve: 'continuous',
          backgroundColor: pressed ? c.hover : c.surface,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
        })}
      >
        <Txt kind="meta" numberOfLines={1} style={[replyStyles.fileLabel, { color: c.accent }]}>
          {baseName}
        </Txt>
      </Pressable>
    )
  }

  return (
    <>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={image.alt || t('查看图片', 'View image')}
        onPress={() => {
          feedback('select')
          setOpen(true)
        }}
        style={({ pressed }) => ({
          borderRadius: 14,
          borderCurve: 'continuous',
          overflow: 'hidden',
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
          backgroundColor: c.surface,
          alignSelf: 'flex-start',
          maxWidth: '100%',
          opacity: pressed ? 0.88 : 1,
        })}
      >
        <Image
          source={{ uri: image.src }}
          resizeMode="contain"
          style={{ width: clampedW, height: clampedH }}
        />
      </Pressable>
      {open && <ImageLightBox uri={image.src} title={image.alt} onClose={() => setOpen(false)} />}
    </>
  )
})

const RichBlock = memo(function RichBlock({ text, quote }: { text: string; quote?: boolean }) {
  const { c } = useKit()
  const segments = useMemo(() => splitListSegments(text), [text])
  if (segments.length === 1 && segments[0]!.kind === 'paragraph') {
    return <RichSpan text={segments[0]!.text} quote={quote} />
  }
  return (
    <View style={replyStyles.blockStack}>
      {segments.map((seg, i) =>
        seg.kind === 'paragraph' ? (
          <RichSpan key={i} text={seg.text} quote={quote} />
        ) : seg.kind === 'image' ? (
          <StandaloneMarkdownImage key={i} image={seg.image} />
        ) : (
          <View
            key={i}
            style={seg.indent ? [replyStyles.listRow, { paddingStart: seg.indent }] : replyStyles.listRow}
          >
            {seg.checked !== undefined ? (
              <View style={replyStyles.checkboxWrap}>
                {seg.checked ? (
                  <CheckSquare size={16} strokeWidth={1.85} color={c.success} />
                ) : (
                  <Square size={16} strokeWidth={1.75} color={c.muted} />
                )}
              </View>
            ) : (
              <Txt
                style={[
                  seg.marker === '•' ? replyStyles.bulletMarker : replyStyles.orderedMarker,
                  { color: c.muted },
                ]}
              >
                {seg.marker}
              </Txt>
            )}
            <View style={seg.checked ? replyStyles.listBodyChecked : replyStyles.listBody}>
              <RichSpan text={seg.text} quote={quote} />
            </View>
          </View>
        ),
      )}
    </View>
  )
})

const Table = memo(function Table({ rows }: { rows: string[][] }) {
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
      onLayout={({ nativeEvent }) => {
        const w = nativeEvent.layout.width
        measure((prev) => (Math.abs(prev - w) >= 1 ? w : prev))
      }}
      snapToInterval={snap ? column : undefined}
      decelerationRate={snap ? 'fast' : 'normal'}
    >
      <View style={[replyStyles.tableBorder, { borderColor: c.border }]}>
        {rows.map((row, i) => (
          <View
            key={i}
            style={[
              replyStyles.tableRow,
              {
                backgroundColor: i ? c.card : c.surface,
                borderTopWidth: i ? StyleSheet.hairlineWidth : 0,
                borderColor: c.border,
              },
            ]}
          >
            {row.map((text, j) => (
              <View
                key={j}
                style={[
                  replyStyles.tableCell,
                  {
                    width: column,
                    borderLeftWidth: j ? StyleSheet.hairlineWidth : 0,
                    borderColor: c.border,
                  },
                ]}
              >
                <RichSpan text={text} weight={i ? undefined : '600'} />
              </View>
            ))}
          </View>
        ))}
      </View>
    </ScrollView>
  )
})

const HrPart = memo(function HrPart() {
  const { c } = useKit()
  return <View style={[replyStyles.hr, { backgroundColor: c.border }]} />
})

const QuotePart = memo(function QuotePart({ body }: { body: string }) {
  const { c } = useKit()
  return (
    <View style={[replyStyles.quote, { borderLeftColor: c.border }]}>
      <RichBlock text={body} quote />
    </View>
  )
})

const CodePart = memo(function CodePart({ block, active = false }: { block: Block; active?: boolean }) {
  const { c, dark, t, feedback, notice } = useKit()
  const [copied, setCopied] = useState(false)
  const [wrapped, setWrapped] = useState(false)
  const [previewOpen, setPreviewOpen] = useState(false)
  useEffect(() => {
    if (!copied) return
    const timer = setTimeout(() => setCopied(false), 1600)
    return () => clearTimeout(timer)
  }, [copied])

  const langLower = (block.language || '').trim().toLowerCase()
  const previewKind: 'html' | 'svg' | undefined =
    block.kind === 'code' && !active
      ? langLower === 'svg' || (langLower === 'xml' && /<svg[\s>]/i.test(block.body))
        ? 'svg'
        : langLower === 'html'
          ? 'html'
          : undefined
      : undefined
  const tokens = useMemo(
    () => (block.kind === 'code' && !active ? highlightCode(block.body, block.language) : null),
    [block.kind, block.body, block.language, active],
  )
  const tokenStyles = syntaxTokenStyles(dark)

  const copy = useCallback(() => {
    Clipboard.setStringAsync(block.body)
      .then(() => {
        setCopied(true)
        feedback('confirm')
        notice(t('已复制', 'Copied'))
      })
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }, [block.body, feedback, notice, t])

  const toggleWrap = useCallback(() => {
    feedback('select')
    setWrapped((v) => !v)
  }, [feedback])

  const openPreview = useCallback(() => {
    feedback('select')
    setPreviewOpen(true)
  }, [feedback])

  const closePreview = useCallback(() => setPreviewOpen(false), [])

  const codeText = (
    <Txt kind="mono" selectable style={replyStyles.codeText}>
      {tokens
        ? tokens.map((tok, idx) => {
            const style = tokenStyles[tok.kind]
            return style ? (
              <Text key={idx} style={style}>
                {tok.text}
              </Text>
            ) : (
              tok.text
            )
          })
        : block.body}
    </Txt>
  )

  return (
    <>
      <View
        style={[
          replyStyles.codeCard,
          {
            backgroundColor: c.surface,
            borderColor: active ? c.softLine : c.border,
          },
        ]}
      >
        <View style={[styles.row, replyStyles.codeHeader, { borderColor: c.border }]}>
          {active ? (
            <ThinkingOrb size={13} color={c.accent} />
          ) : (
            <Code size={15} strokeWidth={1.75} color={c.muted} />
          )}
          <Txt kind="mono" style={[replyStyles.codeLang, { color: c.muted }]}>
            {formatCodeLanguage(block.language)}
          </Txt>
          {previewKind && (
            <IconButton
              icon={Eye}
              size={16}
              color={c.accent}
              label={t('预览渲染', 'Preview')}
              onPress={openPreview}
            />
          )}
          <IconButton
            icon={WrapText}
            size={15}
            color={wrapped ? c.accent : c.muted}
            label={t('自动换行', 'Toggle wrap')}
            onPress={toggleWrap}
          />
          <IconButton
            icon={copied ? Check : Copy}
            size={16}
            color={copied ? c.success : c.muted}
            label={t('复制代码', 'Copy code')}
            onPress={copy}
          />
        </View>
        {wrapped ? (
          <View style={replyStyles.codeBodyPad}>{codeText}</View>
        ) : (
          <ScrollView
            horizontal
            nestedScrollEnabled
            directionalLockEnabled
            showsHorizontalScrollIndicator={false}
            contentContainerStyle={replyStyles.codeBodyPad}
          >
            {codeText}
          </ScrollView>
        )}
      </View>
      {previewOpen && previewKind && (
        <CodePreviewSheet kind={previewKind} source={block.body} onClose={closePreview} />
      )}
    </>
  )
})

const TablePart = memo(function TablePart({ block, active = false }: { block: Block; active?: boolean }) {
  const rows = useMemo(() => tableRows(block.body), [block.body])
  if (rows) return <Table rows={rows} />
  return <CodePart block={block} active={active} />
})

const Part = memo(function Part({ block, active = false }: { block: Block; active?: boolean }) {
  if (block.kind === 'hr') return <HrPart />
  if (block.kind === 'table') return <TablePart block={block} active={active} />
  if (block.kind === 'code') return <CodePart block={block} active={active} />
  const renderedBody = active ? sanitizeStreamingInlineMarkdown(block.body) : block.body
  if (block.kind === 'quote') return <QuotePart body={renderedBody} />
  if (block.kind === 'heading') return <RichSpan text={renderedBody} headingLevel={block.level || 2} />
  return <RichBlock text={renderedBody} />
})

export const Reply = memo(function Reply({ body, streaming = false }: { body: string; streaming?: boolean }) {
  const read = useMemo(createReader, [])
  const blocks = read(body)
  const lastIndex = blocks.length - 1
  const lastBlock = lastIndex >= 0 ? blocks[lastIndex] : undefined
  const showTrailingCursor = streaming && lastBlock?.kind !== 'code'
  return (
    <View style={replyStyles.root}>
      {blocks.map((block, index) => (
        <Part key={block.start} block={block} active={streaming && index === lastIndex} />
      ))}
      {showTrailingCursor && (
        <View style={blocks.length ? replyStyles.cursorRowTight : replyStyles.cursorRow}>
          <StreamingCursor />
        </View>
      )}
    </View>
  )
})
