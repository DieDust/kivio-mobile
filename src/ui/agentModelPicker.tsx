import { corners } from './corners'
import { useDeferredValue, useMemo, useState, useEffect, useRef, type ReactNode } from 'react'
import { Animated, Easing, Keyboard, StyleSheet, View } from 'react-native'
import { ArrowLeft, Check, ChevronDown, ChevronRight, LockKeyhole, Settings2, X } from 'lucide-react-native'
import type { Agent } from '../core'
import { matchesTerms, searchTerms } from './filters'
import { FocusablePressable as Pressable } from './gestures'
import { Button, SearchBar, Txt, useKit } from './kit'
import { pluralEn } from './motion'
import { AgentBrandIcon, ModelBrandIcon } from './brandIcons'
import { agentTap, catalogThumb, orderedAgents } from './agentChoice'
import {
  detectModelBrand,
  groupModelsByProvider,
  isCatalogModel,
  modelBrandLabel,
  modelTags,
  type ModelLike,
} from './modelMeta'

export function CatalogPanel({ up, children }: { up: boolean; children: ReactNode }) {
  const { reduceMotion } = useKit()
  const [motion] = useState(() => new Animated.Value(reduceMotion ? 1 : 0))
  useEffect(() => {
    if (reduceMotion) {
      motion.setValue(1)
      return
    }
    const animation = Animated.timing(motion, {
      toValue: 1,
      duration: 186,
      easing: Easing.out(Easing.cubic),
      useNativeDriver: true,
      isInteraction: false,
    })
    animation.start()
    return () => animation.stop()
  }, [motion, reduceMotion])
  return (
    <Animated.View
      style={{
        flexShrink: 1,
        opacity: motion.interpolate({ inputRange: [0, 1], outputRange: [0.5, 1] }),
        transform: [{ translateY: motion.interpolate({ inputRange: [0, 1], outputRange: [up ? 7 : -7, 0] }) }],
      }}
    >
      {children}
    </Animated.View>
  )
}

/** Keep the context switch and search in reach while the catalog scrolls.
 * A short window or a containing sheet can instead scroll the entire panel. */
function Rows({ contained, side, children }: { contained: boolean; side: boolean; children: ReactNode }) {
  if (!contained) return <>{children}</>
  return <CatalogRows side={side}>{children}</CatalogRows>
}

/** The indicator belongs to the scrolling rows, never the heading or the
 * search field. Native offset tracking doesn't re-render the catalog. */
function CatalogRows({ side, children }: { side: boolean; children: ReactNode }) {
  const { c, reduceMotion } = useKit()
  const [height, viewport] = useState(0)
  const [content, measure] = useState(0)
  const [opacity] = useState(() => new Animated.Value(0))
  const [offset] = useState(() => new Animated.Value(0))
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  const thumb = catalogThumb(height, content)
  const motion = useMemo(
    () => Animated.event([{ nativeEvent: { contentOffset: { y: offset } } }], { useNativeDriver: true }),
    [offset],
  )
  const show = () => {
    clearTimeout(timer.current)
    opacity.setValue(1)
  }
  const hide = () => {
    clearTimeout(timer.current)
    // Let momentum take over without a blink when the finger lifts.
    timer.current = setTimeout(() => {
      if (reduceMotion) opacity.setValue(0)
      else
        Animated.timing(opacity, {
          toValue: 0,
          duration: 168,
          useNativeDriver: true,
          isInteraction: false,
        }).start()
    }, 110)
  }
  useEffect(
    () => () => {
      clearTimeout(timer.current)
      opacity.stopAnimation()
    },
    [opacity],
  )
  return (
    <View style={[ui.flex, side && { flex: 1 }]}>
      <Animated.ScrollView
        style={ui.flex}
        showsVerticalScrollIndicator={false}
        showsHorizontalScrollIndicator={false}
        onLayout={(event) => viewport(event.nativeEvent.layout.height)}
        onContentSizeChange={(_, h) => measure(h)}
        keyboardShouldPersistTaps="handled"
        onScrollBeginDrag={show}
        onMomentumScrollBegin={show}
        onScrollEndDrag={hide}
        onMomentumScrollEnd={hide}
        scrollEventThrottle={16}
        onScroll={motion}
        contentContainerStyle={{ paddingBottom: 6 }}
      >
        {children}
      </Animated.ScrollView>
      {thumb && (
        <Animated.View
          pointerEvents="none"
          style={{
            position: 'absolute',
            end: 4,
            top: thumb.top,
            width: 2.5,
            height: thumb.height,
            borderRadius: corners.pill,
            backgroundColor: c.secondary,
            opacity: Animated.multiply(opacity, 0.46),
            transform: [
              {
                translateY: offset.interpolate({
                  inputRange: [0, thumb.range],
                  outputRange: [0, thumb.travel],
                  extrapolate: 'clamp',
                }),
              },
            ],
          }}
        />
      )}
    </View>
  )
}

