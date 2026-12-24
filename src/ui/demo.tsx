import { corners } from './corners'
import { useReducer, useRef } from 'react'
import { View } from 'react-native'
import { Circle, CircleCheck, CircleDot, Laptop, MessageCircleQuestion } from 'lucide-react-native'
import { demoStep, type DemoAnswer } from './demoState'
import { Button, Row, Sheet, SurfaceCard, Txt, styles, useKit } from './kit'

export function Demo({ onClose, onConnect }: { onClose: () => void; onConnect?: () => void }) {
  const { c, t, feedback } = useKit()
  const [state, dispatch] = useReducer(demoStep, { step: 'question' })
  const restoreFocus = useRef(true)
  const options: Record<DemoAnswer, string> = {
    progress: t('本周进展', 'This week’s progress'),
    next: t('下周待办', 'Next week’s tasks'),
  }
  const done = state.step === 'result'
  const Status = done ? CircleCheck : MessageCircleQuestion
  const color = done ? c.success : c.indigo
  return (
    <Sheet title={t('离线体验', 'Offline demo')} close={onClose} restoreFocus={restoreFocus}>
      <View style={{ padding: 20, gap: 16 }}>
        <View style={styles.row}>
          <Laptop size={16} strokeWidth={1.75} color={c.muted} />
          <Txt kind="meta" style={{ flex: 1 }}>
            {t('家里的电脑 · 示例对话', 'Home computer · Sample chat')}
          </Txt>
        </View>
        <View
          style={{
            alignSelf: 'flex-end',
            maxWidth: '88%',
            backgroundColor: c.bubble,
            paddingVertical: 10,
            paddingHorizontal: 15,
            borderRadius: corners.card,
            borderBottomEndRadius: 6,
            borderCurve: 'continuous',
          }}
        >
          <Txt>{t('帮我整理这周的会议记录。', 'Summarize this week’s meetings.')}</Txt>
        </View>
        <View style={styles.row}>
          <Status size={17} strokeWidth={1.85} color={color} />
          <Txt
            kind="label"
            accessibilityRole="header"
            accessibilityLiveRegion="polite"
            style={{ color, flex: 1, fontWeight: '600' }}
          >
            {done ? t('已完成', 'Complete') + ' · ' + options[state.answer] : t('需要你回答', 'Needs your answer')}
          </Txt>
        </View>
        {done ? (
          <>
            <Txt selectable>
              {state.answer === 'progress'
                ? t(
                    '本周完成了首页改版和消息搜索。小屏手机上的字号问题也已修复。',
                    'The new home screen and message search are ready. The text sizing issue on small phones is fixed.',
                  )
                : t(
                    '周一在两台手机上复测新版首页，周三邀请首批用户试用消息搜索。',
                    'Monday — Retest the home screen on two phones. Wednesday — Invite the first users to try message search.',
                  )}
            </Txt>
            <View style={{ gap: 6 }}>
              {onConnect && (
                <Button
                  label={t('连接我的电脑', 'Connect my computer')}
                  onPress={() => {
                    restoreFocus.current = false
                    onConnect()
                  }}
                />
              )}
              <Button
                label={t('再试一次', 'Try again')}
                variant={onConnect ? 'plain' : 'secondary'}
                onPress={() => dispatch('retry')}
              />
            </View>
          </>
        ) : (
          <>
            <Txt style={{ fontWeight: '500' }}>
              {t('你想先看哪部分？', 'Which part would you like to see first?')}
            </Txt>
            <SurfaceCard style={{ borderRadius: corners.field }}>
              {(['progress', 'next'] as const).map((key, index) => {
                const selected = key === state.answer
                return (
                  <Row
                    key={key}
                    inset={false}
                    hideBorder={index === 1}
                    title={options[key]}
                    full
                    chevron={false}
                    selected={selected}
                    icon={selected ? CircleDot : Circle}
                    iconColor={selected ? c.prominent : c.strong}
                    onPress={() => {
                      if (!selected) feedback('select')
                      dispatch({ choose: key })
                    }}
                  />
                )
              })}
            </SurfaceCard>
            <Button
              label={t('提交回答', 'Submit answer')}
              disabled={!state.answer}
              onPress={() => {
                feedback('confirm')
                dispatch('submit')
              }}
            />
          </>
        )}
      </View>
    </Sheet>
  )
}
