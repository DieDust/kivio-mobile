import { routesOf } from '../core/devices'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import {
  Alert,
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
  ChevronUp,
  MessageCircleQuestion,
  ShieldCheck,
} from 'lucide-react-native'
import { mobile, type Answers, type Host, type Pending } from '../core'
import { Button, DelayedSpinner, Field, Txt, styles, touch, useKit, usePress } from './kit'
import { canAnswer } from './routes'
import { choiceBounds, currentApproval } from './answerHints'
import { keepAnswer, readAnswer } from './answerMemory'
import { requestHeight, revealField } from './conversationLayout'
import { join, useAction, useFlow } from './flow'

const card = StyleSheet.create({
  shell: { borderRadius: 20, marginHorizontal: 12, marginVertical: 6 },
  header: { minHeight: touch, flex: 1, paddingVertical: 6, gap: 7 },
  prompt: { fontSize: 16, lineHeight: 24, fontWeight: '600' },
  body: { gap: 16, paddingBottom: 8, paddingHorizontal: 16 },
  actions: {
    borderTopWidth: StyleSheet.hairlineWidth,
    justifyContent: 'flex-end',
    paddingHorizontal: 12,
    paddingVertical: 6,
  },
  option: {
    minHeight: touch,
    marginHorizontal: -6,
    paddingHorizontal: 6,
    paddingVertical: 8,
    gap: 12,
    borderRadius: 12,
  },
  mark: { width: 19, height: 19, borderWidth: 1.5 },
  submit: { justifyContent: 'center', minHeight: touch, maxWidth: '100%' },
  pill: { borderRadius: 24, paddingHorizontal: 16, paddingVertical: 9, gap: 6 },
})

function Choice({
  label,
  description,
  multiple,
  selected,
  disabled,
  onPress,
}: {
  label: string
  description?: string | null
  multiple: boolean
  selected: boolean
  disabled: boolean
  onPress: () => void
}) {
  const { c, feedback } = useKit()
  const press = usePress(() => {
    feedback('select')
    onPress()
  })
  const tint = disabled ? c.muted : c.accent
  return (
    <Pressable
      accessibilityRole={multiple ? 'checkbox' : 'radio'}
      accessibilityLabel={[label, description].filter(Boolean).join(', ')}
      accessibilityState={{ checked: selected, disabled }}
      disabled={disabled}
      {...press}
      style={({ pressed }) => [
        styles.row,
        card.option,
        { backgroundColor: pressed ? c.hover : selected ? c.soft : undefined },
      ]}
    >
      <View
        style={[
          styles.centered,
          card.mark,
          {
            borderRadius: multiple ? 5 : 10,
            borderColor: selected ? tint : c.strong,
            backgroundColor: selected ? tint : undefined,
          },
        ]}
      >
        {selected &&
          (multiple ? (
            <Check size={14} strokeWidth={3} color={c.onAccent} />
          ) : (
            <View style={{ width: 8, height: 8, borderRadius: 4, backgroundColor: c.onAccent }} />
          ))}
      </View>
      <View style={{ flex: 1, gap: 3 }}>
        <Txt style={{ color: disabled ? c.muted : c.text, fontWeight: selected ? '600' : '400' }}>
          {label}
        </Txt>
        {!!description && <Txt kind="meta">{description}</Txt>}
      </View>
    </Pressable>
  )
}

