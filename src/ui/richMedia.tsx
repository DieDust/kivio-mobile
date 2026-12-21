import { memo, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  Alert,
  Image,
  Linking,
  Modal,
  Platform,
  ScrollView,
  StyleSheet,
  View,
  useWindowDimensions,
} from 'react-native'
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context'
import { WebView, type WebViewMessageEvent } from 'react-native-webview'
import * as Clipboard from 'expo-clipboard'
import { File } from 'expo-file-system'
import { Check, Copy, FileCode, FileText, Image as ImageIcon, Maximize2, RefreshCw, Sparkles, X, ZoomIn, ZoomOut } from 'lucide-react-native'
import { mobile, type Artifact, type HtmlRenderRef } from '../core'
import { observeEscape } from '../system'
import { extractBase64FromImageDataUrl } from './attachmentFlow'
import { FocusablePressable as Pressable } from './gestures'
import { MediaTileSkeleton, ThinkingOrb } from './chatLoading'
import { IconButton, SurfaceCard, Txt, styles, useKit, useLayoutMetrics } from './kit'
import type { FileLink } from './markdown'
import { MediaLruCache, buildThemedHtml, decodeDataUrlText, isImageName } from './richMediaUtils'
export { buildThemedHtml, decodeDataUrlText, isImageName } from './richMediaUtils'

const ALL_ORIENTATIONS = ['portrait', 'portrait-upside-down', 'landscape', 'landscape-left', 'landscape-right'] as const

// Byte-budgeted in-memory LRU cache (16 MiB / 32 items) so scrolling FlatList never refetches
// attachments or HTML cards, while staying bounded on low-RAM mobile devices and purging on revoke.
const mediaCache = new MediaLruCache(32, 16 * 1024 * 1024, 4 * 1024 * 1024)
const ASPECT_RATIO_CACHE_LIMIT = 64
const aspectRatioCache = new Map<string, number>()

function readMediaCache(key: string): string | undefined {
  return mediaCache.get(key)
}
function writeMediaCache(key: string, value: string) {
  mediaCache.set(key, value)
}
function readAspectRatio(key: string): number | undefined {
  if (!key) return undefined
  const hit = aspectRatioCache.get(key)
  if (hit === undefined) return undefined
  aspectRatioCache.delete(key)
  aspectRatioCache.set(key, hit)
  return hit
}
function writeAspectRatio(key: string, ratio: number) {
  if (!key || !Number.isFinite(ratio) || ratio <= 0) return
  if (aspectRatioCache.has(key)) aspectRatioCache.delete(key)
  else if (aspectRatioCache.size >= ASPECT_RATIO_CACHE_LIMIT) {
    const oldest = aspectRatioCache.keys().next().value
    if (oldest !== undefined) aspectRatioCache.delete(oldest)
  }
  aspectRatioCache.set(key, ratio)
}
export function purgeMediaCache(hostId?: string) {
  mediaCache.purge(hostId ? `${hostId}:` : undefined)
  if (!hostId) {
    aspectRatioCache.clear()
  } else {
    const prefix = `${hostId}:`
    for (const key of aspectRatioCache.keys()) {
      if (key.startsWith(prefix)) aspectRatioCache.delete(key)
    }
  }
}

function fitNaturalImageFrame(
  ratio: number | undefined,
  fallbackSize: number,
  maxWidth: number,
  maxHeight: number,
): { width: number; height: number } {
  if (!ratio || !Number.isFinite(ratio) || ratio <= 0) {
    const side = Math.min(fallbackSize, maxWidth, maxHeight)
    return { width: side, height: side }
  }
  const clamped = Math.max(0.45, Math.min(2.4, ratio))
  if (clamped >= maxWidth / maxHeight) {
    return { width: maxWidth, height: Math.max(88, Math.round(maxWidth / clamped)) }
  }
  return { width: Math.max(96, Math.round(maxHeight * clamped)), height: maxHeight }
}

