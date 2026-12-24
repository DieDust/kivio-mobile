import React, { useEffect, useRef, useState } from 'react'
import { TextInput, View } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import {
  Archive, Copy, Ellipsis, FolderOpen, GitCompare, MessageSquare, Pencil, Pin, PinOff, Terminal, Trash2,
} from 'lucide-react-native'
import { mobile, type Host, type Thread } from '../core'
import { Button, Row, Sheet, SurfaceCard, Txt, styles, useKit } from './kit'
import { problem, useStateView } from './flow'
import { MotionPress } from './phoneMotion'
import { useColors } from './phoneKit'
import { corners } from './corners'
import type { DesktopTool } from './phoneRemote'
import {
  applyComputerSessionAction, computerSession, computerSessionTarget,
  type ComputerSessionTarget, type ComputerSessionAction,
} from './computerSessionActions'

type Selection = {
  target: ComputerSessionTarget
  open: () => void
  tools?: (id: DesktopTool) => void
}

export function ComputerSessionMore({ title, onPress }: { title: string; onPress: () => void }) {
  const { t } = useKit()
  const c = useColors()
  return (
    <MotionPress
      accessibilityRole="button"
      accessibilityLabel={title + t('，更多操作', ', more actions')}
      onPress={onPress}
      style={({ pressed }) => ({
        width: 40, height: 44, borderRadius: corners.field, backgroundColor: pressed ? c.pill : 'transparent',
        alignItems: 'center', justifyContent: 'center',
      })}
    >
      <Ellipsis size={19} color={c.sub} />
    </MotionPress>
  )
}

export function useComputerSessionMenu() {
  const [selection, set] = useState<Selection>()
  const { feedback, notice, t } = useKit()
  // Keep the guard outside the sheet. It can be dismissed before a receipt
  // arrives, including by dragging it down during a slow connection.
  const pending = useRef(false)
  const show = (host: Host, thread: Thread, open: Selection['open'], tools?: Selection['tools']) => {
    if (pending.current) return notice(t('正在等待电脑确认。', 'Waiting for the computer to confirm.'))
    feedback('confirm')
    const target = computerSessionTarget(host, thread)
    set((previous) => previous ?? { target, open, tools })
  }
  const close = () => set((previous) => previous === selection ? undefined : previous)
  const menu = selection && <SessionSheet {...selection} close={close} pending={pending} />
  return { show, menu }
}

