import { createContext, memo, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import { Alert, Image, Linking, ScrollView, StyleSheet, Text, View, useWindowDimensions } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import { AlertCircle, Check, CheckSquare, ChevronRight, Code, Copy, Eye, FileText, Folder, Image as ImageIcon, Square, WrapText } from 'lucide-react-native'
import { IconButton, Txt, styles, useKit, useLayoutMetrics } from './kit'
import { FocusablePressable as Pressable } from './gestures'
import {
  artifactLink,
  createReader,
  fileLink,
  imageLink,
  isErrorDetailsFence,
  parseBoldInlineSegments,
  streamingTableRows,
  tableRows,
  webLink,
  type ArtifactLink,
  type Block,
  type FileLink,
  type ImageLink,
} from './markdown'
import { formatCodeLanguage, highlightCode, syntaxTokenStyles } from './codeHighlight'
import { AttachmentImageTile, CodePreviewSheet, ImageLightBox, isImageName } from './richMedia'
import { StreamingCursor, ThinkingOrb } from './chatLoading'
import { sanitizeStreamingInlineMarkdown, trimStreamingCodeBody } from './streamMotion'
import type { Artifact } from '../core'

export const ReplyFileHandlerContext = createContext<((link: FileLink) => void) | undefined>(undefined)
export const ReplyImageContext = createContext<{ hostId: string; conversationId: string; online: boolean } | undefined>(undefined)
export const ReplyArtifactsContext = createContext<ReadonlyMap<string, Artifact> | undefined>(undefined)

const HEADING_STYLES = {
  1: { fontSize: 19, lineHeight: 26, fontWeight: '600' as const, letterSpacing: -0.25 },
  2: { fontSize: 17, lineHeight: 24, fontWeight: '600' as const, letterSpacing: -0.15 },
  3: { fontSize: 15.5, lineHeight: 22, fontWeight: '600' as const },
}

const WEIGHT_STYLES = {
  '500': { fontWeight: '500' as const },
  '600': { fontWeight: '600' as const },
}

const INLINE_CODE_BG_LIGHT = 'rgba(28, 28, 30, 0.065)'
const INLINE_CODE_BG_DARK = 'rgba(255, 255, 255, 0.09)'
const CODE_HEADER_BG_LIGHT = 'rgba(28, 28, 30, 0.035)'
const CODE_HEADER_BG_DARK = 'rgba(255, 255, 255, 0.04)'

const replyStyles = StyleSheet.create({
  root: { gap: 11 },
  blockStack: { gap: 6 },
  bodyText: { fontSize: 15.5, lineHeight: 24 },
  headingTopLg: { marginTop: 10 },
  headingTopSm: { marginTop: 7 },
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
  inlineCode: { fontSize: 13.5, lineHeight: 20 },
  link: { textDecorationLine: 'underline' },
  fileLabel: { fontWeight: '500' },
  listRow: { flexDirection: 'row', alignItems: 'flex-start', gap: 8 },
  checkboxWrap: { paddingTop: 4 },
  bulletMarker: { minWidth: 10, fontSize: 15.5, lineHeight: 24, fontVariant: ['tabular-nums'] },
  orderedMarker: { minWidth: 18, fontSize: 15.5, lineHeight: 24, fontVariant: ['tabular-nums'] },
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
    paddingRight: 4,
    minHeight: 34,
    gap: 6,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  codeActions: { flexDirection: 'row', alignItems: 'center' },
  codeLang: { flex: 1, fontSize: 12, fontWeight: '500' },
  codeBodyPad: { paddingHorizontal: 14, paddingVertical: 12 },
  codeText: { writingDirection: 'ltr', textAlign: 'left' },
  cursorRow: { flexDirection: 'row', alignItems: 'center' },
})

const INLINE_MD_RE =
  /(!\[[^\]\n]{0,240}\]\((?:[^()\n]|\([^()\n]{1,80}\)){1,4096}\)|\[[^\]\n]{1,240}\]\((?:https:\/\/[^\s()]{1,2048}|<?artifact:[a-z0-9_./:-]{1,200}>?|(?:<?(?:file:\/\/|sandbox:|\/[^\s/]|~[\\/]|[A-Za-z]:[\\/]))(?:[^()\n]|\([^()\n]{1,80}\)){0,2048})\)|\*\*(?:\x60[^\x60\n]+\x60|[^*\n])+\*\*|~~[^~\n]+~~|\*(?!\s)[^*\n]+?(?<!\s)\*|\x60[^\x60\n]+\x60)/gi