function PickMark({ on }: { on: boolean }) {
  const { c } = useKit()
  return on ? <Check size={17} color={c.accent} strokeWidth={2.35} /> : null
}

export function AgentHeading({
  current,
  list,
  locked,
  toggle,
  pending,
}: {
  current?: Agent
  list: boolean
  locked: boolean
  toggle: () => void
  pending: boolean
}) {
  const { c, t, feedback } = useKit()
  const enabled = list || !locked
  const title = list ? t('切换 Agent', 'Switch agent') : current?.name || t('选择 Agent', 'Choose an agent')
  return (
    <Pressable
      accessibilityRole={enabled ? 'button' : 'header'}
      accessibilityLabel={
        list
          ? t('返回模型列表', 'Back to models')
          : title + (enabled ? t('，切换 Agent', ', switch agent') : '')
      }
      accessibilityState={{ expanded: list }}
      disabled={!enabled}
      onPress={() => {
        feedback('select')
        toggle()
      }}
      style={({ pressed }) => [ui.heading, { backgroundColor: pressed ? c.hover : c.surface }]}
    >
      {list ? (
        <ArrowLeft size={19} color={c.text} />
      ) : (
        current && <AgentBrandIcon id={current.id} name={current.name} size={22} />
      )}
      <Txt numberOfLines={1} ellipsizeMode="middle" kind="label" style={[ui.headingText, { color: c.text }]}>
        {title}
      </Txt>
      {!list &&
        (locked ? (
          <LockKeyhole color={c.muted} size={15} />
        ) : (
          <>
            <Txt kind="meta" numberOfLines={1} style={{ color: c.secondary, fontSize: 12, maxWidth: '37%' }}>
              {pending ? t('选择模型', 'Pick a model') : t('切换', 'Switch')}
            </Txt>
            <ChevronDown color={c.secondary} size={15} />
          </>
        ))}
    </Pressable>
  )
}

export type CatalogPane = {
  header: ReactNode
  footer?: ReactNode
  height: number
  close: () => void
  column?: 'agents' | 'models'
  focus?: () => void
  preview?: string
}

function Filters({ pane, side, children }: { pane?: CatalogPane; side: boolean; children: ReactNode }) {
  const { c, t } = useKit()
  if (pane?.column) {
    return (
      <View style={[
        ui.closeLine,
        { paddingRight: 9, paddingTop: 5 },
        side && { width: '39%', maxWidth: 356, alignSelf: 'center', paddingLeft: 9 },
      ]}>
        {side && (
          <Pressable accessibilityRole="button" accessibilityLabel={t('收起键盘','Hide keyboard')}
            onPress={Keyboard.dismiss} style={ui.close}>
            <ArrowLeft size={19} color={c.text} />
          </Pressable>
        )}
        <View style={{flex:1, minWidth:0}}>{children}</View>
        {!side && pane.column === 'models' && (
          <Pressable accessibilityRole="button" accessibilityLabel={t('关闭','Close')} onPress={pane.close}
            style={({pressed})=>[ui.close, {backgroundColor:pressed?c.hover:c.surface}]}>
            <X size={18} color={c.secondary}/>
          </Pressable>
        )}
      </View>
    )
  }
  const short = pane && pane.height < 154
  return (
    <View
      style={[
        side && ui.sideSearch,
        pane && {
          width: '40%',
          maxWidth: 368,
          alignSelf: 'stretch',
          paddingHorizontal: 10,
          borderRightWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
          backgroundColor: c.card,
          justifyContent: short ? 'center' : 'flex-start',
        },
      ]}
    >
      {!!pane && !short && (
        <View style={[ui.closeLine, { paddingTop: 5 }]}>
          <View style={{ flex: 1, minWidth: 0 }}>{pane.header}</View>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('关闭', 'Close')}
            onPress={pane.close}
            style={({ pressed }) => [ui.close, { backgroundColor: pressed ? c.hover : c.surface }]}
          >
            <X size={18} color={c.secondary} />
          </Pressable>
        </View>
      )}
      <View style={short ? ui.closeLine : undefined}>
        {!!short && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('收起键盘', 'Hide keyboard')}
            onPress={() => Keyboard.dismiss()}
            style={ui.close}
          >
            <ArrowLeft size={19} color={c.text} />
          </Pressable>
        )}
        <View style={[short && { flex: 1, minWidth: 0 }]}>{children}</View>
      </View>
      {!!pane && !short && pane.footer && (
        <View style={{ flex: 1, justifyContent: 'flex-end' }}>{pane.footer}</View>
      )}
    </View>
  )
}