export function ImageLightBox({
  uri,
  title,
  onClose,
}: {
  uri: string
  title?: string
  onClose: () => void
}) {
  const { t, feedback, notice } = useKit()
  const { width, height } = useWindowDimensions()
  const insets = useSafeAreaInsets()
  const [androidZoomed, setAndroidZoomed] = useState(false)
  const [copied, setCopied] = useState(false)
  const lastTapRef = useRef(0)
  useEffect(() => observeEscape(onClose), [onClose])
  useEffect(() => {
    if (!copied) return
    const timer = setTimeout(() => setCopied(false), 1500)
    return () => clearTimeout(timer)
  }, [copied])

  const copyImage = async () => {
    try {
      let base64 = extractBase64FromImageDataUrl(uri)
      if (!base64 && uri.startsWith('file://')) {
        base64 = (await new File(uri).base64()).replace(/\s+/g, '')
      }
      if (!base64) {
        notice(t('此图片暂不支持直接复制', 'Cannot copy this image directly'))
        return
      }
      await Clipboard.setImageAsync(base64)
      setCopied(true)
      feedback('confirm')
      notice(t('已复制图片', 'Image copied'))
    } catch {
      notice(t('复制图片失败', 'Could not copy image'))
    }
  }

  const baseW = Math.max(160, width - insets.left - insets.right - 24)
  const baseH = Math.max(160, height - insets.top - insets.bottom - 92)
  const toggleZoom = () => {
    feedback('select')
    setAndroidZoomed((z) => !z)
  }
  const handleImagePress = () => {
    if (Platform.OS !== 'android') return
    const now = Date.now()
    if (now - lastTapRef.current < 320) {
      lastTapRef.current = 0
      toggleZoom()
    } else {
      lastTapRef.current = now
    }
  }

  return (
    <Modal
      visible
      transparent
      statusBarTranslucent
      navigationBarTranslucent
      supportedOrientations={[...ALL_ORIENTATIONS]}
      animationType="fade"
      onRequestClose={onClose}
    >
      <View style={{ flex: 1, backgroundColor: 'rgba(10, 10, 14, 0.94)' }}>
        <SafeAreaView style={{ flex: 1 }}>
          <View
            style={[
              styles.row,
              {
                paddingHorizontal: 16,
                paddingVertical: 10,
                justifyContent: 'space-between',
                gap: 4,
              },
            ]}
          >
            <Txt
              kind="label"
              numberOfLines={1}
              style={{ flex: 1, color: '#f5f5f7', fontSize: 14.5 }}
            >
              {title || t('图片预览', 'Image preview')}
            </Txt>
            {(uri.startsWith('data:image/') || uri.startsWith('file://')) && (
              <IconButton
                icon={copied ? Check : Copy}
                color={copied ? '#4ade80' : '#f5f5f7'}
                label={copied ? t('已复制图片', 'Image copied') : t('复制图片', 'Copy image')}
                onPress={() => void copyImage()}
              />
            )}
            {Platform.OS === 'android' && (
              <IconButton
                icon={androidZoomed ? ZoomOut : ZoomIn}
                color="#f5f5f7"
                label={androidZoomed ? t('还原尺寸', 'Reset zoom') : t('放大查看', 'Zoom in')}
                onPress={toggleZoom}
              />
            )}
            <IconButton icon={X} color="#f5f5f7" label={t('关闭', 'Close')} onPress={onClose} />
          </View>
          {Platform.OS === 'android' && androidZoomed ? (
            <ScrollView
              style={{ flex: 1 }}
              contentContainerStyle={{ flexGrow: 1 }}
              showsHorizontalScrollIndicator={false}
              showsVerticalScrollIndicator={false}
            >
              <ScrollView
                horizontal
                nestedScrollEnabled
                contentContainerStyle={{ flexGrow: 1, justifyContent: 'center', alignItems: 'center', padding: 12 }}
                showsHorizontalScrollIndicator={false}
              >
                <Pressable accessibilityRole="button" accessibilityLabel={t('双击缩放', 'Double tap to zoom')} onPress={handleImagePress}>
                  <Image
                    source={{ uri }}
                    resizeMode="contain"
                    style={{ width: Math.round(baseW * 2.2), height: Math.round(baseH * 2.2) }}
                  />
                </Pressable>
              </ScrollView>
            </ScrollView>
          ) : (
            <ScrollView
              style={{ flex: 1 }}
              contentContainerStyle={{
                flexGrow: 1,
                justifyContent: 'center',
                alignItems: 'center',
                padding: 12,
              }}
              maximumZoomScale={4}
              minimumZoomScale={1}
              bouncesZoom
              showsHorizontalScrollIndicator={false}
              showsVerticalScrollIndicator={false}
              centerContent
            >
              {Platform.OS === 'android' ? (
                <Pressable accessibilityRole="button" accessibilityLabel={t('双击缩放', 'Double tap to zoom')} onPress={handleImagePress}>
                  <Image source={{ uri }} resizeMode="contain" style={{ width: baseW, height: baseH }} />
                </Pressable>
              ) : (
                <Image source={{ uri }} resizeMode="contain" style={{ width: baseW, height: baseH }} />
              )}
            </ScrollView>
          )}
        </SafeAreaView>
      </View>
    </Modal>
  )
}

