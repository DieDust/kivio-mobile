import { routesOf } from '../core/devices'
import {
  createContext,
  memo,
  useCallback,
  useContext,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type ElementRef,
  type ReactNode,
} from 'react'
import {
  Animated,
  BackHandler,
  Image,
  Keyboard,
  Platform,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
  useWindowDimensions,
} from 'react-native'
import { FocusablePressable as Pressable } from './gestures'
import {
  ArrowUp,
  AtSign,
  Blocks,
  Camera,
  FileCode,
  FileText,
  Folder,
  FolderGit2,
  History,
  Images,
  MessageSquare,
  Mic,
  Plus,
  Slash,
  Square,
  Stars,
  Terminal,
  X,
} from 'lucide-react-native'
import * as Picker from 'expo-image-picker'
import * as DocumentPicker from 'expo-document-picker'
import { File, Paths } from 'expo-file-system'
import { useFocusEffect, useIsFocused } from '@react-navigation/native'
import { composeState, localCompletion } from './composition'
import { composerLayout, editorPadding } from './composerLayout'
import {
  applyComposerToken,
  buildMentionSuggestions,
  buildSlashSuggestions,
  findActiveComposerToken,
  inferExternalAgentId,
  insertTriggerAtCursor,
  isTokenAtMessageStart,
  popoverGroupLabel,
  type ComposerPluginEntry,
  type MentionSuggestion,
  type SlashSuggestion,
} from './composerTokens'
import { check, object, rows } from '../core/decode'
import { mobile, type Host, type Upload } from '../core'
import { stage } from '../stage'
import { cancelDictation, dictation, observeCompletion, observeEscape, observeShortcut } from '../system'
import { BotFace } from './home'
import {
  Button,
  DelayedSpinner,
  EASE_OUT,
  IconButton,
  Row,
  Sheet,
  Txt,
  animateLayout,
  easedBackdropGradient,
  styles,
  touch,
  useKit,
  usePresence,
  usePress,
  useReadingExtraPad,
  useScalePress,
} from './kit'
import { Loading, problem, useAction, useFlow, useLoad } from './flow'
import { useDraft } from './draft'

const cap = 16 * 1024 * 1024 - 8192
const framePadding = 3
const border = 1
async function pick(source: 'camera' | 'photos' | 'files'): Promise<Upload[]> {
  let picked: { name: string; uri: string; mimeType?: string }[]
  if (source === 'files') {
    const result = await DocumentPicker.getDocumentAsync({ multiple: true, copyToCacheDirectory: true })
    if (result.canceled) return []
    picked = result.assets
  } else {
    if (source === 'camera' && !(await Picker.requestCameraPermissionsAsync()).granted)
      throw new Error('PERMISSION')
    const result =
      source === 'camera'
        ? await Picker.launchCameraAsync({ mediaTypes: ['images'], quality: 0.82 })
        : await Picker.launchImageLibraryAsync({
            mediaTypes: ['images'],
            allowsMultipleSelection: true,
            selectionLimit: 8,
            quality: 0.85,
          })
    if (result.canceled) return []
    picked = result.assets.map((asset, i) => ({
      name: asset.fileName || 'image-' + (i + 1) + '.jpg',
      uri: asset.uri,
      mimeType: asset.mimeType || 'image/jpeg',
    }))
  }
  const uploads: Upload[] = []
  let total = 0
  try {
    for (const p of picked) {
      const file = new File(p.uri)
      total += 4 * Math.ceil(file.size / 3) + p.name.length * 4
      if (total > cap) throw new Error('SIZE')
      if (!file.size) throw new Error('EMPTY')
      uploads.push({
        name: p.name,
        mimeType: p.mimeType || 'application/octet-stream',
        base64: await file.base64(),
      })
    }
    return uploads
  } finally {
    const cache = Paths.cache.uri.replace(/\/+$/, '') + '/'
    for (const p of picked) {
      try {
        const file = new File(p.uri)
        if (file.uri.startsWith(cache) && file.exists) file.delete()
      } catch {}
    }
  }
}