export function AgentList({
  agents,
  originalId,
  disabled,
  locked,
  onSelect,
  pane,
  side = false,
  contained,
}: {
  agents: Agent[]
  originalId?: string
  disabled: boolean
  locked: boolean
  onSelect: (agent: Agent) => void
  pane?: CatalogPane
  side?: boolean
  contained: boolean
}) {
  const { c, t, feedback } = useKit()
  const [search, edit] = useState('')
  const [expanded, expand] = useState(false)
  const rows = useMemo(() => {
    const terms = searchTerms(search)
    return orderedAgents(agents, originalId).filter((a) => !terms.length || matchesTerms(terms, a.id, a.name))
  }, [search, agents, originalId])
  const active = rows.filter((a) => a.id === originalId || !a.unavailable)
  const hidden = rows.length - active.length
  const collapse = hidden > 0 && !!active.length && !search.trim()
  return (
    <View style={[ui.flex, side && ui.side, pane && { height: pane.height }, pane?.column && { flex: 1 }]}>
      <Filters side={side} pane={pane}>
        {(!!pane?.column || agents.length > 8 || !!search) && (
          <View style={[ui.search, side && { paddingHorizontal: pane ? 6 : 0 }]}>
            <SearchBar noMargin onFocus={pane?.focus} placeholder={t('搜索 Agent', 'Search agents')} value={search} onChange={edit} />
          </View>
        )}
      </Filters>
      <Rows contained={contained} side={side} key={search}>
        {(collapse && !expanded ? active : rows).map((a) => {
          const action = agentTap(a, originalId, locked, disabled)
          const off = action === 'disabled'
          const active = a.id === originalId
          const showing = pane?.preview ? pane.preview === a.id : active
          const subtitle =
            (a.unavailable === '已停用'
              ? t('已停用', 'Disabled')
              : a.unavailable
                ? t('电脑未找到此 CLI', 'CLI not installed on this computer')
                : '') ||
            (locked && !active
              ? t('已锁定', 'Locked')
              : a.id === 'builtin'
                ? t('内置工具与任务', 'Built-in tools')
                : a.id === 'chat'
                  ? t('轻量对话', 'Quick chat')
                  : a.models.length === 1
                    ? a.models[0].name
                    : a.models.length
                      ? t(`${a.models.length} 个模型`, pluralEn(a.models.length, 'model'))
                      : t('电脑默认配置', 'Computer default'))
          return (
            <Pressable
              key={a.id}
              accessibilityRole="button"
              accessibilityState={{ selected: showing, disabled: off }}
              disabled={off}
              onPress={() => {
                feedback('select')
                onSelect(a)
              }}
              style={({ pressed }) => [
                ui.row,
                {
                  opacity: off ? 0.6 : 1,
                  backgroundColor: pressed ? c.hover : showing ? c.soft : 'transparent',
                },
              ]}
            >
              <AgentBrandIcon id={a.id} name={a.name} size={24} />
              <View style={{ flex: 1, gap: 2 }}>
                <Txt kind="label" numberOfLines={2} style={[ui.name, { color: showing ? c.accent : c.text }]}>
                  {a.name}
                </Txt>
                <Txt kind="meta" numberOfLines={2} style={ui.sub}>
                  {subtitle}
                </Txt>
              </View>
              {action === 'models' && (!pane?.column || showing) ? <ChevronRight size={16} color={c.muted} /> : <PickMark on={active} />}
            </Pressable>
          )
        })}
        {collapse && (
          <Pressable
            accessibilityRole="button"
            accessibilityState={{ expanded }}
            onPress={() => {
              feedback('select')
              expand(!expanded)
            }}
            style={({ pressed }) => [ui.row, { backgroundColor: pressed ? c.hover : undefined }]}
          >
            <Txt kind="meta" style={[ui.sub, { flex: 1 }]}>
              {expanded
                ? t('收起不可用的 Agent', 'Hide unavailable agents')
                : t(`不可用的 Agent · ${hidden}`, `Unavailable agents · ${hidden}`)}
            </Txt>
            <ChevronDown
              size={15}
              style={{ transform: [{ rotate: expanded ? '180deg' : '0deg' }] }}
              color={c.muted}
            />
          </Pressable>
        )}
        {!rows.length && (
          <Txt kind="meta" style={ui.noMatch}>
            {t('没有匹配的 Agent', 'No matching agents')}
          </Txt>
        )}
      </Rows>
    </View>
  )
}

