import { useImperativeHandle, useMemo, useRef, useState, type ElementRef, type Ref } from 'react'
import { Keyboard, ScrollView, StyleSheet, Text, useWindowDimensions, View } from 'react-native'
import { ChevronRight, CircleCheck, Crosshair, ListChecks, MessagesSquare, SearchX } from 'lucide-react-native'
import type { PhoneBot } from '../../modules/kivio-agent'
import {
  matchingTemplates, phoneTemplates, templateCategories, templateDraft, templateSplit,
  type BotCategory, type BotTemplate,
} from '../core/botTemplates'
import { LivingBot } from './botMotion'
import { Button, SearchBar, useKit } from './kit'
import { row, useColors } from './phoneKit'
import { RevealMotion } from './gestures'
import { MotionPress as Pressable } from './phoneMotion'
import { corners } from './corners'

export type TemplateSelection = {
  query: string
  category: 'all' | BotCategory
  id?: string
  position?: number
}

export function TemplateEntry({ open }: { open: () => void }) {
  const { t, zh } = useKit()
  const c = useColors()
  const entries = phoneTemplates(zh)
  return (
    <Pressable accessibilityRole="button" onPress={open} style={({ pressed }) => [
      row, { gap: 12, padding: 14, backgroundColor: pressed ? c.active : c.surface, borderRadius: corners.card },
    ]}>
      <View style={row}>
        {[0, 4, 7].map((index, i) => (
          <View key={index} style={{
            padding: 2, backgroundColor: c.surface, borderRadius: corners.pill, marginLeft: i ? -10 : 0,
          }}>
            <LivingBot staticFace size={28} mascot={entries[index].mascot} />
          </View>
        ))}
      </View>
      <View style={{ flex: 1, gap: 3 }}>
        <Text style={{ color: c.text, fontSize: 16, fontWeight: '600' }}>{t('从模板创建', 'Create from template')}</Text>
        <Text style={{ color: c.sub, fontSize: 13 }}>{t('助理、代码审查、数据分析等', 'Assistants, reviewers, analysts')}</Text>
      </View>
      <ChevronRight color={c.sub} size={18} />
    </Pressable>
  )
}

function Preview({ item, choose }: { item: BotTemplate; choose: (draft: PhoneBot) => void }) {
  const { zh, t, reduceMotion } = useKit()
  const c = useColors()
  const facts = [
    [Crosshair, t('关注范围', 'Scope'), item.scope],
    [ListChecks, t('执行方式', 'Workflow'), item.method],
    [CircleCheck, t('交付形式', 'Result'), item.output],
  ] as const
  return (
    <View style={{ flex: 1, minWidth: 0 }}>
      <ScrollView key={item.id} keyboardShouldPersistTaps="handled" contentContainerStyle={{ paddingHorizontal: 20, paddingTop: 14, paddingBottom: 16 }}>
        <RevealMotion reduce={reduceMotion} offset={6} duration={170}>
          <View style={[row, { gap: 14 }]}>
            <LivingBot size={58} key={item.mascot} mascot={item.mascot} interactive />
            <View style={{ gap: 5, flex: 1 }}>
              <Text accessibilityRole="header" style={{ fontWeight: '700', color: c.text, fontSize: 21 }}>{item.name}</Text>
              <Text style={{ color: c.sub, fontSize: 14 }}>{item.section}</Text>
            </View>
          </View>
          <Text style={{ color: c.text, fontSize: 16, lineHeight: 24, marginTop: 18, marginBottom: 14 }}>{item.summary}</Text>
          {facts.map(([Mark, title, text]) => (
            <View key={title} style={{ borderTopWidth: StyleSheet.hairlineWidth, borderColor: c.line, paddingVertical: 13, gap: 6 }}>
              <View style={[row, { gap: 7 }]}>
                <Mark size={16} color={c.sub} />
                <Text style={{ color: c.sub, fontWeight: '500', fontSize: 13 }}>{title}</Text>
              </View>
              <Text style={{ color: c.text, fontSize: 15, lineHeight: 22 }}>{text}</Text>
            </View>
          ))}
          <View style={{ marginTop: 6, padding: 15, borderRadius: corners.card, gap: 9, backgroundColor: c.surface }}>
            <View style={[row, { gap: 7 }]}>
              <LivingBot staticFace size={21} mascot={item.mascot} />
              <Text style={{ color: c.sub, fontSize: 13, fontWeight: '500' }}>{t('汇报示例', 'Example update')}</Text>
            </View>
            <Text style={{ color: c.text, fontSize: 15, lineHeight: 22 }}>{item.example}</Text>
          </View>
          <View style={{ paddingTop: 18, gap: 7 }}>
            <View style={[row, { gap: 7 }]}>
              <MessagesSquare size={16} color={c.sub} />
              <Text style={{ color: c.sub, fontSize: 13 }}>{t('首次交流示例', 'Example first question')}</Text>
            </View>
            <Text style={{ fontSize: 15, color: c.text, lineHeight: 22 }}>{item.first}</Text>
          </View>
        </RevealMotion>
      </ScrollView>
      <View style={{ paddingHorizontal: 18, paddingTop: 10, paddingBottom: 14, borderTopWidth: StyleSheet.hairlineWidth, borderColor: c.line }}>
        <Button label={t('使用此模板', 'Use template')} onPress={() => choose(templateDraft(item, zh))} />
      </View>
    </View>
  )
}