const AttachmentPreview = memo(function AttachmentPreview({
  file,
  index,
  show,
}: {
  file: Upload
  index: number
  show: (i: number) => void
}) {
  const { c, reduceMotion } = useKit()
  const press = usePress(() => show(index))
  const springPress = useScalePress(reduceMotion, 0.97)
  return (
    <Animated.View style={{ transform: [{ scale: springPress.scale }] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={file.name}
        {...press}
        onPressIn={() => {
          press.onPressIn?.()
          springPress.onPressIn()
        }}
        onPressOut={springPress.onPressOut}
        style={({ pressed }) => [
          styles.row,
          { minHeight: touch - 4, minWidth: touch - 4, maxWidth: 180, opacity: pressed ? 0.72 : 1 },
        ]}
      >
        {file.mimeType.startsWith('image/') ? (
          <Image
            source={{ uri: 'data:' + file.mimeType + ';base64,' + file.base64 }}
            style={{ width: 34, height: 34, borderRadius: 8, flexShrink: 0 }}
          />
        ) : (
          <FileText size={17} strokeWidth={1.75} color={c.muted} style={{ flexShrink: 0 }} />
        )}
        <Txt numberOfLines={1} kind="meta" style={{ flexShrink: 1 }}>
          {file.name}
        </Txt>
      </Pressable>
    </Animated.View>
  )
})

function Skills({
  host,
  onSelect,
}: {
  host: Host
  onSelect: (skill: { id: string; name: string }) => void
}) {
  const { t } = useKit()
  const data = useLoad(() => mobile.skills(host.key), [host.key])
  return (
    <>
      <Loading state={data} />
      {data.data?.map((s) => (
        <Row key={s.id} title={s.name} onPress={() => onSelect(s)} />
      ))}
      {!data.data?.length && !data.busy && !data.failure && (
        <Row title={t('没有可用技能', 'No skills available')} />
      )}
    </>
  )
}

export const ComposerPopoverContext = createContext<((node: ReactNode) => void) | null>(null)

export function Composer({
  host: h,
  id,
  viewport,
  recording,
  onRecordingChange: record,
  onStop,
  canStop,
  stopping,
  approvalActive,
  onOpenInfo,
  onSent,
}: {
  host: Host
  id: string
  viewport: number
  recording: boolean
  onRecordingChange: (active: boolean) => void
  onStop?: () => void
  canStop?: boolean
  stopping?: boolean
  approvalActive?: boolean
  onOpenInfo?: () => void
  onSent?: () => void
}) {
  const { c, dark, t, zh, feedback, reduceMotion } = useKit()
  const setOverlayPopover = useContext(ComposerPopoverContext)
  const { text, edit } = useDraft(h, id)
  const inputRef = useRef<ElementRef<typeof TextInput>>(null)
  const { open, isVisible } = useFlow()
  const { height, width, fontScale } = useWindowDimensions()
  const { run, busy } = useAction()
  const files = useAction()
  const [undo, allowUndo] = useState<{ name: string; before: Upload[]; after: Upload[] | null }>()
  const [menu, show] = useState<'add' | 'skills' | number>()
  const [skill, select] = useState<{ id: string; name: string }>()
  const [error, fail] = useState('')
  const sequence = useRef(0)
  const [loading, load] = useState(false)
  const uploads = h.uploads[id] || []
  const chat = h.chats[id]
  const {
    offline,
    queued,
    uploads: canUpload,
    eligible,
    hasConflict,
    waiting,
    plain,
  } = composeState(h, id, stage, skill?.id, text)
  const [focused, focus] = useState(false)
  const active = useIsFocused()
  const [caret, moveCaret] = useState<number>()
  const [forcedSelection, forceSelection] = useState<{ start: number; end: number }>()
  const [dismissedTokenKey, dismissToken] = useState<string>()
  const rawToken =
    focused && active && h.writable && !recording && menu === undefined
      ? findActiveComposerToken(text, caret)
      : null
  const tokenKey = rawToken ? `${rawToken.trigger}:${rawToken.start}` : undefined
  const activeToken = rawToken && tokenKey !== dismissedTokenKey ? rawToken : null
  useEffect(() => {
    if (!rawToken && dismissedTokenKey) dismissToken(undefined)
  }, [rawToken, dismissedTokenKey])
  useEffect(() => {
    if (!activeToken) return
    const unsubEsc = observeEscape(() => dismissToken(tokenKey))
    const sub =
      Platform.OS === 'android'
        ? BackHandler.addEventListener('hardwareBackPress', () => {
            dismissToken(tokenKey)
            return true
          })
        : undefined
    return () => {
      unsubEsc()
      sub?.remove()
    }
  }, [activeToken, tokenKey])

  const agentId = inferExternalAgentId(chat?.agent, chat?.model)
  const canDock = stage >= 2 && h.status === 'online'
  const canTerminal = stage >= 3 && h.status === 'online' && h.full && h.writable
  const slashOpen = !!activeToken && (activeToken.trigger === '/' || activeToken.trigger === '$')
  const mentionOpen = !!activeToken && activeToken.trigger === '@'

  const [skillCatalog, setSkillCatalog] = useState<
    { id: string; name: string; description?: string; argumentHint?: string }[]
  >([])
  const [cliCatalog, setCliCatalog] = useState<
    { name: string; slash: string; description?: string; argumentHint?: string; isSkill?: boolean }[]
  >([])
  const [slashLoading, setSlashLoading] = useState(false)

  useEffect(() => {
    if (!slashOpen || h.status !== 'online') return
    let cancelled = false
    setSlashLoading(true)
    const loadSkills = mobile.skills(h.key, chat?.cwd).catch(() => [])
    const loadCli =
      agentId && mobile.slashCommands
        ? mobile.slashCommands(h.key, agentId, id, chat?.projectId).catch(() => [])
        : Promise.resolve([])
    void Promise.all([loadSkills, loadCli]).then(([sk, cli]) => {
      if (cancelled) return
      setSkillCatalog(sk)
      setCliCatalog(cli)
      setSlashLoading(false)
    })
    return () => {
      cancelled = true
    }
  }, [slashOpen, h.key, h.status, chat?.cwd, chat?.projectId, id, agentId])

  const [pluginCatalog, setPluginCatalog] = useState<ComposerPluginEntry[]>([])
  const [fileResults, setFileResults] = useState<{ path: string; dir: boolean }[]>([])
  const [fileLoading, setFileLoading] = useState(false)
  const resolvedWorkdir = useRef<{ scope: string; cwd: string | null }>({ scope: '', cwd: null })

  useEffect(() => {
    if (!mentionOpen || h.status !== 'online') return
    let cancelled = false
    if (mobile.composerPlugins) {
      void mobile
        .composerPlugins(h.key, agentId, id, chat?.projectId)
        .then((items) => {
          if (!cancelled) setPluginCatalog(items)
        })
        .catch(() => {})
    }
    return () => {
      cancelled = true
    }
  }, [mentionOpen, h.key, h.status, agentId, id, chat?.projectId])

  const fileQuery = mentionOpen ? activeToken.query : null
  useEffect(() => {
    if (fileQuery === null || !canDock) {
      setFileResults([])
      setFileLoading(false)
      return
    }
    let cancelled = false
    setFileLoading(true)
    const scope = `${h.key}:${id}:${chat?.cwd ?? ''}`
    const timer = setTimeout(
      () => {
        void (async () => {
          try {
            let cwd = resolvedWorkdir.current.scope === scope ? resolvedWorkdir.current.cwd : null
            if (!cwd) {
              const rawCwd = await mobile.development(h.key, 'dock_resolve_cwd', { conversationId: id })
              cwd = typeof rawCwd === 'string' && rawCwd.trim() ? rawCwd : null
              resolvedWorkdir.current = { scope, cwd }
            }
            if (cancelled) return
            if (!cwd) {
              setFileResults([])
              setFileLoading(false)
              return
            }
            const q = fileQuery.trim()
            const resp = object(
              await mobile.development(
                h.key,
                q ? 'dock_fs_search' : 'dock_fs_list',
                q
                  ? { workdir: cwd, conversationId: id, query: q, maxResults: 32 }
                  : { workdir: cwd, conversationId: id, path: '', maxResults: 40 },
              ),
            )
            if (cancelled) return
            const entries = rows(resp.entries).flatMap((r) => {
              if (typeof r.path !== 'string' || (r.kind !== 'file' && r.kind !== 'dir')) return []
              check(r.path.length > 0)
              return [{ path: r.path, dir: r.kind === 'dir' }]
            })
            if (!q) entries.sort((a, b) => Number(a.dir) - Number(b.dir))
            setFileResults(entries.slice(0, 20))
          } catch {
            if (!cancelled) setFileResults([])
          } finally {
            if (!cancelled) setFileLoading(false)
          }
        })()
      },
      fileQuery.trim() ? 140 : 0,
    )
    return () => {
      cancelled = true
      clearTimeout(timer)
    }
  }, [fileQuery, canDock, h.key, id, chat?.cwd])

  const slashItems =
    slashOpen && activeToken
      ? buildSlashSuggestions({
          trigger: activeToken.trigger === '$' ? '$' : '/',
          query: activeToken.query,
          atMessageStart: isTokenAtMessageStart(text, activeToken),
          zh,
          canDock,
          canTerminal,
          canUpload,
          canUsage: h.full,
          hasMessages: (chat?.messages.length ?? 0) > 0,
          skills: skillCatalog,
          externalCommands: cliCatalog,
        })
      : []

  const mentionItems =
    mentionOpen && activeToken
      ? buildMentionSuggestions({
          query: activeToken.query,
          zh,
          bots: h.bots,
          currentBotId: chat?.botId,
          threads: h.threads,
          currentThreadId: id,
          projects: h.projects,
          plugins: pluginCatalog,
          files: fileResults,
        })
      : []

  const popoverVisible = slashOpen || mentionOpen
  const popoverPresence = usePresence(popoverVisible, reduceMotion, {
    enterDuration: 165,
    exitDuration: 120,
  })

  const applyEditWithCursor = (nextText: string, nextCursor: number) => {
    void edit(nextText)
    moveCaret(nextCursor)
    forceSelection({ start: nextCursor, end: nextCursor })
  }

  const pickSlashItem = (item: SlashSuggestion) => {
    if (!activeToken) return
    feedback('select')
    if (item.kind === 'action' && item.actionId) {
      const next = applyComposerToken(text, activeToken, '')
      applyEditWithCursor(next.text, next.cursor)
      Keyboard.dismiss()
      if (item.actionId === 'attach') {
        show('add')
      } else if (item.actionId === 'new' || item.actionId === 'clear') {
        open({ name: 'new', hostId: h.key, projectId: chat?.projectId, setId: chat?.setId })
      } else if (item.actionId === 'model') {
        onOpenInfo?.()
      } else if (item.actionId === 'usage') {
        open({ name: 'usage' })
      } else {
        open({ name: 'tools', hostId: h.key, id, initial: item.actionId })
      }
      return
    }
    const next = applyComposerToken(text, activeToken, item.slash)
    applyEditWithCursor(next.text, next.cursor)
    inputRef.current?.focus()
  }

  const pickMentionItem = (item: MentionSuggestion) => {
    if (!activeToken) return
    feedback('select')
    const next = applyComposerToken(text, activeToken, item.insert)
    applyEditWithCursor(next.text, next.cursor)
    inputRef.current?.focus()
  }

  const triggerQuickInsert = (ch: '/' | '@') => {
    feedback('select')
    dismissToken(undefined)
    const next = insertTriggerAtCursor(text, ch, caret)
    applyEditWithCursor(next.text, next.cursor)
    focus(true)
    inputRef.current?.focus()
  }
  const editingFiles = loading || files.busy
  const hasContent = !!text.trim() || uploads.length > 0
  const blocked = !eligible || editingFiles || recording || !hasContent
  const tight = viewport < 4 * touch
  const bottomPadding = tight ? 2 : 12
  const suggest =
    focused &&
    active &&
    !tight &&
    !popoverVisible &&
    caret === text.length &&
    plain &&
    !busy &&
    !recording &&
    !editingFiles &&
    !waiting &&
    !skill &&
    !uploads.length &&
    menu === undefined
  const completion = suggest ? localCompletion(text, chat?.messages) : undefined
  const accept = useCallback(() => {
    if (!completion) return
    const current = routesOf(mobile.snapshot()).find((x) => x.key === h.key)
    if (current?.drafts[id] !== text || localCompletion(text, current.chats[id]?.messages) !== completion)
      return
    void edit(completion)
    feedback('select')
  }, [completion, h.key, id, text, edit, feedback])
  const completePress = usePress(accept)
  const completeSpring = useScalePress(reduceMotion, 0.98)
  useEffect(() => {
    if (completion) return observeCompletion(accept)
  }, [completion, accept])
  const canUndo = !!undo && !hasConflict && (h.uploads[id] ?? null) === undo.after
  useEffect(() => {
    if (!undo) return
    if (!active || !canUndo) {
      allowUndo(undefined)
      return
    }
    const timer = setTimeout(() => allowUndo(undefined), 8000)
    return () => clearTimeout(timer)
  }, [undo, active, canUndo])
  const [uploaded, progress] = useState(0)
  const listening = useRef(false)
  const picking = useRef(false)
  const mounted = useRef(true)
  const scopeRef = useRef(`${h.key}:${id}`)
  scopeRef.current = `${h.key}:${id}`
  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])
  useFocusEffect(
    useCallback(() => {
      return () => {
        if (!listening.current) return
        ++sequence.current
        listening.current = false
        record(false)
        void cancelDictation().catch(() => {})
      }
    }, [record]),
  )
  const [wrapped, wrap] = useState(false)
  const [frameTop, measureFrame] = useState(tight ? 2 : 8)
  const [editorTop, measureEditor] = useState(framePadding + border)
  const layout = composerLayout({
    text,
    wrapped,
    tools: stage >= 2,
    touch,
    lineHeight: styles.body.lineHeight * fontScale,
    viewport,
    occupied: frameTop + editorTop + framePadding + border + bottomPadding,
  })
  useLayoutEffect(() => {
    if (!layout.measure) wrap(layout.hardBreak)
  }, [layout.measure, layout.hardBreak])
  const compact = width < 360 || fontScale > 1.2

  function remove(index: number) {
    if (busy || editingFiles || !uploads[index]) return
    const next = uploads.filter((_, i) => i !== index)
    files.run(async () => {
      await mobile.draftUploads(h.key, id, next, uploads)
      allowUndo({ name: uploads[index].name, before: uploads, after: next.length ? next : null })
    }, fail)
  }
  function restore() {
    if (!undo || !canUndo || busy || editingFiles) return
    files.run(async () => {
      const current = routesOf(mobile.snapshot()).find((x) => x.key === h.key)
      if (!current || composeState(current, id, stage).hasConflict) throw new Error('STALE')
      await mobile.draftUploads(h.key, id, undo.before, undo.after)
      allowUndo(undefined)
      feedback('select')
    }, fail)
  }
  async function attach(source: Parameters<typeof pick>[0]) {
    if (picking.current || !canUpload || files.busy || busy) return
    const scope = `${h.key}:${id}`
    picking.current = true
    show(undefined)
    load(true)
    fail('')
    try {
      const added = await pick(source)
      if (!mounted.current || scopeRef.current !== scope || !added.length) return
      const all = [...uploads, ...added]
      if (all.reduce((n, x) => n + x.base64.length + x.name.length * 4, 0) > cap) throw new Error('SIZE')
      await mobile.draftUploads(h.key, id, all, h.uploads[id] ?? null)
    } catch (e) {
      if (!mounted.current || scopeRef.current !== scope) return
      fail(
        e instanceof Error && e.message === 'SIZE'
          ? t(
              '附件编码后超过 16 MiB，请压缩或分批发送。',
              'Attachments exceed 16 MiB when encoded. Compress or send separately.',
            )
          : e instanceof Error && e.message === 'STALE'
            ? problem(e, t)
            : t('无法添加附件，请检查权限或重试。', 'Check permissions and try attaching again.'),
      )
    } finally {
      picking.current = false
      if (mounted.current) load(false)
    }
  }
  async function speak() {
    const turn = ++sequence.current
    if (listening.current) {
      listening.current = false
      record(false)
      await cancelDictation().catch(() => {})
      return
    }
    listening.current = true
    record(true)
    fail('')
    try {
      const speech = await dictation()
      if (sequence.current !== turn || !speech.trim()) return
      const current = routesOf(mobile.snapshot()).find((x) => x.key === h.key)
      if (current) await mobile.draft(h.key, id, [current.drafts[id], speech].filter(Boolean).join(' '))
    } catch {
      if (sequence.current === turn)
        fail(
          t(
            '无法使用本地语音识别，请检查权限和离线语音包，或继续打字。',
            'On-device dictation unavailable. Check permissions and offline language support, or type.',
          ),
        )
    } finally {
      if (sequence.current === turn) {
        listening.current = false
        record(false)
      }
    }
  }
  function send() {
    if (blocked || busy) return
    const current = routesOf(mobile.snapshot()).find((x) => x.key === h.key)
    if (
      !current ||
      current.status !== h.status ||
      (current.drafts[id] || '') !== text ||
      current.uploads[id] !== h.uploads[id] ||
      !composeState(current, id, stage, skill?.id).eligible ||
      picking.current ||
      listening.current
    ) {
      fail(problem('STALE', t))
      return
    }
    fail('')
    allowUndo(undefined)
    progress(0)
    feedback('select')
    onSent?.()
    run(async () => {
      await mobile.send(h.key, id, text, uploads, skill?.id, progress)
      select(undefined)
      if (!offline && isVisible()) feedback('confirm')
    }, fail)
  }

  const sendRef = useRef(send)
  sendRef.current = send
  useEffect(() => {
    if (!focused) return
    return observeShortcut('submit', () => sendRef.current())
  }, [focused])

  const file = typeof menu === 'number' ? uploads[menu] : undefined
  // T3 ThreadComposer.tsx pattern: when a turn is actively running and the draft is empty,
  // morph the Send slot into a crisp Stop button instead of cluttering above the composer.
  // Per Emil Kowalski's frequency gate, never bounce on ordinary keystrokes (disabled <-> ready);
  // only play a crisp, non-overshooting 0.93 -> 1 morph when the semantic role swaps (send <-> stop).
  const showStopInSlot = !!onStop && !hasContent && !recording && !busy
  const slotRole = showStopInSlot ? 'stop' : 'send'
  const slotPop = useRef(new Animated.Value(1)).current
  const prevSlotRole = useRef(slotRole)
  useEffect(() => {
    if (prevSlotRole.current !== slotRole && !reduceMotion) {
      slotPop.setValue(0.93)
      Animated.timing(slotPop, {
        toValue: 1,
        duration: 140,
        easing: EASE_OUT,
        useNativeDriver: true,
        isInteraction: false,
      }).start()
    }
    prevSlotRole.current = slotRole
  }, [slotRole, reduceMotion, slotPop])

  // T3 ComposerCommandPopover: origin-aware card anchored to the bottom composer edge,
  // staying mounted through a 120ms EASE_OUT exit with immediate pointer-events pass-through.
  const popoverMaxH = Math.min(184, Math.max(84, Math.round((viewport || 320) - 110)))
  const groupTitle = activeToken ? popoverGroupLabel(activeToken.trigger, mentionItems, zh) : ''
  const popoverSnapRef = useRef<{
    slashOpen: boolean
    trigger: '/' | '$' | '@'
    groupTitle: string
    slashItems: SlashSuggestion[]
    mentionItems: MentionSuggestion[]
    slashLoading: boolean
    fileLoading: boolean
  } | null>(null)
  if (popoverVisible && activeToken) {
    popoverSnapRef.current = {
      slashOpen,
      trigger: activeToken.trigger,
      groupTitle,
      slashItems,
      mentionItems,
      slashLoading,
      fileLoading,
    }
  }
  const snap = popoverSnapRef.current
  const popoverCard =
    popoverPresence.mounted && snap ? (
      <Animated.View
        pointerEvents={popoverVisible ? 'auto' : 'none'}
        style={{
          borderRadius: 16,
          borderCurve: 'continuous',
          backgroundColor: c.elevated,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
          boxShadow: `0 12px 28px -10px ${c.shadowStrong}, 0 2px 6px ${c.shadow}`,
          overflow: 'hidden',
          transformOrigin: '50% 100%',
          opacity: popoverPresence.progress,
          transform: [
            {
              translateY: popoverPresence.progress.interpolate({
                inputRange: [0, 1],
                outputRange: [6, 0],
              }),
            },
            {
              scale: popoverPresence.progress.interpolate({
                inputRange: [0, 1],
                outputRange: [0.97, 1],
              }),
            },
          ],
        }}
      >
        <View style={[styles.row, { paddingHorizontal: 14, paddingTop: 9, paddingBottom: 3 }]}>
          <Txt
            kind="meta"
            style={{
              flex: 1,
              fontSize: 10.5,
              lineHeight: 14,
              fontWeight: '700',
              letterSpacing: 0.7,
              color: c.muted,
            }}
          >
            {snap.groupTitle}
          </Txt>
          {(snap.slashLoading || snap.fileLoading) && <DelayedSpinner size="small" color={c.accent} />}
        </View>
        {snap.slashOpen ? (
          snap.slashItems.length > 0 ? (
            <ScrollView
              style={{ maxHeight: popoverMaxH }}
              keyboardShouldPersistTaps="always"
              showsVerticalScrollIndicator={false}
              directionalLockEnabled
              overScrollMode="never"
            >
              {snap.slashItems.map((item, idx) => {
                const isLast = idx === snap.slashItems.length - 1
                return (
                  <Pressable
                    key={item.id}
                    accessibilityRole="button"
                    accessibilityLabel={`${item.title} ${item.description}`}
                    onPress={() => pickSlashItem(item)}
                    style={({ pressed }) => [
                      styles.row,
                      {
                        gap: 9,
                        paddingHorizontal: 14,
                        paddingVertical: 9.5,
                        borderBottomWidth: isLast ? 0 : StyleSheet.hairlineWidth,
                        borderColor: c.border,
                        backgroundColor: pressed ? c.hover : undefined,
                      },
                    ]}
                  >
                    {item.kind === 'skill' ? (
                      <Stars size={14} strokeWidth={1.8} color={c.accent} />
                    ) : (
                      <Terminal size={14} strokeWidth={1.8} color={c.secondary} />
                    )}
                    <Txt
                      numberOfLines={1}
                      style={{
                        flexShrink: 0,
                        maxWidth: '56%',
                        fontSize: 14.5,
                        lineHeight: 20,
                        fontWeight: '500',
                        color: c.text,
                      }}
                    >
                      {item.isSlashSkill ? (
                        <>
                          <Txt style={{ fontSize: 14.5, lineHeight: 20, color: c.muted }}>skill:</Txt>
                          {item.label}
                        </>
                      ) : (
                        item.title
                      )}
                    </Txt>
                    {!!item.description && (
                      <Txt
                        kind="meta"
                        numberOfLines={1}
                        style={{ flex: 1, minWidth: 0, fontSize: 12, color: c.muted }}
                      >
                        {item.description}
                      </Txt>
                    )}
                  </Pressable>
                )
              })}
            </ScrollView>
          ) : (
            <View style={{ paddingHorizontal: 14, paddingVertical: 10 }}>
              <Txt kind="meta" style={{ fontSize: 12, color: c.muted }}>
                {snap.slashLoading
                  ? t('正在加载…', 'Loading…')
                  : snap.trigger === '$'
                    ? t('未找到匹配的技能。', 'No skills found.')
                    : t('没有匹配的命令。', 'No matching commands.')}
              </Txt>
            </View>
          )
        ) : snap.mentionItems.length > 0 ? (
          <ScrollView
            style={{ maxHeight: popoverMaxH }}
            keyboardShouldPersistTaps="always"
            showsVerticalScrollIndicator={false}
            directionalLockEnabled
            overScrollMode="never"
          >
            {snap.mentionItems.map((item, idx) => {
              const isLast = idx === snap.mentionItems.length - 1
              return (
                <Pressable
                  key={item.id}
                  accessibilityRole="button"
                  accessibilityLabel={`${item.label} ${item.subtitle}`}
                  onPress={() => pickMentionItem(item)}
                  style={({ pressed }) => [
                    styles.row,
                    {
                      gap: 9,
                      paddingHorizontal: 14,
                      paddingVertical: 9.5,
                      borderBottomWidth: isLast ? 0 : StyleSheet.hairlineWidth,
                      borderColor: c.border,
                      backgroundColor: pressed ? c.hover : undefined,
                    },
                  ]}
                >
                  {item.kind === 'bot' ? (
                    <BotFace bot={item.bot} size={20} />
                  ) : item.kind === 'plugin' ? (
                    <Blocks size={15} strokeWidth={1.8} color={c.accent} />
                  ) : item.kind === 'thread' ? (
                    <MessageSquare size={14} strokeWidth={1.8} color={c.secondary} />
                  ) : item.kind === 'project' ? (
                    <FolderGit2 size={15} strokeWidth={1.8} color={c.secondary} />
                  ) : item.dir ? (
                    <Folder size={15} strokeWidth={1.8} color={c.secondary} />
                  ) : (
                    <FileCode size={15} strokeWidth={1.8} color={c.secondary} />
                  )}
                  <Txt
                    numberOfLines={1}
                    style={{
                      flexShrink: 0,
                      maxWidth: item.kind === 'thread' ? '48%' : '62%',
                      fontSize: 14.5,
                      lineHeight: 20,
                      fontWeight: '500',
                      color: c.text,
                    }}
                  >
                    {item.label}
                  </Txt>
                  {!!item.subtitle && (
                    <Txt
                      kind="meta"
                      numberOfLines={1}
                      ellipsizeMode={item.kind === 'file' ? 'middle' : 'tail'}
                      style={{ flex: 1, minWidth: 0, fontSize: 12, color: c.muted }}
                    >
                      {item.subtitle}
                    </Txt>
                  )}
                </Pressable>
              )
            })}
          </ScrollView>
        ) : (
          <View style={{ paddingHorizontal: 14, paddingVertical: 10 }}>
            <Txt kind="meta" style={{ fontSize: 12, color: c.muted }}>
              {snap.fileLoading
                ? t('正在搜索文件…', 'Searching files…')
                : t('没有匹配的引用。', 'No matching mentions.')}
            </Txt>
          </View>
        )}
      </Animated.View>
    ) : null

  useEffect(() => {
    if (!setOverlayPopover) return
    setOverlayPopover(popoverCard)
  }, [setOverlayPopover, popoverCard])

  useEffect(() => {
    if (!setOverlayPopover) return
    return () => setOverlayPopover(null)
  }, [setOverlayPopover])

  const extraPad = useReadingExtraPad()
  return (
    <View
      style={{
        paddingHorizontal: 16 + extraPad,
        paddingBottom: bottomPadding,
        paddingTop: tight ? 2 : 10,
        gap: 6,
        backgroundImage: easedBackdropGradient(c.bg, 62),
      }}
    >
      {!!error && (
        <Txt kind="meta" accessibilityRole="alert" style={{ color: c.danger, paddingHorizontal: 6 }}>
          {error}
        </Txt>
      )}
      {!plain && (
        <Txt kind="meta" accessibilityLiveRegion="polite" style={{ paddingHorizontal: 6 }}>
          {t(
            '可能含敏感内容，仅临时保留草稿，需在线发送。',
            'Possibly sensitive. Draft kept in memory only. Send while online.',
          )}
        </Txt>
      )}
      {offline && plain && !hasConflict && (
        <Txt kind="meta" style={{ paddingHorizontal: 6 }}>
          {queued && eligible
            ? t(
                '离线 · 发送后 1 分钟内重连，核对话题后续发',
                'Offline · Queue for 1 min. Resumes only if the conversation is unchanged.',
              )
            : t('未发送，恢复连接后可发送', 'Not sent. Reconnect to send.')}
        </Txt>
      )}
      {!offline && !h.writable && (
        <Txt kind="meta" style={{ paddingHorizontal: 6 }}>
          {t('当前授权只读，可保留草稿。', 'Read-only connection. You can keep a draft.')}
        </Txt>
      )}
      {!busy && hasConflict && (
        <Button
          icon={History}
          variant="plain"
          label={t('核对上一条操作', 'Check previous delivery')}
          onPress={() => {
            Keyboard.dismiss()
            open({ name: 'receipts' })
          }}
        />
      )}
      {!!chat?.archived && (
        <Txt kind="meta" style={{ paddingHorizontal: 6 }}>
          {t('此对话已归档。', 'This conversation is archived.')}
        </Txt>
      )}
      {recording && (
        <Txt kind="meta" style={{ paddingHorizontal: 6, color: c.danger }}>
          {t('本机听写中，点方块取消', 'Dictating on device. Tap stop to cancel.')}
        </Txt>
      )}
      {(loading || (busy && uploads.length > 0)) && (
        <Txt kind="meta" style={{ paddingHorizontal: 6 }}>
          {loading
            ? t('正在准备附件', 'Preparing attachments')
            : uploaded < uploads.length
              ? t(
                  '上传附件 ' + (uploaded + 1) + ' / ' + uploads.length,
                  'Uploading ' + (uploaded + 1) + ' of ' + uploads.length,
                )
              : t('附件已上传，等待消息回执', 'Attachments uploaded. Waiting for message receipt.')}
        </Txt>
      )}
      {canUndo && undo && (
        <View style={[styles.row, { paddingStart: 6 }]}>
          <Txt kind="meta" numberOfLines={1} accessibilityLiveRegion="polite" style={{ flex: 1 }}>
            {t('已移除 ', 'Removed ') + undo.name}
          </Txt>
          <Button
            variant="plain"
            label={t('撤销', 'Undo')}
            disabled={busy || editingFiles}
            onPress={restore}
          />
        </View>
      )}
      {!setOverlayPopover && popoverCard}
      {!!completion && (
        <Animated.View style={{ transform: [{ scale: completeSpring.scale }] }}>
          <Pressable
            {...completePress}
            onPressIn={() => {
              completePress.onPressIn?.()
              completeSpring.onPressIn()
            }}
            onPressOut={completeSpring.onPressOut}
            accessibilityRole="button"
            accessibilityLabel={t('从本对话补全为 ', 'Complete from this conversation with ') + completion}
            accessibilityHint={t('仅填入草稿', 'Inserts into your draft only')}
            style={({ pressed }) => [
              styles.row,
              {
                minHeight: touch - 4,
                paddingHorizontal: 10,
                borderRadius: 12,
                borderCurve: 'continuous',
                backgroundColor: pressed ? c.surface : undefined,
              },
            ]}
          >
            <History size={15} strokeWidth={1.75} color={c.muted} />
            <Txt numberOfLines={1} kind="meta" style={{ flex: 1 }}>
              {completion}
            </Txt>
            <Txt kind="meta" style={{ color: c.accent, fontWeight: '500' }}>
              {compact ? t('补全', 'Fill') : t('补全 · Tab', 'Fill · Tab')}
            </Txt>
          </Pressable>
        </Animated.View>
      )}
      <View
        onLayout={(e) => measureFrame(e.nativeEvent.layout.y)}
        style={{
          borderWidth: border,
          borderColor: focused ? c.accent : c.border,
          borderRadius: layout.stacked || uploads.length || skill ? 22 : touch / 2 + border + framePadding,
          borderCurve: 'continuous',
          backgroundColor: c.card,
          boxShadow: focused
            ? `0 0 0 3px ${c.soft}, 0 8px 24px -14px ${c.shadowStrong}`
            : `0 1px 2px ${c.shadow}, 0 8px 22px -14px ${c.shadowStrong}`,
          padding: framePadding,
        }}
      >
        {(!!uploads.length || !!skill) && (
          <ScrollView
            horizontal
            directionalLockEnabled
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{ gap: 8, paddingHorizontal: 8, paddingTop: 6, paddingBottom: 2 }}
          >
            {skill && (
              <Button
                label={skill.name}
                icon={X}
                disabled={busy}
                variant="secondary"
                onPress={() => select(undefined)}
              />
            )}
            {uploads.map((f, i) => (
              <View
                key={i}
                style={[
                  styles.row,
                  {
                    backgroundColor: c.surface,
                    borderRadius: 12,
                    borderCurve: 'continuous',
                    borderWidth: StyleSheet.hairlineWidth,
                    borderColor: c.border,
                    paddingLeft: 8,
                  },
                ]}
              >
                <AttachmentPreview file={f} index={i} show={show} />
                <IconButton
                  icon={X}
                  size={16}
                  label={t('移除', 'Remove') + ' ' + f.name}
                  disabled={editingFiles || busy}
                  onPress={() => remove(i)}
                />
              </View>
            ))}
          </ScrollView>
        )}
        <View
          onLayout={(e) => measureEditor(e.nativeEvent.layout.y)}
          style={{ paddingBottom: layout.toolbar }}
        >
          {layout.measure && (
            <Text
              pointerEvents="none"
              accessible={false}
              accessibilityElementsHidden
              importantForAccessibility="no-hide-descendants"
              numberOfLines={2}
              textBreakStrategy="simple"
              onTextLayout={({ nativeEvent: { lines } }) => {
                if (lines.length) wrap(lines.length > 1)
              }}
              style={[
                styles.body,
                { position: 'absolute', opacity: 0, start: layout.probeStart, end: layout.probeEnd },
              ]}
            >
              {text}
            </Text>
          )}
          {stage >= 2 && (
            <View style={{ position: 'absolute', start: 0, bottom: 0 }}>
              <IconButton
                icon={Plus}
                size={21}
                color={c.secondary}
                label={t('附件和技能', 'Attachments and skills')}
                disabled={busy || editingFiles}
                onPress={() => {
                  Keyboard.dismiss()
                  show('add')
                }}
              />
            </View>
          )}
          <TextInput
            ref={inputRef}
            nativeID={completion ? 'kivio-completion' : undefined}
            autoComplete="off"
            importantForAutofill="no"
            multiline
            submitBehavior="newline"
            textBreakStrategy="simple"
            textAlignVertical="center"
            accessibilityLabel={t('消息', 'Message')}
            placeholder={
              approvalActive
                ? compact
                  ? t('补充方向…', 'Steer…')
                  : t('发消息补充新方向…', 'Reply with new direction…')
                : waiting || chat?.runId
                  ? compact
                    ? t('草稿…', 'Draft…')
                    : t('写下草稿，支持 / 与 @…', 'Draft a message (/ or @)…')
                  : compact
                    ? t('消息…', 'Type…')
                    : t('输入消息，支持 / 与 @…', 'Message (/ or @)…')
            }
            placeholderTextColor={c.muted}
            cursorColor={c.accent}
            selectionColor={c.accent}
            underlineColorAndroid="transparent"
            keyboardAppearance={dark ? 'dark' : 'light'}
            selection={forcedSelection}
            onFocus={() => focus(true)}
            onBlur={() => {
              focus(false)
              forceSelection(undefined)
            }}
            onSelectionChange={({ nativeEvent: { selection } }) => {
              if (forcedSelection) {
                if (selection.start === forcedSelection.start && selection.end === forcedSelection.end) {
                  forceSelection(undefined)
                } else {
                  return
                }
              }
              moveCaret(selection.start === selection.end ? selection.end : -1)
            }}
            onKeyPress={(event) => {
              if (completion && event.nativeEvent.key === 'Tab') {
                event.preventDefault()
                accept()
              }
            }}
            value={text}
            onChangeText={(v) => {
              if (completion && v === text + '\t') return accept()
              forceSelection(undefined)
              if (caret === undefined || caret === text.length) moveCaret(v.length)
              edit(v)
              if (error) fail('')
            }}
            style={[
              styles.body,
              {
                minHeight: layout.minHeight,
                maxHeight: layout.maxHeight,
                marginStart: layout.start,
                marginEnd: layout.end,
                paddingHorizontal: 0,
                paddingVertical: editorPadding,
                color: c.text,
              },
            ]}
          />
          <View style={{ position: 'absolute', bottom: 0, end: 0, flexDirection: 'row' }}>
            {stage >= 2 && (
              <IconButton
                label={recording ? t('取消听写', 'Cancel dictation') : t('本机听写', 'On-device dictation')}
                icon={recording ? Square : Mic}
                size={19}
                color={recording ? c.danger : c.secondary}
                onPress={speak}
              />
            )}
            <Animated.View style={{ transform: [{ scale: slotPop }] }}>
              {showStopInSlot ? (
                <IconButton
                  icon={Square}
                  size={14}
                  label={stopping ? t('正在请求停止', 'Stopping') : t('停止本轮', 'Stop turn')}
                  fill={c.dangerSoft}
                  color={c.danger}
                  disabled={!canStop || !!stopping}
                  busy={!!stopping}
                  onPress={() => {
                    feedback('select')
                    onStop?.()
                  }}
                />
              ) : (
                <IconButton
                  icon={ArrowUp}
                  size={18}
                  label={queued && eligible ? t('加入待发队列', 'Queue message') : t('发送', 'Send')}
                  fill={blocked ? c.hover : c.prominent}
                  color={blocked ? c.muted : c.onProminent}
                  disabled={blocked}
                  busy={busy}
                  onPress={send}
                />
              )}
            </Animated.View>
          </View>
        </View>
      </View>
      {menu !== undefined && (
        <Sheet
          title={
            file?.name ||
            (menu === 'skills' ? t('选择技能', 'Choose skill') : t('添加到消息', 'Add to message'))
          }
          close={() => show(undefined)}
        >
          {menu === 'add' ? (
            <>
              {canUpload ? (
                <>
                  <Row title={t('相册', 'Photos')} icon={Images} onPress={() => attach('photos')} />
                  <Row title={t('拍照', 'Take photo')} icon={Camera} onPress={() => attach('camera')} />
                  <Row
                    title={t('选取文件', 'Choose file')}
                    icon={FileText}
                    onPress={() => attach('files')}
                  />
                </>
              ) : (
                <Row
                  title={t(
                    '当前电脑不支持附件，请更新电脑端。',
                    'Update the computer to send attachments.',
                  )}
                />
              )}
              {h.writable && (
                <>
                  <Row
                    title={t('斜杠命令 (/ 命令与技能)', 'Slash commands (/)')}
                    icon={Slash}
                    onPress={() => {
                      show(undefined)
                      setTimeout(() => triggerQuickInsert('/'), 60)
                    }}
                  />
                  <Row
                    title={t('引用文件、Bot 或插件 (@)', 'Mention file, Bot, or plugin (@)')}
                    icon={AtSign}
                    onPress={() => {
                      show(undefined)
                      setTimeout(() => triggerQuickInsert('@'), 60)
                    }}
                  />
                  <Row title={t('选择技能', 'Choose skill')} icon={Stars} onPress={() => show('skills')} />
                </>
              )}
            </>
          ) : menu === 'skills' ? (
            <Skills
              host={h}
              onSelect={(s) => {
                select(s)
                show(undefined)
              }}
            />
          ) : file ? (
            <View style={styles.pad}>
              <Txt>{file.mimeType + ' · ' + Math.ceil((file.base64.length * 0.75) / 1024) + ' KiB'}</Txt>
              {file.mimeType.startsWith('image/') && (
                <Image
                  resizeMode="contain"
                  source={{ uri: 'data:' + file.mimeType + ';base64,' + file.base64 }}
                  style={{ width: '100%', height: height / 2 }}
                />
              )}
            </View>
          ) : null}
        </Sheet>
      )}
    </View>
  )
}