export function ModelGroupList<T extends ModelLike>({
  models,
  selected,
  disabled,
  agentName,
  contained = false,
  pane,
  side = false,
  onSelect,
}: {
  models: T[]
  selected?: T
  disabled?: boolean
  agentName?: string
  contained?: boolean
  pane?: CatalogPane
  side?: boolean
  onSelect: (model: T) => void
}) {
  const { c, t, feedback } = useKit()
  const [search, setSearch] = useState('')
  const [limit, setLimit] = useState(40)
  const query = useDeferredValue(search)

  const allGroups = useMemo(
    () => groupModelsByProvider(models, t, agentName, selected),
    [models, t, agentName, selected],
  )

  const filteredGroups = useMemo(() => {
    const terms = searchTerms(query)
    if (!terms.length) return allGroups
    return allGroups
      .map((group) => ({
        ...group,
        models: group.models.filter((m) => {
          const brand = detectModelBrand(m.id, m.name)
          const brandName = modelBrandLabel(brand, t)
          return matchesTerms(terms, m.name, m.id, m.providerName, m.providerId, group.label, brandName)
        }),
      }))
      .filter((group) => group.models.length > 0)
  }, [allGroups, query, t])

  const totalFiltered = useMemo(
    () => filteredGroups.reduce((acc, g) => acc + g.models.length, 0),
    [filteredGroups],
  )

  const visibleGroups = useMemo(() => {
    let remaining = limit
    const out: typeof filteredGroups = []
    for (const group of filteredGroups) {
      if (remaining <= 0) break
      const slice = group.models.slice(0, remaining)
      out.push({ ...group, models: slice })
      remaining -= slice.length
    }
    return out
  }, [filteredGroups, limit])

  const locked = !!disabled || search !== query
  return (
    <View style={[ui.flex, side && ui.side, pane && { height: pane.height }, pane?.column && { flex: 1 }]}>
      <Filters side={side} pane={pane}>
        {(!!pane?.column || models.length > 6 || !!search) && (
          <View style={[ui.search, side && { paddingHorizontal: pane ? 6 : 0 }]}>
            <SearchBar
              noMargin
              onFocus={pane?.focus}
              placeholder={t('搜索模型或供应商', 'Find model or provider')}
              value={search}
              onChange={(value) => {
                setSearch(value)
                setLimit(40)
              }}
            />
          </View>
        )}
      </Filters>
      <Rows contained={contained} side={side} key={query}>
        {visibleGroups.map((group) => {
          const caption = allGroups.length > 1 || group.label !== agentName
          return (
            <View key={group.key}>
              {caption && (!side || (!!pane && pane.height >= 154)) && (
                <View style={ui.group}>
                  <Txt
                    kind="meta"
                    numberOfLines={1}
                    style={[ui.sub, { flex: 1, color: c.secondary, fontWeight: '600' }]}
                  >
                    {group.label}
                  </Txt>
                  <Txt kind="meta" style={ui.sub}>
                    {group.models.length}
                  </Txt>
                </View>
              )}
              {group.models.map((m, i) => {
                const active = isCatalogModel(m, selected)
                const tags = modelTags(m.id, t)
                const fallback = m.id === 'default'
                const label = fallback ? t('默认模型', 'Default model') : m.name
                const duplicateName =
                  m.id !== m.name && group.models.some((other) => other !== m && other.name === m.name)
                return (
                  <Pressable
                    key={m.id + ':' + i}
                    accessibilityRole="button"
                    accessibilityState={{ selected: active, disabled: locked }}
                    accessibilityLabel={[
                      label,
                      caption && group.label,
                      duplicateName && m.id,
                      ...tags.map((x) => x.label),
                    ]
                      .filter(Boolean)
                      .join(', ')}
                    disabled={locked}
                    onPress={() => {
                      if (!active) feedback('select')
                      onSelect(m)
                    }}
                    style={({ pressed }) => [
                      ui.row,
                      { backgroundColor: pressed ? c.hover : active ? c.soft : 'transparent' },
                    ]}
                  >
                    {fallback ? (
                      <Settings2 color={c.secondary} size={21} />
                    ) : (
                      <ModelBrandIcon model={m.id} name={m.name} size={21} />
                    )}
                    <View style={{ flex: 1, gap: 2 }}>
                      <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 6 }}>
                        <Txt
                          numberOfLines={2}
                          kind="label"
                          style={[
                            ui.name,
                            {
                              flexShrink: 1,
                              color: active ? c.accent : c.text,
                              fontWeight: active ? '600' : '500',
                            },
                          ]}
                        >
                          {label}
                        </Txt>
                        {tags.map((tag) => {
                          const [bg, color] =
                            tag.tone === 'sky'
                              ? [c.skySoft, c.sky]
                              : tag.tone === 'indigo'
                                ? [c.indigoSoft, c.indigo]
                                : [c.successSoft, c.success]
                          return (
                            <Txt key={tag.label} kind="meta" style={[ui.tag, { backgroundColor: bg, color }]}>
                              {tag.label}
                            </Txt>
                          )
                        })}
                      </View>
                      {side && caption && (!pane || pane.height < 154) && (
                        <Txt numberOfLines={1} ellipsizeMode="middle" kind="meta" style={ui.sub}>
                          {group.label}
                        </Txt>
                      )}
                      {duplicateName && (
                        <Txt numberOfLines={1} ellipsizeMode="middle" kind="meta" style={ui.sub}>
                          {m.id}
                        </Txt>
                      )}
                    </View>
                    <PickMark on={active} />
                  </Pressable>
                )
              })}
            </View>
          )
        })}
        {totalFiltered > limit && (
          <Button
            label={t(`展开更多模型 · 剩余 ${totalFiltered - limit}`, `Show more · ${totalFiltered - limit} left`)}
            variant="plain"
            onPress={() => setLimit(limit + 40)}
          />
        )}
        {!!query && totalFiltered === 0 && (
          <Txt kind="meta" style={ui.noMatch}>
            {t('没有匹配的模型', 'No matching models')}
          </Txt>
        )}
      </Rows>
    </View>
  )
}

