import { useEffect, useRef, useState } from 'react'
import { AppState, Keyboard, View } from 'react-native'
import { Check, Circle, Download, Plus, Smartphone, Trash2 } from 'lucide-react-native'
import { appleDevice, type AppleProfile } from '../system'
import { appleGroups, appleModelRows, groupSelection, type AppleGroup } from './appleModelLibrary'
import { extractEfforts } from './applePreferences'
import { appleBase, appleCatalog } from './appleTask'
import { responseIssue } from './modelIssue'
import { Button, Field, Segments, Sheet, Txt, useKit } from './kit'
import { ModelGroupRows, ProviderTemplates } from './phoneLists'
import { Group, Item, PlainList, row } from './phoneKit'

const presets = [
  { id: 'openai', name: 'OpenAI', url: 'https://api.openai.com/v1' },
  { id: 'deepseek', name: 'DeepSeek', url: 'https://api.deepseek.com/v1' },
  { id: 'qwen', name: '阿里云百炼 · 通义千问', url: 'https://dashscope.aliyuncs.com/compatible-mode/v1' },
  { id: 'openrouter', name: 'OpenRouter', url: 'https://openrouter.ai/api/v1' },
]
type Page = 'groups' | 'presets' | 'group' | 'models' | 'confirm'
type Work = 'list' | 'remove' | 'save'
type Props = {
  profile: AppleProfile
  groups: AppleGroup[]
  local: boolean
  close: () => void
  changed: (next: AppleProfile) => void
}

