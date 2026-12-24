import { corners } from './corners'
import { useMemo, useState, type ReactNode } from 'react'
import { FlatList, ScrollView, Text, TextInput, View } from 'react-native'
import { AppWindow, Cloud, Cpu, Layers, Plus, Search } from 'lucide-react-native'
import type { PhoneView } from '../../modules/kivio-agent'
import type { ModelSource } from './modelRoles'
import { Field, useKit } from './kit'
import { Group, Item, PlainList, settingsColumn, row, useColors } from './phoneKit'

type Launchable = { id: string; name: string }
export function AppPicker({ apps, choose }: { apps: Launchable[]; choose: (id: string) => void }) {
  const { t, c } = useKit()
  const [query, search] = useState('')
  const entries = useMemo(() => {
    const names = new Map<string, number>()
    for (const app of apps) names.set(app.name, (names.get(app.name) ?? 0) + 1)
    return apps.map((app) => ({
      ...app,
      duplicate: (names.get(app.name) ?? 0) > 1,
      match: (app.name + ' ' + app.id).toLowerCase(),
    }))
  }, [apps])
  const term = query.trim().toLowerCase()
  const matches = useMemo(
    () => (term ? entries.filter((row) => row.match.includes(term)) : entries),
    [entries, term],
  )
  return (
    <View style={{ flex: 1, paddingHorizontal: 16, paddingTop: 8, gap: 10 }}>
      <Field
        placeholder={t('搜索应用或包名', 'Find an app or package')}
        value={query}
        onChangeText={search}
        autoCapitalize="none"
        autoCorrect={false}
        returnKeyType="search"
      />
      <PlainList>
        <FlatList
          data={matches}
          keyboardDismissMode="on-drag"
          keyboardShouldPersistTaps="handled"
          initialNumToRender={14}
          windowSize={6}
          contentContainerStyle={{ paddingBottom: 18 }}
          keyExtractor={(app) => app.id}
          ListEmptyComponent={
            <Text style={{ paddingVertical: 24, color: c.secondary, textAlign: 'center' }}>
              {t('未找到应用', 'No matching apps')}
            </Text>
          }
          renderItem={({ item }) => (
            <Item
              icon={AppWindow}
              title={item.name}
              sub={item.duplicate || (term && !item.name.toLowerCase().includes(term)) ? item.id : undefined}
              onPress={() => choose(item.id)}
            />
          )}
        />
      </PlainList>
    </View>
  )
}

export function Providers({
  state,
  configure,
  create,
  offline,
  progress,
  choose,
}: {
  state: PhoneView
  configure: (mode: string) => void
  create: () => void
  offline: () => void
  progress: string
  choose: (id: string) => void
}) {
  const { t } = useKit()
  const device = state.profiles.find((p) => p.endpoint === 'device')
  return (
    <ModelGroups
      sources={state.services ?? []}
      create={create}
      edit={(id) => configure('models/' + id)}
      device={
        device && (
          <Group title={t('本地模型', 'Local models')}>
            <Item
              icon={Cpu}
              title={device.model}
              disabled={!!progress}
              sub={
                progress ||
                (state.modelInstalled
                  ? t('在手机上离线运行', 'Runs offline')
                  : t('按需下载 · 491 MB', 'On demand · 491 MB'))
              }
              value={
                state.modelInstalled
                  ? device.id === state.profile
                    ? t('使用中', 'Active')
                    : t('使用', 'Use')
                  : progress
                    ? t('下载中', 'Downloading')
                    : t('下载', 'Download')
              }
              onPress={() => (state.modelInstalled ? choose(device.id) : offline())}
            />
          </Group>
        )
      }
    />
  )
}

type GroupListProps = {
  sources: ModelSource[]
  create: () => void
  edit: (id: string) => void
  device?: ReactNode
}

export function ModelGroups(props: GroupListProps) {
  return (
    <ScrollView
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode="on-drag"
      contentContainerStyle={{ ...settingsColumn, paddingBottom: 32 }}
    >
      <ModelGroupRows {...props} />
    </ScrollView>
  )
}

export function ModelGroupRows({ sources, create, edit, device }: GroupListProps) {
  const { t } = useKit()
  const c = useColors()
  const [term, search] = useState('')
  const match = term.trim().toLowerCase()
  const saved = sources.filter((p) =>
    [p.name, p.endpoint, ...p.models].some((v) => v?.toLowerCase().includes(match)),
  )
  return (
    <>
      {sources.length > 3 && (
        <View
          style={[
            row,
            { backgroundColor: c.surface, borderRadius: corners.field, paddingHorizontal: 16, gap: 9, marginVertical: 10 },
          ]}
        >
          <Search color={c.sub} size={18} />
          <TextInput
            disableFullscreenUI
            accessibilityLabel={t('搜索分组或模型', 'Find a group or model')}
            value={term}
            placeholder={t('搜索分组或模型', 'Find a group or model')}
            autoCapitalize="none"
            autoCorrect={false}
            placeholderTextColor={c.sub}
            onChangeText={search}
            style={{ flex: 1, color: c.text, fontSize: 15, minHeight: 46 }}
          />
        </View>
      )}
      <Group title={t('模型分组', 'Model groups')}>
          {saved.map((p) => {
            const host = p.endpoint.replace(/^https?:\/\//i, '').split('/')[0]
            const matched = p.models.find((m) => m.toLowerCase().includes(match))
            const n = p.models.length
            return (
              <Item
                key={p.id}
                title={p.name || host}
                icon={Layers}
                sub={match && matched ? matched : host !== p.name ? host : undefined}
                value={
                  n ? t(`${n} 个模型`, `${n} ${n === 1 ? 'model' : 'models'}`) : t('添加模型', 'Add models')
                }
                onPress={() => edit(p.id)}
              />
            )
          })}
          {!saved.length && !!match && <Item title={t('没有匹配的分组', 'No matching groups')} />}
          <Item title={t('新建分组', 'New group')} icon={Plus} color={c.blue} onPress={create} />
      </Group>
      {!match && device}
    </>
  )
}

export function ProviderTemplates({
  presets,
  configure,
}: {
  presets: PhoneView['presets']
  configure: (key: string) => void
}) {
  const { t } = useKit()
  return (
    <>
      <Group>
        <Item
          icon={Plus}
          title={t('自定义服务', 'Custom provider')}
          sub={t('兼容 OpenAI 格式', 'OpenAI compatible')}
          onPress={() => configure('custom')}
        />
      </Group>
      <Group title={t('选择供应商', 'Choose a provider')}>
        {presets.map((p) => (
          <Item
            key={p.id}
            title={p.id === 'qwen' ? t(p.name, 'Alibaba Cloud · Qwen') : p.name}
            sub={p.url.split('/')[2]}
            icon={Cloud}
            onPress={() => configure(p.id)}
          />
        ))}
      </Group>
    </>
  )
}