export function Question({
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
  const { t, c, feedback } = useKit()
  const { isVisible } = useFlow()
  const { busy, run } = useAction()
  const [error, fail] = useState(''),
    [locked, lock] = useState(false)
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
  // Keep unselected text only in this request, outside the answer sent to the host.
  const savedCustom = useRef(new Map<string, string>())
  const [autoFocus, requestFocus] = useState<string>()
  const scroller = useRef<React.ElementRef<typeof ScrollView>>(null)
  const offset = useRef(0)
  const restore = useRef(0)
  const moved = useRef(false)
  const [field, focusAnswer] = useState<HostInstance>()
  const [bodyHeight, measure] = useState(0)
  const [contentHeight, measureContent] = useState(0)
  // Only move the question scroll view. A keyboard resize must never move
  // the history bookmark or pull the user back after they drag to reread.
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
  const risk = p.sensitivity && join(t('电脑标注的敏感级别', 'Host sensitivity'), p.sensitivity)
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
  const Icon = p.kind === 'input' ? MessageCircleQuestion : ShieldCheck
  const promptTitle = p.title && !(questions.length === 1 && questions[0].prompt === p.title)
  const label = p.kind === 'input' ? t('需要回答', 'Your answer') : t('授权请求', 'Approval')
  const Chevron = expanded ? ChevronDown : ChevronUp
  const disabled = !allowed || !!incomplete.length
  const preview = p.title || questions[0]?.prompt || label
  const narrow = width / fontScale < 300
  const pressSubmit = usePress(() => submit(answers))
  const pressHeader = usePress(toggle)
  const pressNext = usePress(next)
  if (!visible) return null
  const submitAction = (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ busy, disabled }}
      accessibilityLabel={t('提交回答', 'Submit answers')}
      disabled={disabled}
      {...pressSubmit}
      style={({ pressed }) => [card.submit, { opacity: pressed ? 0.75 : 1 }]}
    >
      <View style={[styles.row, card.pill, { backgroundColor: disabled ? c.soft : c.accent }]}>
        <Txt kind="label" style={{ flexShrink: 1, color: disabled ? c.muted : c.onAccent }}>
          {narrow ? t('提交', 'Submit') : t('提交回答', 'Submit answers')}
        </Txt>
        {busy ? (
          <DelayedSpinner color={c.accent} />
        ) : (
          <ArrowUp size={17} strokeWidth={2.3} color={disabled ? c.muted : c.onAccent} />
        )}
      </View>
    </Pressable>
  )
  return (
    <View
      style={[
        card.shell,
        {
          backgroundColor: c.surface,
          maxHeight: expanded ? requestHeight(viewport, fontScale, keyboard, touch) : undefined,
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
          <Icon size={17} strokeWidth={1.8} color={c.accent} />
          <Txt
            accessibilityLiveRegion="polite"
            kind="meta"
            numberOfLines={1}
            style={{ flexShrink: 1, fontWeight: '600', color: c.accent }}
          >
            {expanded || narrow ? label : preview}
          </Txt>
          <Chevron size={17} color={c.muted} />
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
                minWidth: touch,
                minHeight: touch,
                justifyContent: 'center',
                gap: 2,
                opacity: pressed ? 0.6 : 1,
              },
            ]}
          >
            <Txt kind="meta" maxFontSizeMultiplier={1.4}>
              {index + 1}/{count}
            </Txt>
            <ChevronRight size={16} color={c.muted} />
          </Pressable>
        )}
        {stop?.(busy)}
      </View>
      {expanded && (
        <>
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
            scrollEventThrottle={16}
          >
            {!!error && (
              <Txt accessibilityRole="alert" style={{ color: c.danger }}>
                {error}
              </Txt>
            )}
            {p.kind !== 'input' && (
              <View style={{ gap: 4 }}>
                <Txt kind="label" selectable>
                  {context}
                </Txt>
                {!!origin && (
                  <Txt kind="meta" selectable>
                    {join(t('工具来源', 'Tool source'), origin)}
                  </Txt>
                )}
                {!!risk && (
                  <Txt kind="meta" selectable>
                    {risk}
                  </Txt>
                )}
                <Txt kind="meta">
                  {p.kind === 'consent'
                    ? t('授权范围为当前轮次。', 'Applies to this turn only.')
                    : t(
                        '仅授权本次工具调用。参数预览可能已截断。',
                        'One tool call only. The argument preview may be truncated.',
                      )}
                </Txt>
                {!!chat?.cwd && (
                  <Txt kind="mono" selectable>
                    {chat.cwd}
                  </Txt>
                )}
              </View>
            )}
            {!!promptTitle && (
              <Txt selectable style={card.prompt}>
                {p.title}
              </Txt>
            )}
            {!!p.target && <Txt selectable>{p.target}</Txt>}
            {!!p.details && (
              <Txt selectable kind="mono">
                {p.details}
              </Txt>
            )}
            {p.kind === 'input' ? (
              <>
                {questions.map((q) => {
                  const answer = answers[q.id] || {},
                    ids = answer.selectedOptionIds || []
                  const { min, max } = choiceBounds(q)
                  const limit = max !== undefined && ids.length >= max
                  const canChooseOther = !q.isSecret && q.allowCustom && q.options.length > 0
                  const compactOptions =
                    width >= 360 &&
                    fontScale <= 1.12 &&
                    q.options.length === 2 &&
                    q.options.every((o) => !o.description && o.label.length <= 9)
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
                    <View key={q.id} style={{ gap: 8 }}>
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
                        <View>
                          <View style={compactOptions ? { flexDirection: 'row', gap: 14 } : undefined}>
                            {q.options.map((o) => {
                              const on = ids.includes(o.id)
                              return (
                                <View key={o.id} style={compactOptions ? { flex: 1 } : undefined}>
                                  <Choice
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
                                </View>
                              )
                            })}
                          </View>
                          {canChooseOther && (
                            <Choice
                              label={t('其他', 'Other')}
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
                            borderRadius: 14,
                          }}
                          placeholder={
                            q.isSecret ? t('输入凭据', 'Enter credential') : t('自己输入', 'Your answer')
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
          {(locked || (p.kind === 'input' ? !!questions.length : approval)) && (
            <View style={[styles.row, card.actions, { borderColor: c.border }]}>
              {locked ? (
                <>
                  <Check size={18} color={c.success} />
                  <Txt accessibilityLiveRegion="polite" style={{ flex: 1 }}>
                    {t('已提交，等待电脑确认', 'Submitted. Awaiting confirmation.')}
                  </Txt>
                </>
              ) : p.kind === 'input' ? (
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
                <>
                  <Button
                    variant="danger"
                    disabled={!allowed}
                    busy={busy && decision.current === false}
                    label={t('拒绝', 'Deny')}
                    onPress={() => submit(false)}
                  />
                  <Button
                    disabled={!allowed}
                    busy={busy && decision.current === true}
                    label={narrow ? t('复核', 'Review') : t('核对授权', 'Review approval')}
                    onPress={reviewApproval}
                  />
                </>
              )}
            </View>
          )}
        </>
      )}
    </View>
  )
}
