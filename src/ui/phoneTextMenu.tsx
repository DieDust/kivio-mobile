import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import { Keyboard, useWindowDimensions, type GestureResponderEvent } from 'react-native'
import { ChevronLeft, Ellipsis } from 'lucide-react-native'
import type { Turn } from '../../modules/kivio-agent'
import { useKit, type Translate } from './kit'
import { MessageSelectQuoteSheet } from './messageSelectQuote'
import { ActionPopup, type MenuItem } from './phoneMotion'
import type { AnchorRect } from './popupPlacement'
import type { ReplyTextActions } from './reply'
import { replyLabels } from './replyBar'
import {
  messageActions, messageDraft, messageValue, phoneReplyKeys,
  type DraftBlock, type MessageAccess, type MessageRole, type MessageTarget,
} from './phoneTextActions'

type TextTarget = MessageTarget & {
  click: (key: string, value: string) => void
}
const OpenTextMenu = createContext<{
  open: (target: TextTarget, event?: GestureResponderEvent) => void
  access: MessageAccess
} | undefined>(undefined)

export function useMessageText(click: TextTarget['click'], turn: Turn, allowed?: readonly string[]) {
  const context = useContext(OpenTextMenu)
  const open = context?.open
  const { t } = useKit()
  const textActions = useCallback((role: MessageRole, text: string, guidance = false): ReplyTextActions | undefined => {
    if (!open || !text.trim()) return
    const target = { role, text, click, turn, allowed, guidance }
    const label = role === 'user' ? t('消息操作', 'Message actions') : t('回复操作', 'Reply actions')
    return {
      onLongPress: (event) => open(target, event),
      accessibilityRole: 'text',
      accessibilityHint: role === 'user' ? t('长按打开消息操作', 'Hold for message actions') : t('长按打开回复操作', 'Hold for reply actions'),
      accessibilityActions: [{ name: 'longpress', label }],
      onAccessibilityAction: (event) => {
        if (event.nativeEvent.actionName === 'longpress') open(target)
      },
    }
  }, [open, click, turn, allowed, t])
  return { textActions, barActions: context ? phoneReplyKeys(turn, context.access, allowed) : allowed }
}

export function draftReason(t: Translate, reason: DraftBlock | 'length' | 'empty') {
  switch (reason) {
    case 'readonly': return t('请先新建对话', 'Start a new chat first')
    case 'busy': return t('请等当前操作结束', 'Wait for the current action to finish')
    case 'draft': return t('请先处理输入框中的草稿', 'Finish the current draft first')
    case 'length': return t('文字过长，请选择部分文字复制', 'Too long. Select a passage to copy.')
    case 'empty': return t('没有可编辑的文字', 'No text to edit')
  }
}

/** One menu per chat, outside the inverted and virtualized list. */
export function PhoneTextMenu({ block, canRevise, canHandoff, children }: MessageAccess & { children: React.ReactNode }) {
  const { t, feedback, settings, notice } = useKit()
  const { width, height, fontScale } = useWindowDimensions()
  const [menu, show] = useState<TextTarget & { anchor: AnchorRect; more?: boolean }>()
  const [selection, select] = useState<TextTarget>()
  useEffect(() => show(undefined), [width])
  const open = useCallback((target: TextTarget, event?: GestureResponderEvent) => {
    const { pageX = width / 2, pageY = height / 2 } = event?.nativeEvent ?? {}
    Keyboard.dismiss()
    feedback('select')
    // Leave the pressed line and finger clear, also when the popup flips up.
    const padding = Math.min(40, 23 * Math.max(1, fontScale))
    show({ ...target, anchor: { x: pageX, y: pageY - padding, width: 1, height: 2 * padding } })
  }, [width, height, fontScale, feedback])
  const context = useMemo(() => ({ open, access: { block, canRevise, canHandoff } }), [open, block, canRevise, canHandoff])

  let popup: React.ReactNode
  if (menu) {
    const labels = replyLabels(t)
    const slots = Math.min(4, Math.max(2, Math.floor(height / (88 * Math.max(1, fontScale))) - 4))
    const { main, extra } = messageActions(menu, context.access, settings.replyLayout, slots)
    const more = !!menu.more && !!extra.length
    const back = () => show({ ...menu, more: false })
    const items: MenuItem[] = (more ? extra : main).map((key) => {
      const [icon, label] = labels[key]
      const text = messageValue(menu, key)
      const error = key === 'quote' || key === 'repeat' ? messageDraft(key, text, block).error : undefined
      return {
        icon, label,
        detail: error && draftReason(t, error),
        disabled: !!error,
        danger: key === 'deleteTurn',
        run: () => key === 'selectText' ? select(menu) : menu.click(key, text),
      }
    })
    if (more) items.unshift({ icon: ChevronLeft, label: t('返回', 'Back'), run: back, keepOpen: true })
    else if (extra.length) items.push({
      icon: Ellipsis, label: menu.role === 'assistant' ? t('更多回复操作', 'More reply actions') : t('更多消息操作', 'More message actions'),
      divider: true, keepOpen: true, run: () => show({ ...menu, more: true }),
    })
    popup = <ActionPopup anchor={menu.anchor} onClose={() => show(undefined)} onStepBack={more ? back : undefined} actions={items} />
  }

  return (
    <OpenTextMenu.Provider value={context}>
      {children}
      {popup}
      {selection && (
        <MessageSelectQuoteSheet
          phone
          message={{ content: selection.text }}
          archived={block === 'readonly' || !!(selection.allowed && !selection.allowed.includes('repeat'))}
          quoteBlocked={block && draftReason(t, block)}
          onClose={() => select(undefined)}
          onCopy={(text) => selection.click('copy', text)}
          onQuote={(text) => {
            const { error } = messageDraft('quote', text, block)
            if (error) return notice(draftReason(t, error))
            select(undefined)
            feedback('select')
            selection.click('quote', text)
          }}
        />
      )}
    </OpenTextMenu.Provider>
  )
}
