import React, { useCallback, useLayoutEffect, useRef, useState, type ReactNode } from 'react'
import { Animated, type LayoutChangeEvent } from 'react-native'
import { disclosureMotion, type DisclosureLayout } from './disclosureMotion'
import { EASE_IN_OUT, EASE_OUT } from './gestures'
import { useKit } from './kit'

type Props = { open: boolean; enter?: boolean; children: ReactNode | (() => ReactNode) }

/** Keep the region (and only this region) mounted for the exit. Fabric's
 * global layout animation also moves unrelated cells of the inverted list. */
export function PhoneDisclosure({ open, enter, children }: Props) {
  const { reduceMotion } = useKit()
  const [retained, retain] = useState(false)
  const initial = useRef(true)
  useLayoutEffect(() => {
    initial.current = false
    if (open || reduceMotion) retain(open)
  }, [open, reduceMotion])
  const finished = useCallback(() => retain(false), [])
  if (!open && (!retained || reduceMotion)) return null
  return (
    <MeasuredDisclosure open={open} instant={reduceMotion} natural={initial.current && !enter} finished={finished}>
      {typeof children === 'function' ? children() : children}
    </MeasuredDisclosure>
  )
}

function MeasuredDisclosure({ open, instant, natural, finished, children }: {
  open: boolean
  children: ReactNode
  natural: boolean
  instant: boolean
  finished: () => void
}) {
  const [height] = useState(() => new Animated.Value(0))
  const [opacity] = useState(() => new Animated.Value(natural || instant ? 1 : 0))
  const [layout, setLayout] = useState<DisclosureLayout>(natural || instant ? 'natural' : 'measure')
  const measured = useRef(0)
  const action = disclosureMotion(layout, open, instant)
  const onLayout = useCallback(({ nativeEvent }: LayoutChangeEvent) => {
    // Keep the latest size for the next exit. A resize is not a new entrance.
    measured.current = nativeEvent.layout.height
    if (layout === 'measure') setLayout('fixed')
  }, [layout])
  useLayoutEffect(() => {
    if (action === 'wait' || action === 'rest') return
    if (action === 'remove') return finished()
    if (action === 'reveal') {
      opacity.setValue(1)
      setLayout('natural')
      return
    }
    if (action === 'pin') {
      if (!measured.current) return finished()
      height.setValue(measured.current)
      setLayout('fixed')
      return
    }
    const expanding = action === 'expand'
    const motion = Animated.parallel([
      Animated.timing(height, {
        toValue: expanding ? measured.current : 0, duration: expanding ? 235 : 175,
        easing: expanding ? EASE_OUT : EASE_IN_OUT, useNativeDriver: false, isInteraction: false,
      }),
      Animated.timing(opacity, {
        toValue: expanding ? 1 : 0, duration: expanding ? 158 : 115,
        easing: EASE_OUT, useNativeDriver: true, isInteraction: false,
      }),
    ])
    let current = true
    motion.start(result => {
      if (!current || !result.finished) return
      if (expanding) setLayout('natural')
      else finished()
    })
    return () => {
      current = false
      motion.stop()
    }
  }, [action, height, opacity, finished])

  const free = instant || layout === 'natural'
  return (
    <Animated.View
      importantForAccessibility={open ? 'auto' : 'no-hide-descendants'}
      accessibilityElementsHidden={!open}
      pointerEvents={open ? 'auto' : 'none'}
      style={free ? undefined : { height, overflow: 'hidden' }}
    >
      <Animated.View
        onLayout={onLayout}
        style={[
          !free && { position: 'absolute', top: 0, left: 0, right: 0 },
          { opacity: instant ? 1 : opacity },
        ]}
      >
        {children}
      </Animated.View>
    </Animated.View>
  )
}