const HTML_CARD_BASE_URL = 'https://html-render.invalid/'

export function HtmlCardWebView({
  html,
  title,
  initialHeight = 320,
  inline = true,
  onSendPrompt,
}: {
  html: string
  title: string
  initialHeight?: number
  inline?: boolean
  onSendPrompt?: (prompt: string) => void
}) {
  const { c, dark, t, notice } = useKit()
  const webRef = useRef<WebView<object>>(null)
  const [measured, setMeasured] = useState(Math.min(inline ? 640 : 1200, Math.max(110, initialHeight)))
  const doc = useMemo(() => buildThemedHtml(html, c, dark, inline), [html, c, dark, inline])

  const handleMessage = useCallback(
    (event: WebViewMessageEvent) => {
      try {
        const msg = JSON.parse(event.nativeEvent.data) as Record<string, unknown>
        if (msg.type === 'kivio_height' && typeof msg.height === 'number' && Number.isFinite(msg.height)) {
          const clamped = Math.min(inline ? 680 : 1600, Math.max(88, Math.ceil(msg.height)))
          setMeasured(clamped)
        } else if (msg.type === 'kivio_send_prompt' && typeof msg.text === 'string' && msg.text.trim()) {
          if (onSendPrompt) {
            onSendPrompt(msg.text.trim())
          } else {
            notice(t('此页面暂不可直接发送消息', 'Sending from this view is unavailable'))
          }
        } else if (msg.type === 'kivio_open_url' && typeof msg.url === 'string' && /^https:\/\//i.test(msg.url)) {
          Alert.alert(t('在浏览器打开？', 'Open in browser?'), msg.url, [
            { text: t('取消', 'Cancel'), style: 'cancel' },
            {
              text: t('打开', 'Open'),
              onPress: () => Linking.openURL(msg.url as string).catch(() => notice(t('无法打开链接', 'Cannot open link'))),
            },
          ])
        }
      } catch {
        // Ignore non-JSON postMessage payloads from page scripts.
      }
    },
    [inline, onSendPrompt, notice, t],
  )

  return (
    <View style={inline ? { height: measured, width: '100%' } : { flex: 1, minHeight: 360 }}>
      <WebView<object>
        ref={webRef}
        source={{ html: doc, baseUrl: HTML_CARD_BASE_URL }}
        accessibilityLabel={title}
        originWhitelist={['*']}
        incognito
        javaScriptEnabled
        domStorageEnabled={false}
        allowFileAccess={false}
        setSupportMultipleWindows={false}
        setBuiltInZoomControls={false}
        mixedContentMode="never"
        allowsInlineMediaPlayback
        scrollEnabled={!inline || measured >= 680}
        nestedScrollEnabled={inline && measured >= 680}
        bounces={!inline}
        overScrollMode={inline ? 'never' : 'always'}
        showsHorizontalScrollIndicator={false}
        style={{ flex: 1, backgroundColor: 'transparent' }}
        onContentProcessDidTerminate={() => webRef.current?.reload()}
        onRenderProcessGone={() => webRef.current?.reload()}
        onMessage={handleMessage}
        onShouldStartLoadWithRequest={(req) => {
          if (req.url === 'about:blank' || req.url === HTML_CARD_BASE_URL || req.url.startsWith('data:')) return true
          if (/^https:\/\//i.test(req.url)) {
            Alert.alert(t('在浏览器打开？', 'Open in browser?'), req.url, [
              { text: t('取消', 'Cancel'), style: 'cancel' },
              {
                text: t('打开', 'Open'),
                onPress: () => Linking.openURL(req.url).catch(() => notice(t('无法打开链接', 'Cannot open link'))),
              },
            ])
          }
          return false
        }}
      />
    </View>
  )
}