export function TemplateLibrary({
  selection, change, choose, back,
}: {
  selection: TemplateSelection
  change: (value: TemplateSelection) => void
  choose: (draft: PhoneBot) => void
  back: Ref<() => boolean>
}) {
  const { zh, t, reduceMotion } = useKit()
  const c = useColors()
  const { fontScale } = useWindowDimensions()
  const [pane, measure] = useState({ width: 0, height: 0 })
  const split = templateSplit(pane.width, pane.height, fontScale)
  const list = useRef<ElementRef<typeof ScrollView>>(null)
  const scroll = useRef(selection.position ?? 0)
  const { query, category, id } = selection
  const items = useMemo(() => matchingTemplates(zh, category, query), [zh, category, query])
  const selected = items.find((item) => item.id === id) ?? (split ? items[0] : undefined)
  const compact = pane.height > 0 && pane.height < 430 * fontScale
  function filter(by: BotCategory | 'all', value: string) {
    scroll.current = 0
    list.current?.scrollTo({ y: 0, animated: false })
    change({ category: by, query: value })
  }
  useImperativeHandle(back, () => () => {
    if (!split && selected) {
      change({ ...selection, id: undefined })
      return true
    }
    if (query) {
      filter(category, '')
      return true
    }
    return false
  })
  const sections = [
    ['all', t('全部', 'All')], ['daily', t('日常', 'Daily')], ['coding', t('研发', 'Dev')],
    ['content', t('内容', 'Data')], ['mobile', t('手机', 'Mobile')],
  ] as const
  const controls = (
    <View style={{ paddingTop: 10, gap: 8 }}>
      {!compact && (
        <View style={[row, { justifyContent: 'space-between', gap: 8, marginBottom: 4 }]}>
          <Text accessibilityRole="header" style={{ flex: 1, color: c.text, fontWeight: '600', fontSize: 18 }}>
            {t('选择数字员工模板', 'Choose a Bot template')}
          </Text>
          <Text accessibilityLiveRegion="polite" style={{ color: c.sub, fontSize: 14 }}>{t(items.length + ' 款', String(items.length))}</Text>
        </View>
      )}
      <SearchBar noMargin placeholder={t('搜索模板', 'Search templates')} value={query} onChange={v => filter(category, v)} />
      <View style={[row, { flexWrap: 'wrap', columnGap: 3, marginBottom: 7 }]}>
        {sections.map(([key, name]) => (
          <Pressable key={key} accessibilityRole="tab" accessibilityState={{ selected: category === key }}
            accessibilityLabel={key === 'all' ? name : templateCategories[key][zh ? 0 : 1]}
            onPress={() => { Keyboard.dismiss(); filter(key, query) }}
            style={({ pressed }) => ({
              flexGrow: 1, minHeight: 40, justifyContent: 'center', alignItems: 'center',
              paddingHorizontal: 6, borderRadius: corners.field,
              backgroundColor: pressed ? c.active : category === key ? c.tint : 'transparent',
            })}>
            <Text style={{ color: category === key ? c.blue : c.sub, fontSize: 14, fontWeight: category === key ? '600' : '400' }}>
              {name}
            </Text>
          </Pressable>
        ))}
      </View>
    </View>
  )
  return (
    <View style={{ flex: 1, flexDirection: 'row' }} onLayout={({ nativeEvent: { layout } }) => {
      const { width, height } = layout
      measure(prev => prev.width === width && prev.height === height ? prev : { width, height })
    }}>
      {(split || !selected) && (
        <View style={split ? { width: Math.min(420, Math.max(314, pane.width * 0.41)), borderRightWidth: StyleSheet.hairlineWidth, borderColor: c.line } : { flex: 1 }}>
          {!compact && <View style={{ paddingHorizontal: 16 }}>{controls}</View>}
          <ScrollView ref={list} keyboardShouldPersistTaps="handled" keyboardDismissMode="on-drag"
            contentOffset={{ x: 0, y: selection.position ?? 0 }}
            onScroll={(event) => { scroll.current = Math.max(0, event.nativeEvent.contentOffset.y) }}
            scrollEventThrottle={64}
            contentContainerStyle={{ paddingHorizontal: 16, paddingBottom: 20, gap: 6 }}>
            {compact && controls}
            {!items.length && (
              <View style={{ gap: 12, alignItems: 'center', padding: 18 }}>
                <SearchX size={29} color={c.sub} />
                <Text style={{ color: c.sub, textAlign: 'center' }}>{t('没有符合条件的模板', 'No matching templates')}</Text>
                <Button variant="secondary" label={t('查看全部', 'Show all')} onPress={() => filter('all', '')} />
              </View>
            )}
            {items.map(item => {
              const active = item.id === selected?.id
              return (
                <Pressable key={item.id} accessibilityRole="button"
                  accessibilityLabel={item.name + ' · ' + item.summary}
                  accessibilityState={{ selected: active }}
                  onPress={() => {
                    Keyboard.dismiss()
                    change({ ...selection, id: item.id, position: scroll.current })
                  }}
                  style={({ pressed }) => [
                    row, { backgroundColor: pressed ? c.active : active ? c.tint : c.surface, paddingHorizontal: 13, gap: 12, paddingVertical: 13, borderRadius: corners.card },
                  ]}>
                  <LivingBot staticFace size={38} mascot={item.mascot} />
                  <View style={{ gap: 4, flex: 1 }}>
                    <Text style={{ color: active ? c.blue : c.text, fontWeight: '600', fontSize: 16 }}>{item.name}</Text>
                    <Text style={{ color: c.sub, fontSize: 13, lineHeight: 18 }} numberOfLines={2}>{item.summary}</Text>
                  </View>
                  {!split && <ChevronRight color={c.sub} size={17} />}
                </Pressable>
              )
            })}
          </ScrollView>
        </View>
      )}
      {selected && <Preview item={selected} choose={choose} />}
      {split && !selected && (
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center', gap: 12 }}>
          <LivingBot size={56} staticFace mascot="seahorse" />
          <Text style={{ color: c.sub }}>{t('换个关键词试试', 'Try another search')}</Text>
        </View>
      )}
    </View>
  )
}