const ui = StyleSheet.create({
  flex: { flexShrink: 1, minHeight: 0 },
  heading: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 12,
    minHeight: 48,
    paddingVertical: 9,
    marginHorizontal: 10,
    marginTop: 5,
    marginBottom: 6,
    borderRadius: corners.field,
    borderCurve: 'continuous',
  },
  headingText: { flex: 1, fontWeight: '600', fontSize: 15, lineHeight: 21 },
  group: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingHorizontal: 20,
    paddingTop: 9,
    paddingBottom: 3,
  },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    paddingHorizontal: 12,
    minHeight: 48,
    marginHorizontal: 9,
    paddingVertical: 9,
    borderRadius: corners.inset,
    borderCurve: 'continuous',
  },
  name: { fontSize: 14.5, lineHeight: 20 },
  sub: { fontSize: 12, lineHeight: 17 },
  tag: {
    borderRadius: corners.pill,
    overflow: 'hidden',
    fontSize: 10.5,
    lineHeight: 16,
    paddingHorizontal: 5,
    fontWeight: '500',
  },
  noMatch: { paddingVertical: 23, textAlign: 'center' },
  closeLine: { flexDirection: 'row', alignItems: 'center' },
  close: { height: 40, width: 36, borderRadius: corners.inset, justifyContent: 'center', alignItems: 'center' },
  side: { flexDirection: 'row', alignItems: 'stretch' },
  sideSearch: { width: '40%', maxWidth: 264, alignSelf: 'center', paddingHorizontal: 8, paddingTop: 8 },
  search: { paddingHorizontal: 12, paddingTop: 4 },
})