function SessionSheet({ target, open, tools, close, pending }: Selection & {
  close: () => void
  pending: React.RefObject<boolean>
}) {
  const { c, dark, feedback, notice, t } = useKit()
  const current = computerSession(useStateView(), target, mobile)
  const [page, setPage] = useState<'menu' | 'rename' | 'archive' | 'delete'>('menu')
  const [value, setValue] = useState(target.title)
  const [busy, setBusy] = useState(false)
  const closed = useRef(false)
  const title = target.title.trim() || t('新对话', 'New chat')
  const stale = t('连接或对话已变化，请重新打开菜单。', 'The connection or chat changed. Reopen the menu.')
  const unavailable = !current || (page !== 'menu' && !current[page])
  useEffect(() => {
    if (unavailable && !pending.current && !closed.current) {
      closed.current = true
      close()
      notice(stale)
    }
  }, [unavailable, close, notice, stale, pending])
  if (unavailable) return null

  function navigate(tool?: DesktopTool) {
    if (pending.current || closed.current) return
    closed.current = true
    const live = computerSession(mobile.snapshot(), target, mobile)
    close()
    if (!live || (tool === 'terminal' && !live.terminal)) return notice(stale)
    if (tool) tools?.(tool)
    else open()
  }

  async function run(action: ComputerSessionAction | { type: 'copy' }) {
    if (pending.current || closed.current) return
    pending.current = true
    setBusy(true)
    feedback('confirm')
    const success = {
      copy: t('已复制标题', 'Title copied'),
      pin: target.pinned ? t('已取消置顶', 'Unpinned') : t('已置顶', 'Pinned'),
      rename: t('已更新对话标题', 'Conversation renamed'),
      archive: t('已归档对话', 'Conversation archived'),
      delete: t('已删除对话', 'Conversation deleted'),
    }
    try {
      let ok: boolean
      if (action.type === 'copy') {
        ok = !!computerSession(mobile.snapshot(), target, mobile)?.copy
        if (ok && !(await Clipboard.setStringAsync(target.title))) throw new Error('COPY')
      } else ok = await applyComputerSessionAction(mobile, target, action)
      notice(ok ? success[action.type] : stale)
    } catch (error) {
      notice(action.type === 'copy' ? t('复制失败', 'Could not copy') : problem(error, t))
    } finally {
      pending.current = false
      closed.current = true
      close()
    }
  }

  const back = () => { if (!pending.current) setPage('menu') }
  const canSave = !!value.trim() && value.trim().length <= 240 && value.trim() !== target.title.trim()
  const save = () => { if (canSave) void run({ type: 'rename', title: value }) }
  const heading = {
    menu: title,
    rename: t('重命名对话', 'Rename conversation'),
    archive: t('归档对话', 'Archive conversation'),
    delete: t('删除对话', 'Delete conversation'),
  }
  return (
    <Sheet
      title={heading[page]}
      close={close}
      pageKey={page}
      onBack={page !== 'menu' ? back : undefined}
    >
      {page === 'menu' ? (
        <>
          <Row icon={MessageSquare} title={t('打开对话', 'Open chat')} disabled={busy} onPress={() => navigate()} />
          {tools && (
            <View style={[styles.pad, { flexDirection: 'row', gap: 8, paddingVertical: 8 }]}>
              {([
                ['terminal', Terminal, t('终端', 'Terminal')],
                ['files', FolderOpen, t('文件', 'Files')],
                ['diff', GitCompare, t('改动', 'Changes')],
              ] as const).map(([id, Glyph, label]) =>
                id === 'terminal' && !current.terminal ? null : (
                  <MotionPress
                    key={id}
                    accessibilityRole="button"
                    accessibilityLabel={label}
                    disabled={busy}
                    onPress={() => navigate(id)}
                    style={({ pressed }) => ({
                      flex: 1, alignItems: 'center', justifyContent: 'center', minHeight: 54, gap: 4,
                      paddingVertical: 8, borderRadius: corners.field, backgroundColor: pressed ? c.hover : c.surface,
                    })}
                  >
                    <Glyph size={18} color={c.text} strokeWidth={1.8} />
                    <Txt kind="meta" style={{ color: c.text, textAlign: 'center' }}>{label}</Txt>
                  </MotionPress>
                ),
              )}
            </View>
          )}
          {current.copy && (
            <Row icon={Copy} title={t('复制标题', 'Copy title')} disabled={busy} onPress={() => void run({ type: 'copy' })} />
          )}
          {current.pin && (
            <Row icon={target.pinned ? PinOff : Pin} title={target.pinned ? t('取消置顶', 'Unpin') : t('置顶', 'Pin')}
              disabled={busy} onPress={() => void run({ type: 'pin' })} />
          )}
          {current.rename && <Row icon={Pencil} title={heading.rename} disabled={busy} onPress={() => setPage('rename')} />}
          {current.archive && <Row icon={Archive} title={heading.archive} disabled={busy} onPress={() => setPage('archive')} />}
          {current.delete && (
            <Row icon={Trash2} iconColor={c.danger} title={heading.delete} disabled={busy} onPress={() => setPage('delete')} />
          )}
        </>
      ) : page === 'rename' ? (
        <View style={[styles.pad, { gap: 12 }]}>
          <SurfaceCard style={{ paddingHorizontal: 12, paddingVertical: 10 }}>
            <TextInput
              autoFocus
              accessibilityLabel={heading.rename}
              value={value}
              editable={!busy}
              onChangeText={setValue}
              maxLength={240}
              placeholder={t('输入对话标题…', 'Conversation title…')}
              placeholderTextColor={c.muted}
              keyboardAppearance={dark ? 'dark' : 'light'}
              returnKeyType="done"
              onSubmitEditing={save}
              style={[styles.body, { color: c.text, fontSize: 15.5, padding: 0 }]}
            />
          </SurfaceCard>
          <Button label={t('保存标题', 'Save title')} busy={busy} disabled={!canSave} onPress={save} />
        </View>
      ) : (
        <View style={[styles.pad, { gap: 12 }]}>
          <Txt>{current.working
            ? t('请先处理对话中的任务、待确认内容或草稿。', 'Finish any active work, pending requests or drafts first.')
            : page === 'delete'
              ? t(`确定永久删除「${title}」吗？此操作不可撤销。`, `Permanently delete "${title}"? This cannot be undone.`)
              : t(`确定归档「${title}」吗？归档后将从此列表移除。`, `Archive "${title}" and remove it from this list?`)}</Txt>
          <Button label={page === 'delete' ? t('永久删除', 'Delete permanently') : t('确认归档', 'Archive')}
            variant={page === 'delete' ? 'danger' : 'primary'} disabled={current.working} busy={busy}
            onPress={() => void run({ type: page, confirmed: true })} />
          <Button label={t('取消', 'Cancel')} variant="secondary" disabled={busy} onPress={back} />
        </View>
      )}
    </Sheet>
  )
}