export const InlineHtmlRenderCard = memo(function InlineHtmlRenderCard({
  hostId,
  conversationId,
  reference,
  online,
  onSendPrompt,
}: {
  hostId: string
  conversationId: string
  reference: HtmlRenderRef
  online: boolean
  onSendPrompt?: (prompt: string) => void
}) {
  const { c, t } = useKit()
  const cacheKey = `${hostId}:html:${conversationId}:${reference.attachmentId}`
  const [html, setHtml] = useState<string | undefined>(() => readMediaCache(cacheKey))
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState(false)
  const [fullscreen, setFullscreen] = useState(false)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => (fullscreen ? observeEscape(() => setFullscreen(false)) : undefined), [fullscreen])

  useEffect(() => {
    const cached = readMediaCache(cacheKey)
    if (cached) {
      setHtml(cached)
      return
    }
    if (!online || !mobile.readAttachment) return
    let active = true
    setLoading(true)
    setError(false)
    mobile
      .readAttachment(hostId, { conversationId, path: `${reference.attachmentId}.html` })
      .then((res) => {
        if (!active) return
        const decoded = decodeDataUrlText(res.data)
        if (!decoded) {
          setError(true)
          return
        }
        writeMediaCache(cacheKey, decoded)
        setHtml(decoded)
      })
      .catch(() => {
        if (active) setError(true)
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
    }
  }, [cacheKey, hostId, conversationId, reference.attachmentId, online, attempt])

  return (
    <>
      <SurfaceCard style={{ overflow: 'hidden', borderRadius: 16 }}>
        <View
          style={[
            styles.row,
            {
              paddingStart: 12,
              paddingEnd: 4,
              minHeight: 38,
              backgroundColor: c.surface,
              borderBottomWidth: StyleSheet.hairlineWidth,
              borderColor: c.border,
              gap: 6,
            },
          ]}
        >
          <Sparkles size={14} strokeWidth={1.85} color={c.accent} />
          <Txt kind="meta" numberOfLines={1} style={{ flex: 1, fontWeight: '600', color: c.text }}>
            {reference.title}
          </Txt>
          {html && (
            <IconButton
              icon={Maximize2}
              size={15}
              color={c.muted}
              label={t('全屏查看卡片', 'Expand card')}
              onPress={() => setFullscreen(true)}
            />
          )}
          {error && online && (
            <IconButton
              icon={RefreshCw}
              size={15}
              color={c.muted}
              label={t('重试加载', 'Reload card')}
              onPress={() => setAttempt((n) => n + 1)}
            />
          )}
        </View>
        {html ? (
          <HtmlCardWebView
            html={html}
            title={reference.title}
            initialHeight={reference.height}
            inline
            onSendPrompt={onSendPrompt}
          />
        ) : loading ? (
          <MediaTileSkeleton
            height={Math.min(240, Math.max(128, Math.round((reference.height ?? 200) * 0.6)))}
            label={t('正在加载交互卡片…', 'Loading interactive card…')}
          />
        ) : (
          <View style={{ padding: 14, gap: 6 }}>
            <Txt kind="meta" style={{ color: c.muted }}>
              {online
                ? t('暂未能加载此卡片，请重试或刷新对话。', 'Could not load this card. Try reloading.')
                : t('电脑离线，恢复连接后显示交互卡片。', 'Computer offline. Reconnect to view interactive card.')}
            </Txt>
          </View>
        )}
      </SurfaceCard>
      {fullscreen && html && (
        <Modal
          visible
          animationType="slide"
          statusBarTranslucent
          navigationBarTranslucent
          presentationStyle={Platform.OS === 'ios' ? 'pageSheet' : 'fullScreen'}
          supportedOrientations={[...ALL_ORIENTATIONS]}
          onRequestClose={() => setFullscreen(false)}
        >
          <SafeAreaView
            edges={Platform.OS === 'ios' ? ['bottom', 'left', 'right'] : undefined}
            style={{ flex: 1, backgroundColor: c.bg }}
          >
            <View
              style={[
                styles.row,
                {
                  paddingStart: 18,
                  paddingEnd: 8,
                  minHeight: 52,
                  borderBottomWidth: StyleSheet.hairlineWidth,
                  borderColor: c.border,
                },
              ]}
            >
              <Txt kind="title" numberOfLines={1} style={{ flex: 1, fontSize: 16 }}>
                {reference.title}
              </Txt>
              <IconButton icon={X} label={t('关闭', 'Close')} onPress={() => setFullscreen(false)} />
            </View>
            <HtmlCardWebView
              html={html}
              title={reference.title}
              initialHeight={reference.height}
              inline={false}
              onSendPrompt={(prompt) => {
                setFullscreen(false)
                onSendPrompt?.(prompt)
              }}
            />
          </SafeAreaView>
        </Modal>
      )}
    </>
  )
})

