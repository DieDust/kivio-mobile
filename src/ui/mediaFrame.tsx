import { corners } from './corners'
import React, { useEffect, useRef, useState } from 'react'
import { Animated, Modal, Platform, StatusBar, StyleSheet, View } from 'react-native'
import { X } from 'lucide-react-native'
import { observeEscape } from '../system'
import { IconButton, Txt, styles, useKit, useModalRoom } from './kit'
import { useSheetDrag } from './gestures'

export type DismissMedia = (then?: () => void) => void
/** Preview, code, and Bot pages own a single modal transition. Invoke a
 * follow-up only after native dismissal so iOS can present the next screen. */
export function MediaFrame({
  title,
  subtitle,
  actions,
  photo = false,
  onClose,
  children,
}: {
  title: string
  subtitle?: string
  actions?: React.ReactNode
  photo?: boolean
  onClose: () => void
  children: (dismiss: DismissMedia) => React.ReactNode
}) {
  const { t, c, feedback, reduceMotion } = useKit()
  const frame = useModalRoom()
  const { paneWidth, paneHeight, insets } = frame
  const wide = paneWidth >= 740 && paneHeight > 540 && !photo
  const chosen = useRef<(() => void) | undefined>(undefined)
  const locked = useRef(false)
  const [visible, show] = useState(true)
  const seen = useRef(false)
  const finish = () => {
    if (seen.current) return
    seen.current = true
    onClose()
    chosen.current?.()
  }
  const drag = useSheetDrag(
    () => {
      if (Platform.OS === 'ios') show(false)
      else finish()
    },
    reduceMotion,
    () => feedback('select'),
    wide || photo,
    { windowHeight: paneHeight },
  )
  const close: DismissMedia = (next) => {
    if (locked.current || drag.closing) return
    locked.current = true
    chosen.current = next
    drag.dismiss()
  }
  const cancel = () => close()
  useEffect(() => observeEscape(cancel))
  const ink = photo ? '#f7f7fa' : c.text
  return (
    <Modal
      transparent
      visible={visible}
      animationType="none"
      statusBarTranslucent
      navigationBarTranslucent
      presentationStyle="overFullScreen"
      onDismiss={Platform.OS === 'ios' ? finish : undefined}
      onRequestClose={cancel}
      supportedOrientations={[
        'portrait',
        'portrait-upside-down',
        'landscape',
        'landscape-left',
        'landscape-right',
      ]}
    >
      {photo && <StatusBar barStyle="light-content" />}
      <View
        style={{
          flex: 1,
          paddingLeft: frame.left,
          paddingRight: frame.right,
          paddingTop: frame.top,
          paddingBottom: frame.bottom,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <Animated.View
          pointerEvents="none"
          style={[
            StyleSheet.absoluteFill,
            { backgroundColor: photo ? '#0e0f13' : c.scrim, opacity: drag.backdropOpacity },
          ]}
        />
        {wide && (
          <View
            accessible={false}
            style={StyleSheet.absoluteFill}
            onStartShouldSetResponder={() => true}
            onResponderRelease={cancel}
          />
        )}
        <Animated.View
          accessibilityViewIsModal
          onAccessibilityEscape={cancel}
          onLayout={(event) => drag.measure(event.nativeEvent.layout.height)}
          pointerEvents={drag.closing ? 'none' : 'auto'}
          style={{
            backgroundColor: photo ? 'transparent' : c.bg,
            overflow: 'hidden',
            width: wide ? Math.min(920, paneWidth - 48) : '100%',
            height: wide ? paneHeight - 42 : '100%',
            borderRadius: wide ? corners.sheet : 0,
            borderCurve: 'continuous',
            opacity: drag.contentOpacity,
            paddingLeft: wide || frame.left ? 0 : insets.left,
            paddingRight: wide || frame.right ? 0 : insets.right,
            paddingTop: wide || frame.top ? 0 : insets.top,
            paddingBottom: wide || frame.bottom ? 0 : insets.bottom,
            transform: [{ translateY: drag.translateY }, { scale: drag.scale }],
          }}
        >
          <View {...drag.handlers}>
            {!wide && !photo && (
              <View
                style={{
                  alignSelf: 'center',
                  height: 4,
                  borderRadius: corners.pill,
                  marginTop: 8,
                  width: 35,
                  opacity: 0.35,
                  backgroundColor: c.secondary,
                }}
              />
            )}
            <View
              style={[
                styles.row,
                {
                  paddingStart: 18,
                  paddingEnd: 6,
                  gap: 4,
                  minHeight: 52,
                  borderBottomWidth: photo ? 0 : StyleSheet.hairlineWidth,
                  borderColor: c.border,
                },
              ]}
            >
              <View style={{ flex: 1, gap: 1 }}>
                <Txt kind="title" numberOfLines={1} style={{ fontSize: 16, color: ink }}>
                  {title}
                </Txt>
                {!!subtitle && (
                  <Txt kind="meta" numberOfLines={1} style={{ fontSize: 11.5 }}>
                    {subtitle}
                  </Txt>
                )}
              </View>
              {actions}
              <IconButton icon={X} color={ink} label={t('关闭', 'Close')} onPress={cancel} />
            </View>
          </View>
          {children(close)}
        </Animated.View>
      </View>
    </Modal>
  )
}
