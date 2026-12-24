import { Text, View } from 'react-native'
import { chatFrame } from './chatLayout'

// A translated or large-text hint must never resize the multiline input.
// TextInput itself carries the accessible label.
export function ComposerHint({ label, color }: { label: string; color: string }) {
  return (
    <View
      pointerEvents="none"
      style={{ position: 'absolute', left: chatFrame.field.paddingHorizontal, right: 2 }}
    >
      <Text
        accessible={false}
        numberOfLines={1}
        adjustsFontSizeToFit
        minimumFontScale={0.82}
        style={{ fontSize: chatFrame.field.fontSize, lineHeight: chatFrame.field.lineHeight, color }}
      >
        {label}
      </Text>
    </View>
  )
}