export function CodePreviewSheet({
  kind,
  source,
  onClose,
}: {
  kind: 'html' | 'svg'
  source: string
  onClose: () => void
}) {
  const { c, t } = useKit()
  useEffect(() => observeEscape(onClose), [onClose])
  const title = kind === 'svg' ? t('SVG 预览', 'SVG preview') : t('HTML 预览', 'HTML preview')
  const html = useMemo(
    () =>
      kind === 'svg'
        ? `<div style="display:flex;justify-content:center;align-items:center;min-height:160px;padding:8px">${source}</div>`
        : source,
    [kind, source],
  )
  return (
    <Modal
      visible
      animationType="slide"
      statusBarTranslucent
      navigationBarTranslucent
      presentationStyle={Platform.OS === 'ios' ? 'pageSheet' : 'fullScreen'}
      supportedOrientations={[...ALL_ORIENTATIONS]}
      onRequestClose={onClose}
    >
      <SafeAreaView
        edges={Platform.OS === 'ios' ? ['bottom', 'left', 'right'] : undefined}
        style={{ flex: 1, backgroundColor: c.bg }}
      >
        <View
          style={[
            styles.row,
            {
              paddingStart: 18,
              paddingEnd: 8,
              minHeight: 52,
              borderBottomWidth: StyleSheet.hairlineWidth,
              borderColor: c.border,
            },
          ]}
        >
          <Txt kind="title" numberOfLines={1} style={{ flex: 1, fontSize: 16 }}>
            {title}
          </Txt>
          <IconButton icon={X} label={t('关闭', 'Close')} onPress={onClose} />
        </View>
        <HtmlCardWebView html={html} title={title} initialHeight={420} inline={false} />
      </SafeAreaView>
    </Modal>
  )
}