export function AppleModelSheet({ profile, groups, local, close, changed }: Props) {
  const { t, c } = useKit()
  const [page, go] = useState<Page>('groups')
  const [source, select] = useState<AppleGroup>()
  const [revision, setRevision] = useState(profile.revision || 'initial')
  const [name, rename] = useState('')
  const [url, address] = useState('')
  const [secret, key] = useState('')
  const [selected, choose] = useState<string[]>([])
  const [fetched, catalog] = useState<string[]>([])
  const [manual, enter] = useState('')
  const [filter, search] = useState('')
  const [limit, increase] = useState(60)
  const [loading, busy] = useState<Work>()
  const [error, message] = useState('')
  const efforts = useRef(new Map<string, string>())
  const request = useRef(0)
  const locked = useRef<Work | undefined>(undefined)
  const base = appleBase(url)
  const useSaved = !!base && source?.endpoint === base
  const count = groupSelection(selected, manual).length
  const models = appleModelRows(selected, fetched, filter)
  const editing = page === 'models' || page === 'group'

  useEffect(() => {
    const listener = AppState.addEventListener('change', (state) => {
      if (state === 'background') key('')
    })
    return () => {
      listener.remove()
      ++request.current
      if (locked.current === 'list') void appleDevice.cancel().catch(() => {})
    }
  }, [])

  function navigate(to: Page) {
    if (locked.current) return
    Keyboard.dismiss()
    message('')
    if (to === 'groups' || to === 'presets') {
      key('')
      select(undefined)
      catalog([])
      choose([])
      enter('')
      search('')
      efforts.current.clear()
    }
    go(to)
  }

  function open(group?: AppleGroup, preset?: string) {
    const template = presets.find((p) => p.id === preset)
    select(group)
    rename(
      group?.name ||
        (template?.id === 'qwen' ? t(template.name, 'Alibaba Cloud · Qwen') : template?.name) ||
        '',
    )
    address(group?.endpoint || template?.url || '')
    setRevision(profile.revision || 'initial')
    key('')
    choose(group?.models || [])
    enter('')
    search('')
    increase(60)
    catalog(group?.models || [])
    efforts.current.clear()
    navigate(group ? 'models' : 'group')
  }
  const back = () => navigate(page === 'confirm' ? 'group' : editing && !source ? 'presets' : 'groups')

  function toggle(model: string) {
    if (locked.current) return
    message('')
    choose((prev) => (prev.includes(model) ? prev.filter((m) => m !== model) : [...prev, model]))
  }

  function add() {
    const list = groupSelection(selected, manual)
    if (list.length > 256 || list.some((m) => m.length > 256)) {
      message(
        t('每组最多 256 个模型，请检查模型 ID。', 'Check the model IDs. Each group holds up to 256 models.'),
      )
      return
    }
    choose(list)
    catalog([...new Set([...list, ...fetched])])
    enter('')
    search('')
    message('')
  }

  async function run(action: Work) {
    if (locked.current) return
    Keyboard.dismiss()
    const id = ++request.current
    message('')
    locked.current = action
    busy(action)
    try {
      if (action === 'remove') {
        if (!source) return
        const result = await appleDevice.save({ revision, action: 'remove', group: source.id })
        if (!result) throw Error()
        if (id === request.current) {
          changed(result)
          select(undefined)
          key('')
          go('groups')
        }
        return
      }
      if (!base || (!useSaved && !secret.trim())) {
        go('group')
        return message(
          !base
            ? t('请填写完整的 HTTPS 服务地址。', 'Enter a valid HTTPS server URL.')
            : t('请填写这个服务的密钥。', 'Enter a key for this server.'),
        )
      }
      const data = { revision, group: source?.id || '', base, key: secret.trim() }
      if (action === 'list') {
        const raw = await appleDevice.list(data)
        if (id !== request.current) return
        const issue = responseIssue(raw)
        if (issue) return message(issue.label(t))
        const names = appleCatalog(raw)
        if (!names.length)
          return message(
            t('没有取得模型，请检查服务或手动添加 ID。', 'Check the server settings or enter a model ID.'),
          )
        efforts.current = extractEfforts(raw)
        catalog([...new Set([...selected, ...names])])
        increase(60)
        search('')
        go('models')
        return
      }
      const chosen = groupSelection(selected, manual)
      if (chosen.length > 256 || chosen.some((m) => m.length > 256)) {
        go('models')
        return message(t('请检查模型 ID，每组最多 256 个。', 'Check model IDs. Select up to 256 models.'))
      }
      const entries = chosen.map((model) => ({ model, levels: efforts.current.get(model) }))
      const result = await appleDevice.save({
        ...data,
        action: 'group',
        name: name.trim() || base.split('/')[2],
        entries: JSON.stringify(entries),
      })
      if (!result?.edited) throw Error()
      if (id !== request.current) return
      changed(result)
      key('')
      setRevision(result.revision || 'initial')
      if (!source && !chosen.length) {
        const created = appleGroups(result).find((g) => g.id === result.edited)
        if (!created) throw Error()
        select(created)
        rename(created.name)
        go('models')
        return
      }
      select(undefined)
      go('groups')
    } catch {
      if (id === request.current)
        message(
          t(
            '未完成，请检查服务地址、密钥和模型 ID 后重试。',
            'Check the URL, key and model IDs, then try again.',
          ),
        )
    } finally {
      if (id === request.current) {
        busy(undefined)
        locked.current = undefined
      }
    }
  }

  const title =
    page === 'groups'
      ? t('模型管理', 'Model manager')
      : page === 'presets'
        ? t('新建分组', 'New group')
        : page === 'confirm'
          ? t('移除分组？', 'Remove group?')
          : name.trim() || t('自定义服务', 'Custom provider')
  const saveLabel =
    page === 'models'
      ? t('保存模型', 'Save models')
      : source
        ? t('保存分组', 'Save group')
        : t('创建分组', 'Create group')
  const common = { autoCorrect: false, autoCapitalize: 'none' as const, editable: !loading }
  const resetList = () => {
    efforts.current.clear()
    catalog(selected)
    search('')
    message('')
  }
  return (
    <Sheet
      tall
      title={title}
      pageKey={page}
      close={close}
      onBack={page !== 'groups' ? back : undefined}
      pinned={
        editing ? (
          <Segments
            items={[t('分组', 'Group'), t('模型', 'Models') + (count ? '  ' + count : '')]}
            index={page === 'group' ? 0 : 1}
            onChange={(idx) => navigate(idx === 0 ? 'group' : 'models')}
          />
        ) : undefined
      }
      footer={
        editing ? (
          <View style={{ gap: 9, paddingVertical: 10, paddingHorizontal: 20 }}>
            {!!error && <Txt style={{ color: c.danger }}>{error}</Txt>}
            <Button
              label={saveLabel}
              busy={loading === 'save'}
              disabled={!!loading}
              onPress={() => void run('save')}
            />
          </View>
        ) : undefined
      }
    >
      <View style={{ paddingHorizontal: 20, paddingVertical: 12 }}>
        {page === 'groups' && (
          <ModelGroupRows
            sources={groups}
            create={() => navigate('presets')}
            edit={(id) => open(groups.find((g) => g.id === id))}
            device={
              <Group title={t('本机', 'On device')}>
                <Item
                  icon={Smartphone}
                  title={local ? t('Apple 智能', 'Apple Intelligence') : t('本机工具', 'Device tools')}
                  value={profile.enabled !== 'yes' ? t('使用中', 'Active') : undefined}
                />
              </Group>
            }
          />
        )}
        {page === 'presets' && (
          <ProviderTemplates presets={presets} configure={(preset) => open(undefined, preset)} />
        )}
        {page === 'group' && (
          <View style={{ gap: 15 }}>
            <Field
              {...common}
              label={t('分组名称', 'Group name')}
              value={name}
              placeholder={base?.split('/')[2] || t('自定义服务', 'Custom provider')}
              onChangeText={rename}
              maxLength={80}
            />
            <Field
              {...common}
              label={t('服务地址', 'Server URL')}
              value={url}
              placeholder="https://api.openai.com/v1"
              keyboardType="url"
              onChangeText={(value) => {
                if (appleBase(value) !== base) key('')
                address(value)
                resetList()
              }}
            />
            <Field
              {...common}
              label="API Key"
              value={secret}
              secureTextEntry
              autoComplete="off"
              textContentType="none"
              placeholder={
                useSaved
                  ? t('已保存，留空继续使用', 'Leave blank to use the saved key')
                  : t('输入密钥', 'Enter a key')
              }
              onChangeText={(value) => {
                key(value)
                resetList()
              }}
            />
            <Button
              label={t('测试连接', 'Test connection')}
              variant="secondary"
              icon={Download}
              disabled={!!loading}
              busy={loading === 'list'}
              onPress={() => void run('list')}
            />
            {source && (
              <Button
                label={t('移除分组', 'Remove group')}
                variant="danger"
                icon={Trash2}
                disabled={!!loading}
                onPress={() => navigate('confirm')}
              />
            )}
          </View>
        )}
        {page === 'models' && (
          <>
            <View style={{ gap: 12 }}>
              <Button
                label={t('拉取模型', 'Fetch models')}
                variant="secondary"
                icon={Download}
                busy={loading === 'list'}
                disabled={!!loading}
                onPress={() => void run('list')}
              />
              <View style={[row, { gap: 10 }]}>
                <View style={{ flex: 1 }}>
                  <Field
                    {...common}
                    value={manual}
                    placeholder={t('输入模型 ID', 'Enter a model ID')}
                    onChangeText={enter}
                    onSubmitEditing={add}
                    returnKeyType="done"
                  />
                </View>
                <Button
                  label={t('添加', 'Add')}
                  icon={Plus}
                  variant="secondary"
                  disabled={!!loading || !manual.trim()}
                  onPress={add}
                />
              </View>
              {(fetched.length > 7 || selected.length > 7 || !!filter) && (
                <Field
                  {...common}
                  value={filter}
                  placeholder={t('搜索模型', 'Find a model')}
                  onChangeText={(text) => {
                    search(text)
                    increase(60)
                  }}
                />
              )}
            </View>
            <PlainList>
              <Group>
                {models.slice(0, limit).map((model) => {
                  const picked = selected.includes(model)
                  return (
                    <Item
                      key={model}
                      title={model}
                      disabled={!!loading}
                      onPress={() => toggle(model)}
                      right={
                        picked ? <Check size={19} color={c.accent} /> : <Circle size={18} color={c.muted} />
                      }
                    />
                  )
                })}
                {models.length > limit && (
                  <Item title={t('显示更多', 'Show more')} onPress={() => increase((n) => n + 60)} />
                )}
                {filter && !models.length ? <Item title={t('没有匹配的模型', 'No matching models')} /> : null}
              </Group>
            </PlainList>
          </>
        )}
        {page === 'confirm' && (
          <View style={{ gap: 16 }}>
            <Txt>
              {t(
                '将从本机移除「' + source?.name + '」中的模型和密钥。已有对话会保留。',
                'Models and the key for “' + source?.name + '” will be removed. Existing chats will remain.',
              )}
            </Txt>
            {!!error && <Txt style={{ color: c.danger }}>{error}</Txt>}
            <Button
              label={t('移除分组', 'Remove group')}
              variant="danger"
              busy={!!loading}
              onPress={() => void run('remove')}
            />
            <Button label={t('取消', 'Cancel')} variant="secondary" disabled={!!loading} onPress={back} />
          </View>
        )}
      </View>
    </Sheet>
  )
}
