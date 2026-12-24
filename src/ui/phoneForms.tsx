import React, { useRef } from 'react'
import { Keyboard, ScrollView } from 'react-native'
import { useKit } from './kit'
import { usePrompt } from './prompts'

/** Positions live in the owning screen only. Returning to a list should not
 * scroll through its items, or persist a stale pixel offset across launches. */
export function ReturnList({position, ...props}: React.ComponentProps<typeof ScrollView> & {
  position?: { current: number }
}) {
  const initial = useRef({ x: 0, y: position?.current ?? 0 }).current
  return <ScrollView {...props} contentOffset={initial}
    scrollEventThrottle={48}
    onScroll={position ? event => {
      position.current = Math.max(0, event.nativeEvent.contentOffset.y)
      props.onScroll?.(event)
    } : props.onScroll}
  />
}

export function useDiscardChanges() {
  const ask = usePrompt()
  const { t } = useKit()
  return (exit: () => void) => {
    Keyboard.dismiss()
    ask(t('放弃未保存的修改？','Discard changes?'), '', [
      { text: t('继续编辑','Keep editing'), style: 'cancel' },
      { text: t('放弃','Discard'), style: 'destructive', onPress:exit },
    ])
  }
}