export const AttachmentImageTile = memo(function AttachmentImageTile({
  hostId,
  conversationId,
  name,
  path,
  inlineUri,
  online,
  size = 136,
  onFallbackPress,
}: {
  hostId: string
  conversationId: string
  name: string
  path?: string
  inlineUri?: string
  online: boolean
  size?: number
  onFallbackPress?: () => void
}) {
  const { c, t, feedback } = useKit()
  const { detailWidth } = useLayoutMetrics()
  const useNaturalAspect = size >= 150
  const maxAvailableWidth = Math.max(112, Math.min(detailWidth, 780) - 84)
  const tileSize = Math.min(size, maxAvailableWidth)
  const thumbKey = path ? `${hostId}:thumb:${conversationId}:${path}` : ''
  const ratioKey = thumbKey || (inlineUri ? `inline:${inlineUri.slice(0, 96)}:${inlineUri.length}` : '')
  const [thumb, setThumb] = useState<string | undefined>(() => inlineUri || (thumbKey ? readMediaCache(thumbKey) : undefined))
  const [naturalRatio, setNaturalRatio] = useState<number | undefined>(() =>
    useNaturalAspect ? readAspectRatio(ratioKey) : undefined,
  )
  const [failed, setFailed] = useState<false | 'forbidden' | 'missing' | 'generic'>(false)
  const [retryCount, setRetryCount] = useState(0)
  const [fullUri, setFullUri] = useState<string | null>(null)
  const [opening, setOpening] = useState(false)
  const mounted = useRef(true)

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])

  useEffect(() => {
    if (!useNaturalAspect) return
    setNaturalRatio(readAspectRatio(ratioKey))
  }, [useNaturalAspect, ratioKey])

  const frame = useMemo(() => {
    if (!useNaturalAspect) return { width: tileSize, height: tileSize }
    const maxW = Math.min(240, maxAvailableWidth)
    return fitNaturalImageFrame(naturalRatio, tileSize, maxW, 220)
  }, [useNaturalAspect, naturalRatio, tileSize, maxAvailableWidth])

  const isLocalPath = Boolean(path && (path.includes('/') || path.includes('\\')))
  const isAbsolute = Boolean(path && /^(?:\/|~[\\/]|[A-Za-z]:[\\/])/.test(path))

  const readImageWithFallback = async (preferThumb: boolean) => {
    if (!path || !mobile.readAttachment) throw new Error('UNAVAILABLE')
    const baseArgs = {
      conversationId: isLocalPath ? undefined : conversationId,
      path,
    }
    const attempts: { conversationId?: string; path: string; thumbnail?: boolean; workspaceRelative?: boolean }[] = preferThumb
      ? [
          { ...baseArgs, thumbnail: true },
          { ...baseArgs, thumbnail: false },
        ]
      : [{ ...baseArgs, thumbnail: false }]
    if (!isAbsolute && isLocalPath) {
      attempts.push({ conversationId, path, thumbnail: false, workspaceRelative: true })
    }
    let lastError: unknown
    for (const attempt of attempts) {
      try {
        return await mobile.readAttachment(hostId, attempt)
      } catch (err) {
        lastError = err
      }
    }
    throw lastError ?? new Error('READ_FAILED')
  }

  useEffect(() => {
    if (inlineUri) {
      setThumb(inlineUri)
      setFailed(false)
      return
    }
    if (!path || !online || !mobile.readAttachment) {
      setThumb(thumbKey ? readMediaCache(thumbKey) : undefined)
      return
    }
    const cached = readMediaCache(thumbKey)
    if (cached) {
      setThumb(cached)
      setFailed(false)
      return
    }
    let cancelled = false
    setThumb(undefined)
    setFailed(false)
    readImageWithFallback(true)
      .then((res) => {
        if (cancelled || !mounted.current) return
        writeMediaCache(thumbKey, res.data)
        setThumb(res.data)
        setFailed(false)
      })
      .catch((err) => {
        if (cancelled || !mounted.current) return
        const msg = err instanceof Error ? err.message : String(err ?? '')
        if (/403|forbidden|denied|unauthorized|unknown command/i.test(msg)) setFailed('forbidden')
        else if (/404|not found|不存在|enoent/i.test(msg)) setFailed('missing')
        else setFailed('generic')
      })
    return () => {
      cancelled = true
    }
  }, [hostId, conversationId, path, inlineUri, online, thumbKey, retryCount])

  const openFull = async () => {
    feedback('select')
    if (inlineUri) {
      setFullUri(inlineUri)
      return
    }
    if (failed && !thumb) {
      if (online && path && mobile.readAttachment) {
        setRetryCount((n) => n + 1)
      } else if (onFallbackPress) {
        onFallbackPress()
      }
      return
    }
    if (!path || !mobile.readAttachment) return
    const fullKey = `${hostId}:full:${conversationId}:${path}`
    const cached = readMediaCache(fullKey)
    if (cached) {
      setFullUri(cached)
      return
    }
    if (!online) {
      if (thumb) setFullUri(thumb)
      return
    }
    setOpening(true)
    try {
      const res = await readImageWithFallback(false)
      writeMediaCache(fullKey, res.data)
      if (mounted.current) setFullUri(res.data)
    } catch {
      if (mounted.current) {
        if (thumb) setFullUri(thumb)
        else if (onFallbackPress) onFallbackPress()
      }
    } finally {
      if (mounted.current) setOpening(false)
    }
  }

  if (!thumb && (failed || !online || !path)) {
    const reason = !online
      ? t('离线无法加载图片', 'Offline · image unavailable')
      : failed === 'forbidden'
        ? t('电脑端限制访问或需升级 Kivio · 点击重试', 'Restricted or host needs update · Tap to retry')
        : failed === 'missing'
          ? t('电脑端图片不存在', 'Image not found on computer')
          : t('无法加载图片 · 点击重试', 'Could not load image · Tap to retry')
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('重试加载图片 ', 'Retry image ') + name}
        onPress={openFull}
        style={({ pressed }) => [
          styles.row,
          {
            alignSelf: 'flex-start',
            maxWidth: '100%',
            gap: 10,
            paddingHorizontal: 12,
            paddingVertical: 9,
            borderRadius: 12,
            borderCurve: 'continuous',
            backgroundColor: pressed ? c.hover : c.surface,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
          },
        ]}
      >
        <View
          style={[
            styles.centered,
            {
              width: 34,
              height: 34,
              borderRadius: 9,
              borderCurve: 'continuous',
              backgroundColor: c.card,
              borderWidth: StyleSheet.hairlineWidth,
              borderColor: c.border,
            },
          ]}
        >
          <ImageIcon size={17} color={c.muted} strokeWidth={1.7} />
        </View>
        <View style={{ flexShrink: 1, gap: 1 }}>
          <Txt kind="label" numberOfLines={1} style={{ color: c.accent, fontWeight: '500' }}>
            {name}
          </Txt>
          <Txt kind="meta" numberOfLines={1} style={{ fontSize: 11.5 }}>
            {reason}
          </Txt>
        </View>
        {online && path && <RefreshCw size={14} strokeWidth={1.85} color={c.muted} />}
      </Pressable>
    )
  }

  return (
    <>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('查看图片 ', 'View image ') + name}
        onPress={openFull}
        style={({ pressed }) => ({
          width: frame.width,
          height: frame.height,
          maxWidth: '100%',
          borderRadius: 14,
          borderCurve: 'continuous',
          overflow: 'hidden',
          backgroundColor: c.surface,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
          opacity: pressed ? 0.85 : 1,
          justifyContent: 'center',
          alignItems: 'center',
        })}
      >
        {thumb ? (
          <Image
            source={{ uri: thumb }}
            resizeMode="cover"
            onLoad={
              useNaturalAspect
                ? ({ nativeEvent }) => {
                    const w = nativeEvent?.source?.width
                    const h = nativeEvent?.source?.height
                    if (w && h && w > 0 && h > 0) {
                      const next = w / h
                      writeAspectRatio(ratioKey, next)
                      setNaturalRatio((prev) =>
                        prev !== undefined && Math.abs(prev - next) < 0.01 ? prev : next,
                      )
                    }
                  }
                : undefined
            }
            style={{ width: '100%', height: '100%' }}
          />
        ) : (
          <MediaTileSkeleton compact />
        )}
        {opening && (
          <View
            style={[
              StyleSheet.absoluteFill,
              styles.centered,
              { backgroundColor: 'rgba(10, 10, 14, 0.34)' },
            ]}
          >
            <View
              style={[
                styles.centered,
                {
                  width: 34,
                  height: 34,
                  borderRadius: 17,
                  backgroundColor: 'rgba(20, 20, 26, 0.78)',
                },
              ]}
            >
              <ThinkingOrb size={18} color="#ffffff" />
            </View>
          </View>
        )}
      </Pressable>
      {fullUri && <ImageLightBox uri={fullUri} title={name} onClose={() => setFullUri(null)} />}
    </>
  )
})

