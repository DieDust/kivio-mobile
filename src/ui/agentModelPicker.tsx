import { useDeferredValue, useMemo, useState } from 'react'
import { Animated, ScrollView, StyleSheet, View } from 'react-native'
import { Check, Search } from 'lucide-react-native'
import type { Agent } from '../core'
import { matchesTerms, searchTerms } from './filters'
import { FocusablePressable as Pressable } from './gestures'
import { Button, Empty, SearchBar, SurfaceCard, Txt, styles, useKit, useScalePress } from './kit'
import { pluralEn } from './motion'
import { AgentBrandIcon, ModelBrandIcon } from './brandIcons'
import {
  detectModelBrand,
  groupModelsByProvider,
  modelBrandLabel,
  modelTags,
  type ModelLike,
} from './modelMeta'

function AgentChipCard({
  agent: a,
  active,
  lockedOut,
  disabled,
  sub,
  onSelect,
}: {
  agent: Agent
  active: boolean
  lockedOut: boolean
  disabled: boolean
  sub: string
  onSelect: (agent: Agent) => void
}) {
  const { c, dark, feedback, reduceMotion } = useKit()
  const springPress = useScalePress(reduceMotion, 0.97, disabled)
  return (
    <Animated.View style={{ transform: [{ scale: springPress.scale }] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityState={{ selected: active, disabled }}
        disabled={disabled}
        onPressIn={springPress.onPressIn}
        onPressOut={springPress.onPressOut}
        onPress={() => {
          feedback('select')
          onSelect(a)
        }}
        style={({ pressed }) => [
          styles.row,
          {
            minWidth: 124,
            maxWidth: 196,
            paddingHorizontal: 11,
            paddingVertical: 9,
            gap: 9,
            borderRadius: 14,
            borderCurve: 'continuous',
            backgroundColor: active
              ? pressed
                ? c.softDeep
                : c.soft
              : pressed
                ? c.hover
                : dark
                  ? c.surface
                  : c.card,
            borderWidth: 1,
            borderColor: active ? c.accent : c.border,
            opacity: a.unavailable || lockedOut ? 0.48 : 1,
            boxShadow: !dark && !active ? `0 1px 3px ${c.shadow}` : undefined,
          },
        ]}
      >
        <View
          style={[
            styles.centered,
            {
              width: 30,
              height: 30,
              flexShrink: 0,
              borderRadius: 9,
              borderCurve: 'continuous',
              backgroundColor: active ? c.card : dark ? c.bg : c.surface,
              borderWidth: StyleSheet.hairlineWidth,
              borderColor: active ? c.softLine : c.border,
            },
          ]}
        >
          <AgentBrandIcon id={a.id} name={a.name} size={18} />
        </View>
        <View style={{ flexShrink: 1, gap: 1, paddingRight: 16 }}>
          <Txt
            kind="label"
            numberOfLines={1}
            style={{
              fontSize: 13.5,
              lineHeight: 18,
              color: active ? c.accent : c.text,
              fontWeight: active ? '600' : '500',
            }}
          >
            {a.name}
          </Txt>
          <Txt
            kind="meta"
            numberOfLines={1}
            style={{
              fontSize: 11,
              lineHeight: 14,
              color: a.unavailable ? c.danger : active ? c.accent : c.muted,
              opacity: active ? 0.85 : 1,
            }}
          >
            {sub}
          </Txt>
        </View>
        {active && (
          <View
            pointerEvents="none"
            style={[
              styles.centered,
              {
                position: 'absolute',
                top: 6,
                right: 6,
                width: 16,
                height: 16,
                borderRadius: 8,
                backgroundColor: c.accent,
              },
            ]}
          >
            <Check size={10} strokeWidth={2.7} color={c.onAccent} />
          </View>
        )}
      </Pressable>
    </Animated.View>
  )
}

export function AgentSelectorRow({
  agents,
  selectedId,
  disabledAll,
  lockedOther,
  onSelect,
}: {
  agents: Agent[]
  selectedId?: string
  disabledAll?: boolean
  lockedOther?: boolean
  onSelect: (agent: Agent) => void
}) {
  const { c, t } = useKit()
  if (!agents.length) return null
  const availableCount = agents.filter((a) => !a.unavailable).length

  return (
    <View style={{ paddingTop: 10 }}>
      <View
        style={[
          styles.row,
          {
            justifyContent: 'space-between',
            paddingHorizontal: 20,
            paddingBottom: 8,
          },
        ]}
      >
        <Txt kind="meta" style={{ fontSize: 12.5, fontWeight: '600', color: c.secondary }}>
          {t('代理', 'Agent')}
        </Txt>
        <Txt kind="meta" style={{ fontSize: 11.5 }}>
          {t(`${availableCount} 个可用`, `${availableCount} available`)}
        </Txt>
      </View>
      <ScrollView
        horizontal
        showsHorizontalScrollIndicator={false}
        keyboardShouldPersistTaps="handled"
        contentContainerStyle={{
          paddingHorizontal: 16,
          paddingBottom: 6,
          gap: 9,
        }}
      >
        {agents.map((a) => {
          const active = a.id === selectedId
          const lockedOut = Boolean(lockedOther && !active)
          const disabled = Boolean(a.unavailable || lockedOut || disabledAll)
          const isBuiltin = a.id === 'builtin' || a.id === 'chat'
          const sub = a.unavailable
            ? a.unavailable
            : lockedOut
              ? t('已锁定', 'Locked')
              : isBuiltin
                ? a.id === 'chat'
                  ? t('轻量对话', 'Quick chat')
                  : t('内置代理', 'Built-in')
                : a.models.length > 0
                  ? t(`${a.models.length} 个模型`, pluralEn(a.models.length, 'model'))
                  : 'CLI'

          return (
            <AgentChipCard
              key={a.id}
              agent={a}
              active={active}
              lockedOut={lockedOut}
              disabled={disabled}
              sub={sub}
              onSelect={onSelect}
            />
          )
        })}
      </ScrollView>
    </View>
  )
}

export function ModelGroupList<T extends ModelLike>({
  models,
  selected,
  agentName,
  onSelect,
}: {
  models: T[]
  selected?: T
  agentName?: string
  onSelect: (model: T) => void
}) {
  const { c, t, feedback } = useKit()
  const [search, setSearch] = useState('')
  const [limit, setLimit] = useState(40)
  const query = useDeferredValue(search)

  const allGroups = useMemo(
    () => groupModelsByProvider(models, t, agentName),
    [models, t, agentName],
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

  const isSelected = (m: T) =>
    Boolean(selected && selected.id === m.id && (selected.providerId ?? '') === (m.providerId ?? ''))

  return (
    <View style={{ paddingTop: 10, paddingBottom: 8 }}>
      <View
        style={[
          styles.row,
          {
            justifyContent: 'space-between',
            paddingHorizontal: 20,
            paddingBottom: 6,
          },
        ]}
      >
        <Txt kind="meta" style={{ fontSize: 12.5, fontWeight: '600', color: c.secondary }}>
          {t('模型', 'Model')}
        </Txt>
        <Txt kind="meta" style={{ fontSize: 11.5 }}>
          {query
            ? t(`${totalFiltered} / ${models.length}`, `${totalFiltered} / ${models.length}`)
            : t(`${models.length} 个模型`, pluralEn(models.length, 'model'))}
        </Txt>
      </View>

      {(models.length > 6 || !!search) && (
        <View style={{ paddingTop: 2, paddingBottom: 4 }}>
          <SearchBar
            placeholder={t('搜索模型、品牌或通道', 'Search models, brands or channels')}
            value={search}
            onChange={(value) => {
              setSearch(value)
              setLimit(40)
            }}
          />
        </View>
      )}

      {visibleGroups.map((group, gIdx) => {
        const showGroupHeader = allGroups.length > 1 || group.label !== agentName
        return (
          <View key={group.key} style={{ paddingTop: gIdx === 0 ? 6 : 12 }}>
            {showGroupHeader && (
              <View
                style={[
                  styles.row,
                  {
                    paddingHorizontal: 20,
                    paddingBottom: 6,
                    gap: 6,
                    justifyContent: 'space-between',
                  },
                ]}
              >
                <View style={[styles.row, { gap: 6, flexShrink: 1 }]}>
                  {group.brand !== 'generic' && <ModelBrandIcon brand={group.brand} size={13} />}
                  <Txt
                    kind="meta"
                    numberOfLines={1}
                    style={{
                      fontSize: 12,
                      fontWeight: '600',
                      color: c.muted,
                      flexShrink: 1,
                    }}
                  >
                    {group.label}
                  </Txt>
                </View>
                <View
                  style={{
                    paddingHorizontal: 6,
                    paddingVertical: 1,
                    borderRadius: 999,
                    backgroundColor: c.surface,
                  }}
                >
                  <Txt kind="meta" style={{ fontSize: 10.5, lineHeight: 14, color: c.muted }}>
                    {group.models.length}
                  </Txt>
                </View>
              </View>
            )}
            <SurfaceCard style={{ marginHorizontal: 16, borderRadius: 18, padding: 4, gap: 2 }}>
              {group.models.map((m, idx) => {
                const active = isSelected(m)
                const brand = detectModelBrand(m.id, m.name)
                const brandText = modelBrandLabel(brand, t)
                const tags = modelTags(m.id, t)
                const isLast = idx === group.models.length - 1
                return (
                  <View key={`${group.key}:${m.id}:${idx}`}>
                    <Pressable
                      accessibilityRole="button"
                      accessibilityState={{ selected: active }}
                      disabled={query !== search}
                      onPress={() => {
                        if (!active) feedback('select')
                        onSelect(m)
                      }}
                      style={({ pressed }) => [
                        styles.row,
                        {
                          paddingHorizontal: 10,
                          paddingVertical: 10,
                          gap: 11,
                          borderRadius: 14,
                          borderCurve: 'continuous',
                          borderWidth: StyleSheet.hairlineWidth,
                          borderColor: active ? c.softLine : 'transparent',
                          backgroundColor: active
                            ? pressed
                              ? c.softDeep
                              : c.soft
                            : pressed
                              ? c.hover
                              : 'transparent',
                        },
                      ]}
                    >
                      <View
                        style={[
                          styles.centered,
                          {
                            width: 32,
                            height: 32,
                            borderRadius: 9,
                            borderCurve: 'continuous',
                            backgroundColor: active ? c.card : c.surface,
                            borderWidth: StyleSheet.hairlineWidth,
                            borderColor: active ? c.softLine : c.border,
                          },
                        ]}
                      >
                        <ModelBrandIcon model={m.id} name={m.name} size={18} />
                      </View>
                      <View style={{ flex: 1, gap: 3 }}>
                        <Txt
                          kind="label"
                          numberOfLines={2}
                          style={{
                            fontSize: 14.5,
                            lineHeight: 19,
                            color: active ? c.accent : c.text,
                            fontWeight: active ? '600' : '500',
                          }}
                        >
                          {m.name}
                        </Txt>
                        {(!!brandText || tags.length > 0) && (
                          <View style={[styles.wrap, { gap: 5 }]}>
                            {!!brandText && (
                              <Txt kind="meta" style={{ fontSize: 11.5, lineHeight: 15, color: c.muted }}>
                                {brandText}
                              </Txt>
                            )}
                            {tags.map((tag) => {
                              const bg =
                                tag.tone === 'success'
                                  ? c.successSoft
                                  : tag.tone === 'sky'
                                    ? c.skySoft
                                    : c.indigoSoft
                              const fg =
                                tag.tone === 'success'
                                  ? c.success
                                  : tag.tone === 'sky'
                                    ? c.sky
                                    : c.indigo
                              return (
                                <View
                                  key={tag.label}
                                  style={{
                                    paddingHorizontal: 6,
                                    paddingVertical: 1,
                                    borderRadius: 5,
                                    borderCurve: 'continuous',
                                    backgroundColor: bg,
                                  }}
                                >
                                  <Txt
                                    kind="meta"
                                    style={{ fontSize: 10.5, lineHeight: 14, fontWeight: '600', color: fg }}
                                  >
                                    {tag.label}
                                  </Txt>
                                </View>
                              )
                            })}
                          </View>
                        )}
                      </View>
                      <View style={[styles.centered, { width: 22, height: 22 }]}>
                        {active && (
                          <View
                            style={[
                              styles.centered,
                              {
                                width: 22,
                                height: 22,
                                borderRadius: 11,
                                backgroundColor: c.accent,
                              },
                            ]}
                          >
                            <Check size={13} strokeWidth={2.5} color={c.onAccent} />
                          </View>
                        )}
                      </View>
                    </Pressable>
                    {!isLast && !active && !isSelected(group.models[idx + 1]!) && (
                      <View
                        style={{
                          height: StyleSheet.hairlineWidth,
                          backgroundColor: c.border,
                          marginLeft: 53,
                          marginRight: 10,
                        }}
                      />
                    )}
                  </View>
                )
              })}
            </SurfaceCard>
          </View>
        )
      })}

      {totalFiltered > limit && (
        <View style={{ paddingHorizontal: 20, paddingTop: 10 }}>
          <Button
            label={t(`展开更多模型 · 剩余 ${totalFiltered - limit}`, `Show more · ${totalFiltered - limit} left`)}
            variant="plain"
            onPress={() => setLimit(limit + 40)}
          />
        </View>
      )}

      {!!query && totalFiltered === 0 && (
        <Empty icon={Search} title={t('没有匹配的模型', 'No matching models')}>
          <Button variant="plain" label={t('清空搜索', 'Clear search')} onPress={() => setSearch('')} />
        </Empty>
      )}
    </View>
  )
}