function hasInlineMarkdownSyntax(text: string): boolean {
  return text.includes('*') || text.includes('\x60') || text.includes('[') || text.includes('~')
}

type RichSpanProps = {
  text: string
  headingLevel?: number
  headingTop?: boolean
  quote?: boolean
  weight?: '500' | '600'
  showCursor?: boolean
}

const PlainSpan = memo(function PlainSpan({
  text,
  headingLevel,
  headingTop,
  quote,
  weight,
  showCursor,
}: RichSpanProps) {
  const { c } = useKit()
  const headingStyle = headingLevel
    ? HEADING_STYLES[headingLevel === 1 ? 1 : headingLevel === 2 ? 2 : 3]
    : undefined
  const headingMargin =
    headingLevel && headingTop
      ? headingLevel === 1
        ? replyStyles.headingTopLg
        : replyStyles.headingTopSm
      : undefined
  return (
    <Txt
      kind={headingLevel ? 'title' : 'body'}
      selectable
      accessibilityRole={headingLevel ? 'header' : undefined}
      style={[
        headingStyle ?? replyStyles.bodyText,
        headingMargin,
        weight && WEIGHT_STYLES[weight],
        quote && { color: c.secondary },
      ]}
    >
      {text}
      {showCursor && <StreamingCursor inline />}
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
  const artifactsById = useContext(ReplyArtifactsContext)
  const resolved = img.kind === 'artifact' && img.artifactId ? artifactsById?.get(img.artifactId) : undefined
  return (
    <Text
      accessibilityRole="button"
      onPress={() => {
        feedback('select')
        if (img.kind === 'web' || img.kind === 'data') {
          onOpenLightBox({ uri: img.src, title: img.alt })
        } else if (resolved?.dataUrl) {
          onOpenLightBox({ uri: resolved.dataUrl, title: img.alt || resolved.name })
        } else if (resolved?.path) {
          onOpenFile({
            label: resolved.name || img.alt || 'image',
            path: resolved.path,
            displayName: resolved.name || img.alt || 'image',
            isDir: false,
            rawTarget: resolved.path,
          })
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
      {'\u2009' + (img.alt || resolved?.name || t('图片', 'Image'))}
    </Text>
  )
})

const FormattedSpan = memo(function FormattedSpan({
  text,
  headingLevel,
  headingTop,
  quote,
  weight,
  showCursor,
}: RichSpanProps) {
  const { c, dark, t, feedback, notice } = useKit()
  const onOpenFile = useContext(ReplyFileHandlerContext)
  const artifactsById = useContext(ReplyArtifactsContext)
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
  const openArtifact = useCallback(
    (al: ArtifactLink) => {
      feedback('select')
      const resolved = artifactsById?.get(al.artifactId)
      if (resolved) {
        if (resolved.dataUrl && isImageName(resolved.name, resolved.mimeType) && !resolved.path) {
          setInlineLightBox({ uri: resolved.dataUrl, title: resolved.name || al.label })
          return
        }
        if (resolved.path && onOpenFile) {
          onOpenFile({
            label: resolved.name || al.label,
            path: resolved.path,
            displayName: resolved.name || al.label,
            isDir: false,
            rawTarget: resolved.path,
          })
          return
        }
      }
      if (
        onOpenFile &&
        !al.label.includes('..') &&
        (/[./\\]/.test(al.label) || /\.[a-z0-9]{1,10}$/i.test(al.label))
      ) {
        onOpenFile({
          label: al.label,
          path: al.label,
          displayName: al.label,
          isDir: /[\\/]$/.test(al.label),
          rawTarget: al.rawTarget,
        })
        return
      }
      Clipboard.setStringAsync(resolved?.name || al.label)
        .then(() => notice(t('已复制名称 · ', 'Copied · ') + (resolved?.name || al.label)))
        .catch(() => notice(t('复制失败', 'Could not copy')))
    },
    [artifactsById, feedback, onOpenFile, notice, t],
  )
  const parts = useMemo(() => text.split(INLINE_MD_RE), [text])
  const headingStyle = headingLevel
    ? HEADING_STYLES[headingLevel === 1 ? 1 : headingLevel === 2 ? 2 : 3]
    : undefined
  const headingMargin =
    headingLevel && headingTop
      ? headingLevel === 1
        ? replyStyles.headingTopLg
        : replyStyles.headingTopSm
      : undefined
  const inlineCodeBg = dark ? INLINE_CODE_BG_DARK : INLINE_CODE_BG_LIGHT
  return (
    <>
      <Txt
        kind={headingLevel ? 'title' : 'body'}
        selectable
        accessibilityRole={headingLevel ? 'header' : undefined}
        style={[
          headingStyle ?? replyStyles.bodyText,
          headingMargin,
          weight && WEIGHT_STYLES[weight],
          quote && { color: c.secondary },
        ]}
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
          if (part.startsWith('**')) {
            const boldParts = parseBoldInlineSegments(part.slice(2, -2))
            return (
              <Text key={i} style={[replyStyles.bold, { color: c.text }]}>
                {boldParts.map((seg, j) =>
                  seg.kind === 'code' ? (
                    <Text
                      key={j}
                      style={[
                        styles.mono,
                        replyStyles.inlineCode,
                        replyStyles.bold,
                        { backgroundColor: inlineCodeBg, color: c.text },
                      ]}
                    >
                      {'\u2009' + seg.value + '\u2009'}
                    </Text>
                  ) : (
                    seg.value
                  ),
                )}
              </Text>
            )
          }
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
                  { backgroundColor: inlineCodeBg, color: c.text },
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
          const al = artifactLink(part)
          if (al) {
            const resolved = artifactsById?.get(al.artifactId)
            const isImg = resolved ? isImageName(resolved.name, resolved.mimeType) : false
            return (
              <Text
                key={i}
                accessibilityRole="button"
                onPress={() => openArtifact(al)}
                style={[replyStyles.fileLabel, { color: c.accent }]}
              >
                <View pointerEvents="none" collapsable={false} style={replyStyles.inlineIconWrap}>
                  {isImg ? (
                    <ImageIcon size={13.5} strokeWidth={1.9} color={c.accent} />
                  ) : (
                    <FileText size={13.5} strokeWidth={1.9} color={c.accent} />
                  )}
                </View>
                {'\u2009' + (al.label || resolved?.name || al.artifactId)}
              </Text>
            )
          }
          return part
        })}
        {showCursor && <StreamingCursor inline />}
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
      if (
        img &&
        (img.kind === 'web' || img.kind === 'data' || img.kind === 'artifact' || (img.kind === 'host' && !!img.path))
      ) {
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
  const artifactsById = useContext(ReplyArtifactsContext)
  const [open, setOpen] = useState(false)
  const [ratio, setRatio] = useState<number | undefined>(undefined)
  useEffect(() => {
    setRatio(undefined)
  }, [image.src])
  const maxW = Math.min(280, Math.max(170, Math.min(detailWidth, 780) - 96))
  const maxH = 220
  const { imgW, imgH } = useMemo(() => {
    if (!ratio || !Number.isFinite(ratio) || ratio <= 0) {
      return { imgW: maxW, imgH: Math.min(maxH, Math.round((maxW * 180) / 260)) }
    }
    const clamped = Math.max(0.45, Math.min(2.4, ratio))
    if (clamped >= maxW / maxH) {
      return { imgW: maxW, imgH: Math.max(88, Math.round(maxW / clamped)) }
    }
    return { imgW: Math.max(96, Math.round(maxH * clamped)), imgH: maxH }
  }, [ratio, maxW, maxH])
  const hostTileSize = Math.min(260, Math.max(150, Math.min(detailWidth, 780) - 96))

  if (image.kind === 'artifact') {
    const resolved = image.artifactId ? artifactsById?.get(image.artifactId) : undefined
    const baseName = image.alt || resolved?.name || t('图片', 'Image')
    if (resolved && imgCtx && (resolved.dataUrl || resolved.path)) {
      return (
        <AttachmentImageTile
          hostId={imgCtx.hostId}
          conversationId={imgCtx.conversationId}
          name={baseName}
          path={resolved.path}
          inlineUri={resolved.dataUrl}
          online={imgCtx.online}
          size={hostTileSize}
          onFallbackPress={
            resolved.path && onOpenFile
              ? () =>
                  onOpenFile({
                    label: baseName,
                    path: resolved.path!,
                    displayName: baseName,
                    isDir: false,
                    rawTarget: resolved.path!,
                  })
              : undefined
          }
        />
      )
    }
    return (
      <View
        style={{
          alignSelf: 'flex-start',
          paddingHorizontal: 11,
          paddingVertical: 7,
          borderRadius: 10,
          borderCurve: 'continuous',
          backgroundColor: c.surface,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
          flexDirection: 'row',
          alignItems: 'center',
          gap: 6,
        }}
      >
        <ImageIcon size={13.5} strokeWidth={1.85} color={c.muted} />
        <Txt kind="meta" numberOfLines={1} style={{ color: c.secondary }}>
          {baseName}
        </Txt>
      </View>
    )
  }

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
          resizeMode="cover"
          onLoad={({ nativeEvent }) => {
            const w = nativeEvent?.source?.width
            const h = nativeEvent?.source?.height
            if (w && h && w > 0 && h > 0) {
              const next = w / h
              setRatio((prev) => (prev !== undefined && Math.abs(prev - next) < 0.01 ? prev : next))
            }
          }}
          style={{ width: imgW, height: imgH }}
        />
      </Pressable>
      {open && <ImageLightBox uri={image.src} title={image.alt} onClose={() => setOpen(false)} />}
    </>
  )
})

const RichBlock = memo(function RichBlock({
  text,
  quote,
  showCursor,
}: {
  text: string
  quote?: boolean
  showCursor?: boolean
}) {
  const { c } = useKit()
  const segments = useMemo(() => splitListSegments(text), [text])
  if (segments.length === 1 && segments[0]!.kind === 'paragraph') {
    return <RichSpan text={segments[0]!.text} quote={quote} showCursor={showCursor} />
  }
  const lastIdx = segments.length - 1
  const needsFallbackCursor = Boolean(showCursor && (lastIdx < 0 || segments[lastIdx]!.kind === 'image'))
  return (
    <View style={replyStyles.blockStack}>
      {segments.map((seg, i) => {
        const segCursor = Boolean(showCursor && i === lastIdx)
        return seg.kind === 'paragraph' ? (
          <RichSpan key={i} text={seg.text} quote={quote} showCursor={segCursor} />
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
              <RichSpan text={seg.text} quote={quote} showCursor={segCursor} />
            </View>
          </View>
        )
      })}
      {needsFallbackCursor && (
        <View style={replyStyles.cursorRow}>
          <StreamingCursor />
        </View>
      )}
    </View>
  )
})

function measureCellDisplayUnits(raw: string): number {
  let text = raw.trim()
  if (!text) return 0
  if (text.includes('](')) {
    text = text.replace(/!?\[([^\]\n]*)\]\([^)\n]*\)/g, '$1')
  }
  let units = 0
  for (let i = 0; i < text.length; i++) {
    const ch = text.charCodeAt(i)
    // Skip common inline markdown markers (`*`, `~`, `` ` ``) from visual width estimate
    if (ch === 42 || ch === 126 || ch === 96) continue
    units += ch > 0x024f ? 1.85 : 1
  }
  return units
}