function formatSize(bytes?: number) {
  if (!bytes || !Number.isFinite(bytes)) return undefined
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(bytes < 10 * 1024 ? 1 : 0)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

export const ArtifactStrip = memo(function ArtifactStrip({
  hostId,
  conversationId,
  artifacts,
  online,
  onOpenFile,
}: {
  hostId: string
  conversationId: string
  artifacts: Artifact[]
  online: boolean
  onOpenFile?: (link: FileLink) => void
}) {
  const { c, t, feedback } = useKit()
  const { images, files } = useMemo(() => {
    const imgs: Artifact[] = []
    const fls: Artifact[] = []
    for (let i = 0; i < artifacts.length; i++) {
      const a = artifacts[i]!
      if (isImageName(a.name, a.mimeType)) imgs.push(a)
      else fls.push(a)
    }
    return { images: imgs, files: fls }
  }, [artifacts])
  if (!images.length && !files.length) return null

  return (
    <View style={{ gap: 8, paddingTop: 4 }}>
      {images.length > 0 && (
        <View style={[styles.wrap, { gap: 8 }]}>
          {images.map((img, i) => (
            <AttachmentImageTile
              key={img.id || img.path || `${img.name}-${i}`}
              hostId={hostId}
              conversationId={conversationId}
              name={img.name}
              path={img.path}
              inlineUri={img.dataUrl}
              online={online}
              size={images.length === 1 ? 210 : 136}
            />
          ))}
        </View>
      )}
      {files.length > 0 && (
        <View style={[styles.wrap, { gap: 8 }]}>
          {files.map((f, i) => {
            const sizeText = formatSize(f.sizeBytes)
            const isMd = /\.(?:md|markdown|txt)$/i.test(f.name)
            return (
              <Pressable
                key={f.id || f.path || `${f.name}-${i}`}
                accessibilityRole="button"
                accessibilityLabel={t('查看文件 ', 'Open file ') + f.name}
                disabled={!f.path || !onOpenFile}
                onPress={() => {
                  if (!f.path || !onOpenFile) return
                  feedback('select')
                  onOpenFile({
                    label: f.name,
                    path: f.path,
                    displayName: f.name,
                    isDir: false,
                    rawTarget: f.path,
                  })
                }}
                style={({ pressed }) => [
                  styles.row,
                  {
                    gap: 6,
                    paddingVertical: 3,
                    maxWidth: '100%',
                    opacity: pressed ? 0.6 : 1,
                  },
                ]}
              >
                {isMd ? (
                  <FileText size={15.5} color={c.accent} strokeWidth={1.85} />
                ) : (
                  <FileCode size={15.5} color={c.accent} strokeWidth={1.85} />
                )}
                <Txt kind="label" numberOfLines={1} style={{ color: c.accent, fontWeight: '500', flexShrink: 1 }}>
                  {f.name}
                </Txt>
                {sizeText && (
                  <Txt kind="meta" style={{ fontSize: 12 }}>
                    · {sizeText}
                  </Txt>
                )}
              </Pressable>
            )
          })}
        </View>
      )}
    </View>
  )
})
