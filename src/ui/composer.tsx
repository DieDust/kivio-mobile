import { routesOf } from '../core/devices'
import { memo, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Image, Keyboard, ScrollView, Text, TextInput, View, useWindowDimensions } from 'react-native'
import { FocusablePressable as Pressable } from './gestures'
import {
  ArrowUp,
  Camera,
  FileText,
  History,
  Images,
  Mic,
  Plus,
  Square,
  Stars,
  X,
} from 'lucide-react-native'
import * as Picker from 'expo-image-picker'
import * as DocumentPicker from 'expo-document-picker'
import { File, Paths } from 'expo-file-system'
import { useFocusEffect, useIsFocused } from '@react-navigation/native'
import { composeState, localCompletion } from './composition'
import { composerLayout, editorPadding } from './composerLayout'
import { mobile, type Host, type Upload } from '../core'
import { stage } from '../stage'
import { cancelDictation, dictation, observeCompletion } from '../system'
import { Button, IconButton, Row, Sheet, Txt, styles, touch, useKit, usePress } from './kit'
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
    // Expo's copies may outlive the encrypted draft. Never touch a library
    // original or any file outside the app's private cache.
    const cache = Paths.cache.uri.replace(/\/+$/, '') + '/'
    for (const p of picked) {
      try {
        const file = new File(p.uri)
        if (file.uri.startsWith(cache) && file.exists) file.delete()
      } catch {}
    }
  }
}
// Keep image URIs and native image views stable while the draft changes.
const AttachmentPreview = memo(function AttachmentPreview({
  file,
  index,
  show,
}: {
  file: Upload
  index: number
  show: (i: number) => void
}) {
  const { c } = useKit()
  const press = usePress(() => show(index))
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={file.name}
      {...press}
      style={({ pressed }) => [
        styles.row,
        { minHeight: touch, minWidth: touch, maxWidth: 180, opacity: pressed ? 0.65 : 1 },
      ]}
    >
      {file.mimeType.startsWith('image/') ? (
        <Image
          source={{ uri: 'data:' + file.mimeType + ';base64,' + file.base64 }}
          style={{ width: 36, height: 36, borderRadius: 6 }}
        />
      ) : (
        <FileText size={18} color={c.muted} />
      )}
      <Txt numberOfLines={1} kind="meta" style={{ flexShrink: 1 }}>
        {file.name}
      </Txt>
    </Pressable>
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
export function Composer({
  host: h,
  id,
  viewport,
  recording,
  onRecordingChange: record,
}: {
  host: Host
  id: string
  viewport: number
  recording: boolean
  onRecordingChange: (active: boolean) => void
}) {
  const { c, t, feedback } = useKit(),
    { text, edit } = useDraft(h, id)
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
  const uploads = h.uploads[id] || [],
    chat = h.chats[id]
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
  const editingFiles = loading || files.busy
  const blocked = !eligible || editingFiles || recording || (!text.trim() && !uploads.length)
  const tight = viewport < 4 * touch
  const bottomPadding = tight ? 2 : 12
  const suggest =
    focused &&
    active &&
    !tight &&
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
  const listening = useRef(false),
    picking = useRef(false)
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
  // These offsets include notices, suggestions and the attachment strip. The
  // parent has already excluded the header, navigation and software keyboard.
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
    // Keep the full row when joining two paragraphs until the joined text
    // has actually been measured. Clearing the draft resets it immediately.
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
    picking.current = true
    show(undefined)
    load(true)
    fail('')
    try {
      const added = await pick(source)
      if (!added.length) return
      const all = [...uploads, ...added]
      if (all.reduce((n, x) => n + x.base64.length + x.name.length * 4, 0) > cap) throw new Error('SIZE')
      await mobile.draftUploads(h.key, id, all, h.uploads[id] ?? null)
    } catch (e) {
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
      load(false)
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
    // A native edit, a receipt or a different view can update the journal
    // between rendering this button and receiving the press.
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
    run(async () => {
      await mobile.send(h.key, id, text, uploads, skill?.id, progress)
      select(undefined)
      if (!offline && isVisible()) feedback('confirm')
    }, fail)
  }
  const file = typeof menu === 'number' ? uploads[menu] : undefined
  return (
    <View style={{ paddingHorizontal: 14, paddingBottom: bottomPadding, paddingTop: tight ? 2 : 8, gap: 6 }}>
      {!!error && (
        <Txt kind="meta" accessibilityRole="alert" style={{ color: c.danger, paddingHorizontal: 8 }}>
          {error}
        </Txt>
      )}
      {!plain && (
        <Txt kind="meta" accessibilityLiveRegion="polite" style={{ paddingHorizontal: 8 }}>
          {t(
            '可能含敏感内容，仅临时保留草稿，需在线发送。',
            'Possibly sensitive. Draft kept in memory only. Send while online.',
          )}
        </Txt>
      )}
      {offline && plain && !hasConflict && (
        <Txt kind="meta" style={{ paddingHorizontal: 8 }}>
          {queued && eligible
            ? t(
                '离线 · 发送后 1 分钟内重连，核对话题后续发',
                'Offline · Queue for 1 min. Resumes only if the conversation is unchanged.',
              )
            : t('未发送，恢复连接后可发送', 'Not sent. Reconnect to send.')}
        </Txt>
      )}
      {!offline && !h.writable && (
        <Txt kind="meta" style={{ paddingHorizontal: 8 }}>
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
      {!!chat?.archived && <Txt kind="meta">{t('此对话已归档。', 'This conversation is archived.')}</Txt>}
      {recording && (
        <Txt kind="meta">{t('本机听写中，点方块取消', 'Dictating on device. Tap stop to cancel.')}</Txt>
      )}
      {(loading || (busy && uploads.length > 0)) && (
        <Txt kind="meta">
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
        <View style={[styles.row, { paddingStart: 8 }]}>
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
      {!!completion && (
        <Pressable
          {...completePress}
          accessibilityRole="button"
          accessibilityLabel={t('从本对话补全为 ', 'Complete from this conversation with ') + completion}
          accessibilityHint={t('仅填入草稿', 'Inserts into your draft only')}
          style={({ pressed }) => [
            styles.row,
            {
              minHeight: touch,
              paddingHorizontal: 10,
              borderRadius: 12,
              backgroundColor: pressed ? c.soft : undefined,
            },
          ]}
        >
          <History size={16} color={c.muted} />
          <Txt numberOfLines={1} kind="meta" style={{ flex: 1 }}>
            {completion}
          </Txt>
          <Txt kind="meta" style={{ color: c.accent }}>
            {compact ? t('补全', 'Fill') : t('补全 · Tab', 'Fill · Tab')}
          </Txt>
        </Pressable>
      )}
      <View
        onLayout={(e) => measureFrame(e.nativeEvent.layout.y)}
        style={{
          borderWidth: border,
          borderColor: focused ? c.accent : c.border,
          borderRadius: layout.stacked || uploads.length || skill ? 22 : touch / 2 + border + framePadding,
          borderCurve: 'continuous',
          backgroundColor: c.bg,
          boxShadow: '0 2px 8px rgba(18, 32, 64, 0.05)',
          padding: framePadding,
        }}
      >
        {(!!uploads.length || !!skill) && (
          <ScrollView
            horizontal
            directionalLockEnabled
            keyboardShouldPersistTaps="handled"
            contentContainerStyle={{ gap: 8, paddingHorizontal: 8, paddingTop: 8 }}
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
                  { backgroundColor: focused ? c.surface : c.bg, borderRadius: 10, paddingLeft: 8 },
                ]}
              >
                <AttachmentPreview file={f} index={i} show={show} />
                <IconButton
                  icon={X}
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
                size={24}
                color={c.text}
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
            nativeID={completion ? 'kivio-completion' : undefined}
            autoComplete="off"
            importantForAutofill="no"
            multiline
            submitBehavior="newline"
            textBreakStrategy="simple"
            textAlignVertical="center"
            accessibilityLabel={t('消息', 'Message')}
            placeholder={
              waiting || chat?.runId
                ? compact
                  ? t('草稿…', 'Draft…')
                  : t('写下草稿…', 'Draft a message…')
                : compact
                  ? t('消息…', 'Type…')
                  : t('输入消息…', 'Message…')
            }
            placeholderTextColor={c.muted}
            cursorColor={c.accent}
            onFocus={() => focus(true)}
            onBlur={() => focus(false)}
            onSelectionChange={({ nativeEvent: { selection } }) =>
              moveCaret(selection.start === selection.end ? selection.end : -1)
            }
            onKeyPress={(event) => {
              if (completion && event.nativeEvent.key === 'Tab') {
                event.preventDefault()
                accept()
              }
            }}
            value={text}
            onChangeText={(v) => {
              if (completion && v === text + '\t') return accept()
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
                color={recording ? c.danger : c.text}
                onPress={speak}
              />
            )}
            <IconButton
              icon={ArrowUp}
              label={queued && eligible ? t('加入待发队列', 'Queue message') : t('发送', 'Send')}
              fill={c.accent}
              color={c.onAccent}
              disabled={blocked}
              busy={busy}
              onPress={send}
            />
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
                <Row title={t('选择技能', 'Choose skill')} icon={Stars} onPress={() => show('skills')} />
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
