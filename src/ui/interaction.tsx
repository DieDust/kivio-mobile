import { routesOf } from '../core/devices'
import { memo, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import {
  Alert,
  Animated,
  ScrollView,
  StyleSheet,
  TextInput,
  View,
  useWindowDimensions,
  type HostInstance,
} from 'react-native'
import { FocusablePressable as Pressable } from './gestures'
import {
  ArrowUp,
  Check,
  ChevronDown,
  ChevronRight,
  MessageCircleQuestion,
  ShieldCheck,
} from 'lucide-react-native'
import { mobile, type Answers, type Host, type Pending } from '../core'
import {
  Button,
  DelayedSpinner,
  EASE_OUT,
  Field,
  RevealMotion,
  Txt,
  styles,
  touch,
  useKit,
  usePress,
  useRotation,
  useScalePress,
} from './kit'
import { canAnswer } from './routes'
import { choiceBounds, currentApproval } from './answerHints'
import { keepAnswer, readAnswer } from './answerMemory'
import { requestHeight, revealField } from './conversationLayout'
import { join, useAction, useFlow } from './flow'

const card = StyleSheet.create({
  shell: {
    borderRadius: 20,
    borderCurve: 'continuous',
    marginHorizontal: 16,
    marginVertical: 6,
    borderWidth: StyleSheet.hairlineWidth,
    overflow: 'hidden',
  },
  header: { minHeight: touch - 2, flex: 1, paddingVertical: 6, gap: 7 },
  prompt: { fontSize: 15.5, lineHeight: 22, fontWeight: '600' },
  body: { gap: 14, paddingBottom: 10, paddingHorizontal: 16 },
  actions: {
    borderTopWidth: StyleSheet.hairlineWidth,
    justifyContent: 'flex-end',
    paddingHorizontal: 14,
    paddingVertical: 10,
    gap: 8,
  },
  option: {
    minHeight: touch - 2,
    paddingHorizontal: 13,
    paddingVertical: 10,
    gap: 11,
  },
  mark: { width: 18, height: 18 },
  submit: { justifyContent: 'center', minHeight: touch - 4, maxWidth: '100%' },
  pill: { borderRadius: 999, paddingHorizontal: 18, paddingVertical: 9, gap: 6 },
})

const Choice = memo(function Choice({
  label,
  description,
  multiple,
  selected,
  disabled,
  divider,
  onPress,
}: {
  label: string
  description?: string | null
  multiple: boolean
  selected: boolean
  disabled: boolean
  divider?: boolean
  onPress: () => void
}) {
  const { c, feedback, reduceMotion } = useKit()
  const press = usePress(() => {
    feedback('select')
    onPress()
  })
  const springPress = useScalePress(reduceMotion, 0.985, disabled)
  return (
    <Animated.View
      style={{
        transform: [{ scale: springPress.scale }],
      }}
    >
      <Pressable
        accessibilityRole={multiple ? 'checkbox' : 'radio'}
        accessibilityLabel={[label, description].filter(Boolean).join(', ')}
        accessibilityState={{ checked: selected, disabled }}
        disabled={disabled}
        {...press}
        onPressIn={() => {
          press.onPressIn?.()
          springPress.onPressIn()
        }}
        onPressOut={springPress.onPressOut}
        style={({ pressed }) => [
          styles.row,
          card.option,
          {
            borderRadius: 10,
            borderCurve: 'continuous',
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: selected ? c.softLine : 'transparent',
            backgroundColor: selected ? (pressed ? c.softDeep : c.soft) : pressed ? c.hover : 'transparent',
          },
        ]}
      >
        <View
          style={[
            styles.centered,
            card.mark,
            {
              flexShrink: 0,
              borderRadius: multiple ? 5 : 9,
              borderWidth: 1.5,
              borderColor: selected ? (disabled ? c.muted : c.prominent) : c.strong,
              backgroundColor: selected ? (disabled ? c.muted : c.prominent) : 'transparent',
            },
          ]}
        >
          {selected &&
            (multiple ? (
              <Check size={12} strokeWidth={2.6} color={c.onProminent} />
            ) : (
              <View style={{ width: 7, height: 7, borderRadius: 3.5, backgroundColor: c.onProminent }} />
            ))}
        </View>
        <View style={{ flex: 1, gap: 2 }}>
          <Txt
            style={{
              fontSize: 14.5,
              lineHeight: 20,
              color: disabled ? c.muted : c.text,
              fontWeight: selected ? '600' : '500',
            }}
          >
            {label}
          </Txt>
          {!!description && <Txt kind="meta">{description}</Txt>}
        </View>
      </Pressable>
    </Animated.View>
  )
})

export const Question = memo(function Question({
  host: h,
  p,
  complete,
  visible,
  expanded,
  toggle,
  next,
  index,
  count,
  viewport,
  keyboard,
  stop,
  stopping,
}: {
  host: Host
  p: Pending
  complete: () => void
  visible: boolean
  expanded: boolean
  toggle: () => void
  next?: () => void
  index: number
  count: number
  viewport: number
  keyboard: boolean
  stop?: (submitting: boolean) => ReactNode
  stopping: boolean
}) {
  const { t, c, feedback, reduceMotion } = useKit()
  const [enter] = useState(() => new Animated.Value(reduceMotion ? 1 : 0))
  const enterTransform = useMemo(
    () => [
      {
        translateY: enter.interpolate({
          inputRange: [0, 1],
          outputRange: [8, 0],
        }),
      },
      {
        scale: enter.interpolate({
          inputRange: [0, 1],
          outputRange: [0.985, 1],
        }),
      },
    ],
    [enter],
  )
  useEffect(() => {
    if (!visible) return
    if (reduceMotion) {
      enter.setValue(1)
      return
    }
    enter.setValue(0)
    Animated.timing(enter, {
      toValue: 1,
      duration: 190,
      easing: EASE_OUT,
      useNativeDriver: true,
      isInteraction: false,
    }).start()
  }, [visible, reduceMotion, enter])
  const chevronRotation = useRotation(expanded, reduceMotion, '180deg', '0deg')
  const submitSpring = useScalePress(reduceMotion, 0.96)
  const { isVisible } = useFlow()
  const { busy, run } = useAction()
  const [error, fail] = useState('')
  const [locked, lock] = useState(false)
  const { width, fontScale } = useWindowDimensions()
  const questions = p.questions || []
  const saved = readAnswer(h, p)
  const edited = useRef(!!saved)
  const [form, update] = useState(() => {
    if (saved) return saved
    const answers: Answers = Object.fromEntries(
      questions.map((q) => [
        q.id,
        { selectedOptionIds: [], customText: q.isSecret ? undefined : q.defaultValue },
      ]),
    )
    const other = new Set(
      questions.filter((q) => !q.isSecret && q.defaultValue !== undefined).map((q) => q.id),
    )
    return { answers, other }
  })
  const { answers, other } = form
  useEffect(() => {
    if (edited.current) keepAnswer(h, p, locked ? undefined : form)
  }, [h.key, h.environmentId, h.status, h.writable, p, locked, form])
  function set(change: (previous: Answers) => Answers) {
    edited.current = true
    if (error) fail('')
    update((current) => ({ ...current, answers: change(current.answers) }))
  }
  const savedCustom = useRef(new Map<string, string>())
  const [autoFocus, requestFocus] = useState<string>()
  const scroller = useRef<React.ElementRef<typeof ScrollView>>(null)
  const offset = useRef(0)
  const restore = useRef(0)
  const moved = useRef(false)
  const [field, focusAnswer] = useState<HostInstance>()
  const [bodyHeight, measure] = useState(0)
  const [contentHeight, measureContent] = useState(0)
  useEffect(() => {
    if (!visible || !expanded) {
      focusAnswer(undefined)
      requestFocus(undefined)
      restore.current = offset.current
      return
    }
    if (error) {
      scroller.current?.scrollTo({ y: 0, animated: false })
      return
    }
    if (!field || moved.current) return
    let active = true
    const frame = requestAnimationFrame(() => {
      scroller.current?.getNativeScrollRef()?.measureInWindow((_, top, __, height) => {
        field.measureInWindow((_, y, __, fieldHeight) => {
          if (!active || moved.current || TextInput.State.currentlyFocusedInput() !== field) return
          const target = revealField(offset.current, top, height, y, fieldHeight)
          if (Math.abs(target - offset.current) > 1)
            scroller.current?.scrollTo({ y: target, animated: false })
        })
      })
    })
    return () => {
      active = false
      cancelAnimationFrame(frame)
    }
  }, [field, keyboard, bodyHeight, contentHeight, visible, expanded, error])
  const allowed = h.status === 'online' && h.writable && !locked && !busy && !stopping
  const decision = useRef<boolean | undefined>(undefined)
  const chat = h.chats[p.conversationId]
  const context = join(h.label, chat?.agent, chat?.model)
  const origin = join(p.source, p.serverId)
  const risk = p.sensitivity && join(t('敏感级别', 'Sensitivity'), p.sensitivity)
  function submit(value: Answers | boolean) {
    if (!allowed || !isVisible()) return
    if (typeof value === 'boolean') {
      const current = routesOf(mobile.snapshot()).find(
        (host) => host.key === h.key && host.environmentId === h.environmentId,
      )
      if (!currentApproval(current, p)) {
        fail(t('授权请求已改变，请重新核对。', 'This request changed. Review it again.'))
        return
      }
      decision.current = value
    }
    run(async () => {
      fail('')
      await mobile.answer(h.key, p, value)
      if (isVisible()) feedback('confirm')
      keepAnswer(h, p)
      update({ answers: {}, other: new Set() })
      savedCustom.current.clear()
      lock(true)
      complete()
    }, fail)
  }
  function reviewApproval() {
    Alert.alert(
      p.kind === 'consent'
        ? t('允许本轮继续运行？', 'Allow this turn to continue?')
        : t('允许这次工具调用？', 'Allow this tool call?'),
      [context, p.title, p.target, origin, risk, chat?.cwd, p.details].filter(Boolean).join('\n'),
      [
        { text: t('返回核对', 'Go back'), style: 'cancel' },
        { text: t('允许本次', 'Allow once'), onPress: () => submit(true) },
      ],
    )
  }
  const incomplete = questions.filter((q) => {
    const answer = answers[q.id]
    if (!q.isSecret && q.allowCustom && q.options.length && other.has(q.id) && !answer?.customText?.trim())
      return true
    return !canAnswer(q, answer)
  })
  const approval = p.kind === 'approval' ? !!p.title : h.capabilities.conditionalChatConsent === true
  const isInput = p.kind === 'input'
  const badgeColor = isInput ? c.indigo : c.warning
  const Icon = isInput ? MessageCircleQuestion : ShieldCheck
  const promptTitle = p.title && !(questions.length === 1 && questions[0].prompt === p.title)
  const label = isInput ? t('需要你回答', 'Needs your answer') : t('待你批准执行', 'Approval required')
  const Chevron = ChevronDown
  const disabled = !allowed || !!incomplete.length
  const preview = p.title || questions[0]?.prompt || label
  const narrow = width / fontScale < 300
  const pressSubmit = usePress(() => submit(answers))
  const pressHeader = usePress(toggle)
  const pressNext = usePress(next)
  if (!visible) return null

  const submitAction = (
    <Animated.View style={{ transform: [{ scale: submitSpring.scale }] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityState={{ busy, disabled }}
        accessibilityLabel={t('提交回答', 'Submit answers')}
        disabled={disabled}
        {...pressSubmit}
        onPressIn={() => {
          pressSubmit.onPressIn?.()
          if (!disabled) submitSpring.onPressIn()
        }}
        onPressOut={submitSpring.onPressOut}
        style={({ pressed }) => [card.submit, { opacity: pressed ? 0.85 : 1 }]}
      >
        <View
          style={[
            styles.row,
            card.pill,
            { backgroundColor: disabled ? c.hover : c.prominent },
          ]}
        >
          <Txt
            kind="label"
            style={{
              flexShrink: 1,
              fontWeight: '600',
              color: disabled ? c.muted : c.onProminent,
            }}
          >
            {narrow ? t('提交', 'Submit') : t('提交回答', 'Submit answer')}
          </Txt>
          {busy ? (
            <DelayedSpinner color={c.onProminent} />
          ) : (
            <ArrowUp size={16} strokeWidth={2.2} color={disabled ? c.muted : c.onProminent} />
          )}
        </View>
      </Pressable>
    </Animated.View>
  )

  return (
    <Animated.View
      style={[
        card.shell,
        {
          backgroundColor: c.card,
          borderColor: c.border,
          boxShadow: `0 4px 12px ${c.shadow}`,
          maxHeight: expanded ? requestHeight(viewport, fontScale, keyboard, touch) : undefined,
          opacity: enter,
          transform: enterTransform,
        },
      ]}
    >
      <View style={[styles.row, { paddingHorizontal: 16, gap: 6 }]}>
        <Pressable
          accessibilityRole="button"
          accessibilityState={{ expanded, disabled: busy }}
          accessibilityLabel={[label, preview !== label && preview].filter(Boolean).join(', ')}
          accessibilityHint={
            expanded ? t('收起并返回草稿', 'Collapse and return to draft') : t('展开请求', 'Expand request')
          }
          disabled={busy}
          {...pressHeader}
          style={({ pressed }) => [styles.row, card.header, { opacity: pressed ? 0.65 : 1 }]}
        >
          <Icon size={16} strokeWidth={1.85} color={badgeColor} />
          <Txt
            accessibilityLiveRegion="polite"
            kind="meta"
            numberOfLines={1}
            style={{ flex: 1, fontWeight: '600', color: badgeColor }}
          >
            {expanded || narrow ? label : preview}
          </Txt>
          <Animated.View style={chevronRotation}>
            <Chevron size={16} strokeWidth={1.75} color={c.muted} />
          </Animated.View>
        </Pressable>
        {!!next && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t(
              '第 ' + (index + 1) + ' 项，共 ' + count + ' 项。查看下一项',
              'Request ' + (index + 1) + ' of ' + count + '. Open next',
            )}
            {...pressNext}
            disabled={busy}
            style={({ pressed }) => [
              styles.row,
              {
                minWidth: touch - 4,
                minHeight: touch - 4,
                justifyContent: 'center',
                gap: 2,
                opacity: pressed ? 0.6 : 1,
              },
            ]}
          >
            <Txt kind="meta" maxFontSizeMultiplier={1.4}>
              {index + 1}/{count}
            </Txt>
            <ChevronRight size={15} strokeWidth={1.75} color={c.muted} />
          </Pressable>
        )}
        {stop?.(busy)}
      </View>
      {expanded && (
        <RevealMotion animate reduce={reduceMotion} offset={-4} duration={140}>
          <ScrollView
            ref={scroller}
            style={{ flexGrow: 0, flexShrink: 1 }}
            contentContainerStyle={card.body}
            keyboardShouldPersistTaps="handled"
            persistentScrollbar
            onLayout={(e) => measure(e.nativeEvent.layout.height)}
            onContentSizeChange={(_, height) => {
              measureContent(height)
              if (restore.current && !error) {
                scroller.current?.scrollTo({ y: restore.current, animated: false })
                restore.current = 0
              }
            }}
            onScrollBeginDrag={() => {
              moved.current = true
            }}
            onScroll={(e) => {
              offset.current = e.nativeEvent.contentOffset.y
            }}
            scrollEventThrottle={64}
          >
            {!!error && (
              <Txt accessibilityRole="alert" style={{ color: c.danger }}>
                {error}
              </Txt>
            )}
            {!isInput && (
              <View style={{ gap: 8 }}>
                {!!promptTitle && (
                  <Txt selectable style={card.prompt}>
                    {p.title}
                  </Txt>
                )}
                {(!!p.target || !!p.details || !!chat?.cwd) && (
                  <View
                    style={{
                      backgroundColor: c.surface,
                      borderRadius: 12,
                      borderCurve: 'continuous',
                      borderWidth: StyleSheet.hairlineWidth,
                      borderColor: c.border,
                      padding: 12,
                      gap: 6,
                    }}
                  >
                    {!!p.target && (
                      <Txt kind="mono" selectable style={{ fontWeight: '600', color: c.text }}>
                        {p.target}
                      </Txt>
                    )}
                    {!!p.details && (
                      <Txt kind="mono" selectable style={{ color: c.secondary }}>
                        {p.details}
                      </Txt>
                    )}
                    {!!chat?.cwd && (
                      <Txt kind="mono" selectable style={{ fontSize: 11.5, color: c.muted }}>
                        {chat.cwd}
                      </Txt>
                    )}
                  </View>
                )}
                <Txt kind="meta">
                  {join(
                    context,
                    origin && join(t('来源', 'Source'), origin),
                    risk,
                    p.kind === 'consent'
                      ? t('仅本轮生效', 'This turn only')
                      : t('仅本次调用生效', 'One call only'),
                  )}
                </Txt>
              </View>
            )}
            {isInput && !!promptTitle && (
              <Txt selectable style={card.prompt}>
                {p.title}
              </Txt>
            )}
            {isInput && !!p.target && <Txt selectable>{p.target}</Txt>}
            {isInput && !!p.details && (
              <Txt selectable kind="mono">
                {p.details}
              </Txt>
            )}
            {isInput ? (
              <>
                {questions.map((q) => {
                  const answer = answers[q.id] || {}
                  const ids = answer.selectedOptionIds || []
                  const { min, max } = choiceBounds(q)
                  const limit = max !== undefined && ids.length >= max
                  const canChooseOther = !q.isSecret && q.allowCustom && q.options.length > 0
                  const custom = other.has(q.id)
                  const showField =
                    q.isSecret ||
                    (canChooseOther
                      ? custom
                      : q.allowCustom || (!q.options.length && q.valueSchema?.type === 'string'))
                  function chooseOther(next: boolean, selectedOptionIds = q.allowMultiple ? ids : []) {
                    if (error) fail('')
                    const selected = new Set(other)
                    if (next) selected.add(q.id)
                    else {
                      if (answer.customText !== undefined) savedCustom.current.set(q.id, answer.customText)
                      selected.delete(q.id)
                      focusAnswer(undefined)
                    }
                    edited.current = true
                    requestFocus(next ? q.id : undefined)
                    update({
                      other: selected,
                      answers: {
                        ...answers,
                        [q.id]: {
                          selectedOptionIds,
                          customText: next ? savedCustom.current.get(q.id) : undefined,
                        },
                      },
                    })
                  }
                  return (
                    <View key={q.id} style={{ gap: 10 }}>
                      <Txt selectable style={card.prompt}>
                        {q.prompt}
                      </Txt>
                      {(q.allowMultiple || q.required === false || q.isSecret) && (
                        <Txt kind="meta" accessibilityLiveRegion="polite">
                          {join(
                            q.required === false && t('可跳过', 'Optional'),
                            q.allowMultiple && t('已选 ' + ids.length + ' 项', ids.length + ' selected'),
                            min !== undefined && min > 0 && t('至少 ' + min + ' 项', 'Min ' + min),
                            max !== undefined && t('最多 ' + max + ' 项', 'Max ' + max),
                            q.isSecret &&
                              t(
                                '提交给 ' + h.label + '，不存入草稿',
                                'Sent to ' + h.label + '. Not saved as a draft.',
                              ),
                          )}
                        </Txt>
                      )}
                      {!!q.options.length && (
                        <View
                          style={{
                            borderRadius: 14,
                            borderCurve: 'continuous',
                            backgroundColor: c.surface,
                            borderWidth: StyleSheet.hairlineWidth,
                            borderColor: c.border,
                            padding: 4,
                            gap: 2,
                          }}
                        >
                          {q.options.map((o, optIndex) => {
                            const on = ids.includes(o.id)
                            return (
                              <Choice
                                key={o.id}
                                divider={optIndex > 0}
                                selected={on}
                                disabled={!allowed || (!on && limit)}
                                label={o.label}
                                description={o.description}
                                multiple={q.allowMultiple}
                                onPress={() => {
                                  if (canChooseOther && !q.allowMultiple && custom) {
                                    chooseOther(false, [o.id])
                                    return
                                  }
                                  set((previous) => {
                                    const old = previous[q.id]
                                    const selected = old?.selectedOptionIds || []
                                    const remove = selected.includes(o.id)
                                    if (!remove && max !== undefined && selected.length >= max)
                                      return previous
                                    return {
                                      ...previous,
                                      [q.id]: {
                                        selectedOptionIds: remove
                                          ? selected.filter((x) => x !== o.id)
                                          : q.allowMultiple
                                            ? [...selected, o.id]
                                            : [o.id],
                                        customText: q.allowMultiple ? old?.customText : undefined,
                                      },
                                    }
                                  })
                                }}
                              />
                            )
                          })}
                          {canChooseOther && (
                            <Choice
                              divider={q.options.length > 0}
                              label={t('其他…', 'Other…')}
                              multiple={q.allowMultiple}
                              selected={custom}
                              disabled={!allowed}
                              onPress={() => chooseOther(!custom)}
                            />
                          )}
                        </View>
                      )}
                      {showField && (
                        <Field
                          accessibilityLabel={q.prompt}
                          autoFocus={autoFocus === q.id}
                          onFocus={() => {
                            requestFocus(undefined)
                            moved.current = false
                            focusAnswer(TextInput.State.currentlyFocusedInput())
                          }}
                          onBlur={() => focusAnswer(undefined)}
                          style={{
                            maxHeight: bodyHeight ? Math.max(touch, Math.min(144, bodyHeight - 8)) : 144,
                            borderRadius: 12,
                          }}
                          placeholder={
                            q.isSecret ? t('输入凭据', 'Enter credential') : t('输入你的回答…', 'Type your answer…')
                          }
                          multiline={!q.isSecret}
                          secureTextEntry={q.isSecret}
                          autoCapitalize="none"
                          autoComplete="off"
                          autoCorrect={!q.isSecret}
                          importantForAutofill="no"
                          editable={allowed}
                          value={answer.customText || ''}
                          onChangeText={(customText) => {
                            moved.current = false
                            set((previous) => ({
                              ...previous,
                              [q.id]: {
                                customText,
                                selectedOptionIds: q.allowMultiple ? previous[q.id]?.selectedOptionIds : [],
                              },
                            }))
                          }}
                        />
                      )}
                    </View>
                  )
                })}
                {!questions.length && (
                  <Txt>{t('连接后获取完整问题。', 'Reconnect to load the full question.')}</Txt>
                )}
              </>
            ) : (
              !approval && (
                <Txt>
                  {p.kind === 'consent' && h.full
                    ? t('按轮次授权需要更新电脑端。', 'Update the Host for turn-specific consent.')
                    : t(
                        '无法核验此请求，请在电脑上处理。',
                        'Cannot verify this request. Review it on the computer.',
                      )}
                </Txt>
              )
            )}
          </ScrollView>
          {(locked || (isInput ? !!questions.length : approval)) && (
            <View style={[styles.row, card.actions, { borderColor: c.border }]}>
              {locked ? (
                <>
                  <Check size={17} strokeWidth={2} color={c.success} />
                  <Txt accessibilityLiveRegion="polite" style={{ flex: 1 }}>
                    {t('已提交，等待电脑确认', 'Submitted. Awaiting confirmation.')}
                  </Txt>
                </>
              ) : isInput ? (
                <>
                  {questions.length > 1 && (
                    <Txt kind="meta" accessibilityLiveRegion="polite" style={{ flex: 1 }}>
                      {incomplete.length
                        ? t('还需 ' + incomplete.length + ' 题', incomplete.length + ' left')
                        : t('已就绪', 'Ready')}
                    </Txt>
                  )}
                  {submitAction}
                </>
              ) : (
                <View style={[styles.row, { flex: 1, gap: 8 }]}>
                  <View style={{ flex: 1 }}>
                    <Button
                      variant="danger"
                      disabled={!allowed}
                      busy={busy && decision.current === false}
                      label={t('拒绝', 'Deny')}
                      onPress={() => submit(false)}
                    />
                  </View>
                  <View style={{ flex: 1.35 }}>
                    <Button
                      disabled={!allowed}
                      busy={busy && decision.current === true}
                      label={narrow ? t('允许', 'Allow') : t('核对并允许', 'Review & allow')}
                      onPress={reviewApproval}
                    />
                  </View>
                </View>
              )}
            </View>
          )}
        </RevealMotion>
      )}
    </Animated.View>
  )
})
