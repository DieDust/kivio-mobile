import React, { useLayoutEffect, useRef, useState } from 'react'
import { Text, TextInput, View } from 'react-native'
import { mobile, type Host } from '../core'
import { problem } from './flow'
import { Button, Sheet, SurfaceCard, styles, useKit } from './kit'
import { place, writableDirectory, type Place } from './phonePlaces'

export type NewWorkspace = { at: Place; kind: 'project' | 'set' }

// Pin the sheet to the authenticated computer that was visible when it
// opened. Never send a stale form to the device now occupying that row.
export function NewWorkspaceSheet({ target, host, close, created }: {
  target: NewWorkspace
  host?: Host
  close: () => void
  created: (at: Place) => void
}) {
  const { c, t, notice, dark } = useKit()
  const [name, edit] = useState('')
  const [busy, working] = useState(false)
  const [error, fail] = useState('')
  const [uncertain, unresolved] = useState(false)
  const sending = useRef(false)
  const active = useRef(true)
  const valid = writableDirectory(host, target.at)
  const project = target.kind === 'project'
  const field = project ? t('项目名称', 'Project name') : t('集名称', 'Set name')
  const heading = project ? t('新建项目', 'New project') : t('新建集', 'New set')
  const duplicate = t('已存在同名分组，请换一个名称。', 'This name is already taken. Choose another.')
  const stale = t('电脑连接或权限已变化，请重新打开。', 'The connection or permissions changed. Reopen this form.')
  const clean = name.trim()
  const exists = (project ? host?.projects : host?.sets)?.some(g => g.name.trim() === clean)
  const tooLong = [...clean].length > 80
  const disabled = !valid || busy || uncertain || !clean || exists || tooLong || /[\u0000-\u001f\u007f]/.test(clean)
  const message = error || (tooLong ? t('名称最多 80 个字符。', 'Use up to 80 characters.') : exists ? duplicate : '')
  // Cancel only the local continuation. If the computer already received
  // the command its own receipt and directory are still reconciled by core.
  useLayoutEffect(() => {
    active.current = valid
    if (!valid) {
      close()
      notice(stale)
    }
    return () => { active.current = false }
  }, [valid])
  function dismiss() {
    if (sending.current || !active.current) return
    active.current = false
    close()
  }
  function latest() {
    return mobile.snapshot().hosts.find(h => writableDirectory(h, target.at))
  }
  async function submit() {
    if (sending.current || disabled || !active.current) return
    const original = latest()
    if (!original) {
      dismiss()
      return notice(stale)
    }
    sending.current = true
    working(true)
    fail('')
    try {
      const { id } = await mobile.createWorkspace(original.key, target.kind, clean)
      if (!active.current) return
      const current = latest()
      const group = current && (project ? current.projects : current.sets).find(g => g.id === id)
      if (!group || !current) {
        unresolved(true)
        fail(t('电脑已确认创建。请刷新目录查看。', 'Created on the computer. Refresh to view it.'))
        return
      }
      active.current = false
      created(place(current, target.kind, group.id))
    } catch (e) {
      if (!active.current) return
      const code = e instanceof Error ? e.message : e
      if (code === 'UNKNOWN') unresolved(true)
      fail(code === 'UNKNOWN' ? t('没收到创建回执，请在原电脑的目录核对，勿重复创建。', 'No receipt arrived. Check the original computer before creating another group.')
        : code === 'CONFLICT' ? duplicate
        : code === 'INVALID' ? t('请检查分组名称。', 'Check the name.') : problem(e, t))
    } finally {
      sending.current = false
      if (active.current) working(false)
    }
  }
  return (
    <Sheet title={heading} close={dismiss}>
      <View style={[styles.pad, { gap: 12 }]}>
        <Text numberOfLines={1} style={{ color: c.secondary, fontSize: 14 }}>{host?.label || host?.machine}</Text>
        <SurfaceCard style={{ paddingHorizontal: 12 }}>
          <TextInput
            autoFocus
            disableFullscreenUI
            accessibilityLabel={field}
            placeholder={field}
            placeholderTextColor={c.muted}
            keyboardAppearance={dark ? 'dark' : 'light'}
            value={name}
            onChangeText={v => { edit(v); fail('') }}
            maxLength={256}
            editable={!busy && !uncertain}
            returnKeyType="done"
            onSubmitEditing={() => void submit()}
            style={{ fontSize: 16, color: c.text, minHeight: 48 }}
          />
        </SurfaceCard>
        {!!message && <Text accessibilityLiveRegion="polite" style={{ color: uncertain ? c.secondary : c.danger }}>{message}</Text>}
        {uncertain
          ? <Button label={t('关闭', 'Close')} onPress={dismiss} />
          : <Button label={t('创建', 'Create')} busy={busy} disabled={disabled} onPress={() => void submit()} />}
      </View>
    </Sheet>
  )
}