function computeTableColumnWidths(rows: string[][], fontScale: number, streaming = false): number[] {
  const colCount = rows[0]?.length ?? 0
  if (!colCount) return []
  const scale = Math.max(1, fontScale)
  const minW = Math.ceil(92 * scale)
  const maxW = Math.ceil(220 * scale)
  const step = streaming ? Math.ceil(24 * scale) : 1
  const widths = new Array<number>(colCount)
  for (let j = 0; j < colCount; j++) {
    let maxUnits = 0
    for (let i = 0; i < rows.length; i++) {
      const cell = rows[i]?.[j]
      if (!cell) continue
      const u = measureCellDisplayUnits(cell) * (i === 0 ? 1.06 : 1)
      if (u > maxUnits) maxUnits = u
    }
    const raw = Math.ceil((28 + maxUnits * 8.5) * scale)
    const quantized = step > 1 ? Math.ceil(raw / step) * step : raw
    widths[j] = Math.max(minW, Math.min(maxW, quantized))
  }
  return widths
}

const Table = memo(function Table({ rows, active = false }: { rows: string[][]; active?: boolean }) {
  const { c } = useKit()
  const { fontScale } = useWindowDimensions()
  const colWidths = useMemo(() => computeTableColumnWidths(rows, fontScale, active), [rows, fontScale, active])
  const fallbackColWidth = Math.ceil(128 * Math.max(1, fontScale))
  return (
    <ScrollView horizontal nestedScrollEnabled directionalLockEnabled showsHorizontalScrollIndicator={false}>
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
                    width: colWidths[j] ?? fallbackColWidth,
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

const QuotePart = memo(function QuotePart({ body, showCursor }: { body: string; showCursor?: boolean }) {
  const { c } = useKit()
  return (
    <View style={[replyStyles.quote, { borderLeftColor: c.border }]}>
      <RichBlock text={body} quote showCursor={showCursor} />
    </View>
  )
})

const ErrorDetailsDisclosure = memo(function ErrorDetailsDisclosure({ body }: { body: string }) {
  const { c, t, feedback, notice } = useKit()
  const [open, setOpen] = useState(false)
  const trimmed = body.trim()
  const copy = useCallback(() => {
    if (!trimmed) return
    Clipboard.setStringAsync(trimmed)
      .then(() => {
        feedback('confirm')
        notice(t('已复制错误详情', 'Error details copied'))
      })
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }, [trimmed, feedback, notice, t])
  return (
    <View style={{ gap: 6 }}>
      <Pressable
        accessibilityRole="button"
        accessibilityState={{ expanded: open }}
        hitSlop={{ top: 6, bottom: 6, left: 4, right: 4 }}
        onPress={() => {
          feedback('select')
          setOpen((v) => !v)
        }}
        style={({ pressed }) => [
          styles.row,
          {
            alignSelf: 'flex-start',
            gap: 6,
            paddingHorizontal: 10,
            paddingVertical: 5,
            borderRadius: 999,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : c.surface,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
          },
        ]}
      >
        <AlertCircle size={13} strokeWidth={1.85} color={c.muted} />
        <Txt kind="meta" style={{ fontSize: 12.5, fontWeight: '500', color: c.secondary }}>
          {t('查看错误详情', 'Error details')}
        </Txt>
        <ChevronRight
          size={12.5}
          strokeWidth={2}
          color={c.muted}
          style={open ? { transform: [{ rotate: '90deg' }] } : undefined}
        />
      </Pressable>
      {open && !!trimmed && (
        <View
          style={{
            backgroundColor: c.surface,
            borderRadius: 10,
            borderCurve: 'continuous',
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
            paddingHorizontal: 12,
            paddingVertical: 10,
            gap: 8,
          }}
        >
          <View style={[styles.row, { justifyContent: 'space-between', gap: 8 }]}>
            <Txt kind="meta" style={{ fontSize: 11.5, color: c.muted }}>
              {t('诊断信息', 'Diagnostics')}
            </Txt>
            <IconButton icon={Copy} size={13.5} compact color={c.muted} label={t('复制', 'Copy')} onPress={copy} />
          </View>
          <Txt kind="mono" selectable style={{ fontSize: 12, lineHeight: 17.5, color: c.secondary }}>
            {trimmed}
          </Txt>
        </View>
      )}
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

  const displayBody = useMemo(
    () => (active ? trimStreamingCodeBody(block.body) : block.body),
    [active, block.body],
  )
  const langLower = (block.language || '').trim().toLowerCase()
  const previewKind: 'html' | 'svg' | undefined =
    block.kind === 'code' && !active
      ? langLower === 'svg' || (langLower === 'xml' && /<svg[\s>]/i.test(displayBody))
        ? 'svg'
        : langLower === 'html'
          ? 'html'
          : undefined
      : undefined
  const tokens = useMemo(
    () => (block.kind === 'code' && !active ? highlightCode(displayBody, block.language) : null),
    [block.kind, displayBody, block.language, active],
  )
  const tokenStyles = syntaxTokenStyles(dark)

  const copy = useCallback(() => {
    Clipboard.setStringAsync(displayBody)
      .then(() => {
        setCopied(true)
        feedback('confirm')
        notice(t('已复制', 'Copied'))
      })
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }, [displayBody, feedback, notice, t])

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
        : displayBody}
    </Txt>
  )

  const languageLabel = block.language?.trim() ? formatCodeLanguage(block.language) : 'Code'
  const codeHeaderBg = dark ? CODE_HEADER_BG_DARK : CODE_HEADER_BG_LIGHT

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
        <View
          style={[
            styles.row,
            replyStyles.codeHeader,
            { backgroundColor: codeHeaderBg, borderColor: c.border },
          ]}
        >
          {active ? (
            <ThinkingOrb size={13} color={c.accent} />
          ) : (
            <Code size={14} strokeWidth={1.75} color={c.muted} />
          )}
          <Txt kind="mono" numberOfLines={1} style={[replyStyles.codeLang, { color: c.muted }]}>
            {languageLabel}
          </Txt>
          <View style={replyStyles.codeActions}>
            {previewKind && (
              <IconButton
                icon={Eye}
                size={15}
                compact
                color={c.accent}
                label={t('预览渲染', 'Preview')}
                onPress={openPreview}
              />
            )}
            <IconButton
              icon={WrapText}
              size={14.5}
              compact
              color={wrapped ? c.accent : c.muted}
              label={t('自动换行', 'Toggle wrap')}
              onPress={toggleWrap}
            />
            <IconButton
              icon={copied ? Check : Copy}
              size={15}
              compact
              color={copied ? c.success : c.muted}
              label={t('复制代码', 'Copy code')}
              onPress={copy}
            />
          </View>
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

const TablePart = memo(function TablePart({
  block,
  active = false,
  showCursor = false,
}: {
  block: Block
  active?: boolean
  showCursor?: boolean
}) {
  const rows = useMemo(
    () => (active ? (streamingTableRows(block.body) ?? tableRows(block.body)) : tableRows(block.body)),
    [block.body, active],
  )
  if (rows) {
    if (!showCursor) return <Table rows={rows} active={active} />
    return (
      <View style={replyStyles.blockStack}>
        <Table rows={rows} active={active} />
        <View style={replyStyles.cursorRow}>
          <StreamingCursor />
        </View>
      </View>
    )
  }
  return <CodePart block={block} active={active} />
})

const Part = memo(function Part({
  block,
  first = false,
  active = false,
  showCursor = false,
}: {
  block: Block
  first?: boolean
  active?: boolean
  showCursor?: boolean
}) {
  if (block.kind === 'hr') {
    if (!showCursor) return <HrPart />
    return (
      <View style={replyStyles.blockStack}>
        <HrPart />
        <View style={replyStyles.cursorRow}>
          <StreamingCursor />
        </View>
      </View>
    )
  }
  if (block.kind === 'table') return <TablePart block={block} active={active} showCursor={showCursor} />
  if (block.kind === 'code') {
    if (isErrorDetailsFence(block.language)) return <ErrorDetailsDisclosure body={block.body} />
    return <CodePart block={block} active={active} />
  }
  const renderedBody = active ? sanitizeStreamingInlineMarkdown(block.body) : block.body
  if (block.kind === 'quote') return <QuotePart body={renderedBody} showCursor={showCursor} />
  if (block.kind === 'heading') {
    return (
      <RichSpan
        text={renderedBody}
        headingLevel={block.level || 2}
        headingTop={!first}
        showCursor={showCursor}
      />
    )
  }
  return <RichBlock text={renderedBody} showCursor={showCursor} />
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
        <Part
          key={block.start}
          block={block}
          first={index === 0}
          active={streaming && index === lastIndex}
          showCursor={showTrailingCursor && index === lastIndex}
        />
      ))}
      {showTrailingCursor && blocks.length === 0 && (
        <View style={replyStyles.cursorRow}>
          <StreamingCursor />
        </View>
      )}
    </View>
  )
})
