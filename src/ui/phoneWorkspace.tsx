import { corners, innerCorner } from './corners'
import { LivingBot } from './botMotion'
import { TemplateEntry, TemplateLibrary, type TemplateSelection } from './botTemplates'
import { BotPortrait } from './botPortraitEditor'
import { dropBotPhoto } from './botPhoto'
import { MotionPress as Pressable } from './phoneMotion'
import { usePrompt } from './prompts'
import { type Ref, useEffect, useImperativeHandle, useState, useRef } from 'react'
import { View, Text, TextInput, ScrollView, Keyboard } from 'react-native'
import {
  Bot,
  Check,
  Pencil,
  Plus,
  User,
  Trash2,
  MessageSquarePlus,
  ListTodo,
  BookOpen,
} from 'lucide-react-native'
import { type PhoneBot, type PhoneView } from '../../modules/kivio-agent'
import { PlainList, Group, Icon, Item, row, useColors } from './phoneKit'
import { ReturnList, useDiscardChanges } from './phoneForms'
import { useKit, Button, Toggle, Field, Segments } from './kit'
import { desktopPalette, themes, skinName } from './desktopPalette'
import { editedBot, equalBot, type BotSource, type ManageBot } from '../core/libraryBots'

export function ThemeGallery() {
  const { settings, change, dark,t:tr } = useKit()
  const c = useColors()
  return (
    <ScrollView contentContainerStyle={{ paddingHorizontal: 16, paddingBottom: 32 }}>
      <Group title={tr("外观","Appearance")}>
        {(['system', 'light', 'dark'] as const).map((t) => (
          <Item
            key={t}
            title={{ light: tr("浅色","Light"), dark: tr("深色","Dark"), system: tr("跟随系统","System") }[t]}
            selected={settings.theme === t}
            onPress={() => change({ theme: t })}
          />
        ))}
      </Group>
      <Text style={{ color: c.sub, fontSize: 12, marginBottom: 9 }}>{tr("主题","Themes")}</Text>
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'space-between', rowGap: 13 }}>
        {themes.map((t) => {
          const p = { ...(dark ? t.dark : t.light), accent: desktopPalette(dark, t.id).accent }
          const active = (settings.skin ?? 'neutral') === t.id
          return (
            <Pressable
              key={t.id}
              accessibilityRole="radio"
              accessibilityState={{ checked: active }}
              accessibilityLabel={skinName(t.id,tr)}
              onPress={() => change({ skin: t.id })}
              style={{
                width: '48%',
                padding: 5,
                borderWidth: active ? 1.5 : 1,
                borderRadius: corners.field,
                borderColor: active ? c.blue : c.line,
                backgroundColor: c.paper,
              }}
            >
              <View
                style={{
                  borderWidth: 0.5,
                  borderColor: p.border,
                  backgroundColor: p.surface,
                  borderRadius: innerCorner(corners.field, 6),
                  overflow: 'hidden',
                  height: 83,
                  flexDirection: 'row',
                }}
              >
                <View
                  style={{
                    width: '26%',
                    backgroundColor: p.surfaceSoft,
                    padding: 5,
                    gap: 6,
                    borderRightWidth: 0.7,
                    borderColor: p.border,
                  }}
                >
                  <View style={{ height: 5, width: 10, borderRadius: corners.pill, backgroundColor: p.accent }} />
                  {[0, 1, 2, 3].map((i) => (
                    <View
                      key={i}
                      style={{
                        height: 6,
                        borderRadius: corners.pill,
                        backgroundColor: i === 1 ? p.surfaceActive : p.border,
                      }}
                    />
                  ))}
                </View>
                <View style={{ flex: 1, padding: 8, gap: 6 }}>
                  <View
                    style={{
                      backgroundColor: p.surfaceHover,
                      width: '65%',
                      height: 12,
                      alignSelf: 'flex-end',
                      borderRadius: corners.pill,
                    }}
                  />
                  <View style={{ backgroundColor: p.text, width: '63%', height: 3, borderRadius: corners.pill }} />
                  <View style={{ backgroundColor: p.textMuted, width: '87%', height: 3, borderRadius: corners.pill }} />
                  <View
                    style={{
                      marginTop: 'auto',
                      borderWidth: 1,
                      borderColor: p.border,
                      borderRadius: corners.pill,
                      height: 18,
                      justifyContent: 'center',
                      padding: 3,
                    }}
                  >
                    <View
                      style={{
                        width: 9,
                        height: 9,
                        backgroundColor: p.accent,
                        borderRadius: corners.pill,
                        alignSelf: 'flex-end',
                      }}
                    />
                  </View>
                </View>
              </View>
              <View
                style={[row, { paddingHorizontal: 5, paddingVertical: 7, justifyContent: 'space-between' }]}
              >
                <Text style={{ fontSize: 13, color: c.text }}>{skinName(t.id,tr)}</Text>
                {active && <Check size={16} color={c.blue} />}
              </View>
            </Pressable>
          )
        })}
      </View>
    </ScrollView>
  )
}
const empty: PhoneBot = { id: '', name: '', role: '', memory: '', items: '', paused: false }
export function BotDesk({
  sources = [],
  showItem,
  library,
  state,
  run,
  onBack,
  editing,
}: {
  sources?: BotSource[]
  showItem?: (device: string, key: string) => void
  library?: () => void
  state: Pick<PhoneView, 'bots' | 'model'> & { history: { bot?: string }[] }
  run: ManageBot
  editing: (value: boolean) => void
  onBack: Ref<() => boolean>
}) {
  const c = useColors()
  const {t:tr}=useKit()
  const ask = usePrompt()
  const [edit, set] = useState<PhoneBot | undefined>()
  const original = useRef<PhoneBot | undefined>(undefined)
  const staged = useRef<string | undefined>(undefined)
  const savingPhoto = useRef(false)
  function discardPhoto() {
    if(savingPhoto.current)return
    const id=staged.current
    staged.current=undefined
    if(id)dropBotPhoto(id)
  }
  useEffect(()=>discardPhoto,[])
  async function saveEdit(value:PhoneBot) {
    if(savingPhoto.current)return false
    const prev=original.current
    savingPhoto.current=true
    try{
      const ok=await run('save', editedBot(value,prev))
      if(ok){
        staged.current=undefined
        if(prev?.portrait && prev.portrait!==value.portrait)dropBotPhoto(prev.portrait)
      }
      return ok
    }finally{savingPhoto.current=false}
  }
  const previousList = useRef(0)
  const discard = useDiscardChanges()
  const [templates, showTemplates] = useState<TemplateSelection>()
  const templateBack = useRef<() => boolean>(null)
  const fromTemplate = useRef<PhoneBot | undefined>(undefined)
  const isEditing = !!edit || !!templates
  useEffect(() => {
    editing(isEditing)
    return () => editing(false)
  }, [editing, isEditing])
  const [q, search] = useState('')
  const [tab, switchTo] = useState(0)
  const field = {
    borderRadius: corners.pill,
    borderWidth: 0.8,
    borderColor: c.line,
    paddingHorizontal: 11,
    paddingVertical: 10,
    fontSize: 15,
    color: c.text,
    backgroundColor: c.paper,
  }
  function choose(b?: PhoneBot) {
    discardPhoto()
    switchTo(0)
    original.current = b?.id ? b : undefined
    set(b)
  }
  useImperativeHandle(onBack, () => () => {
    if (savingPhoto.current) return true
    if (!edit) {
      if (!templates) return false
      if (!templateBack.current?.()) {
        showTemplates(undefined)
        fromTemplate.current = undefined
      }
      return true
    }
    if (!equalBot(original.current ?? fromTemplate.current ?? empty, edit)) {
      discard(() => choose())
    } else choose()
    return true
  })
  if (templates && !edit) {
    return (
      <TemplateLibrary
        selection={templates}
        back={templateBack}
        change={showTemplates}
        choose={(bot) => {
          fromTemplate.current = bot
          choose(bot)
        }}
      />
    )
  }
  const bots = Object.values(state.bots)
  const matches = (name: string) => name.toLowerCase().includes(q.trim().toLowerCase())
  const imported = sources.filter((s) => !s.local && matches(s.role.name))
  const grouped = Array.from(new Set(imported.map((x) => x.book))).map((book) => ({
    book,
    items: imported.filter((x) => x.book === book),
  }))
  const source = (b: PhoneBot) => sources.find((s) => s.local?.id === b.id)
  function summary(b: PhoneBot) {
    const remote = source(b)
    const count = state.history.filter((h) => h.bot === b.id).length
    const prefix = b.paused ? tr("已暂停","Paused") : tr(`${count} 个话题`, `${count} ${count === 1 ? "chat" : "chats"}`)
    const detail = remote
      ? remote.review
        ? tr("有新版待确认","Update available")
        : b.origin?.version !== remote.role.blob
          ? tr("角色独立","Separate role")
          : b.origin?.follow
            ? tr("已同步","Synced")
            : tr("本机副本","Local copy")
      : ''
    return remote
      ? [prefix, remote.book.label, detail].join(' · ')
      : prefix + '  ·  ' + (b.role.slice(0, 72) || tr("未设置角色","No role yet"))
  }
  const filtered = bots.filter((b) => b.name.toLowerCase().includes(q.trim().toLowerCase()))
  return (
    <ReturnList
      key={edit ? 'editor' : 'bots'}
      style={edit ? { width: '100%', alignSelf: 'center', maxWidth: 760 } : undefined}
      position={edit ? undefined : previousList}
      keyboardShouldPersistTaps="handled"
      contentContainerStyle={{ paddingHorizontal: 16, paddingTop: 14, paddingBottom: edit ? 24 : 102, gap: 10 }}
    >
      {edit ? (
        <>
          <View style={row}>
            <Text style={{ fontSize: 18, color: c.text, fontWeight: '600', flex: 1 }}>
              {edit.id ? edit.name : tr("创建数字员工","New Bot")}
            </Text>
            {!!edit.id && (
              <Icon
                label={tr("删除","Delete")}
                icon={Trash2}
                color={c.danger}
                onPress={() =>
                  ask(tr(`删除「${edit.name}」？`, `Delete “${edit.name}”?`), tr("移除角色、记忆与事项。已有聊天保留为只读。","Remove the role, memory and tasks. Existing chats stay read-only."), [
                    { text: tr("取消","Cancel") },
                    {
                      text: tr("删除","Delete"),
                      style: 'destructive',
                      onPress: () =>
                        void run('delete', edit).then((ok) => {
                          if (ok) {dropBotPhoto(original.current?.portrait);choose()}
                        }),
                    },
                  ])
                }
              />
            )}
          </View>
          <Segments variant="pill" noMargin index={tab}
            items={[tr("角色","Role"), tr("记忆","Memory"), tr("事项","Tasks")]}
            onChange={index=>{ Keyboard.dismiss(); switchTo(index) }}/>
          {tab === 0 && (
            <>
              <BotPortrait bot={edit} change={(art)=>{
                if(savingPhoto.current){dropBotPhoto(art.portrait);return}
                discardPhoto()
                staged.current=art.portrait
                set(previous=>previous?{...previous,...art}:previous)
              }}/>
              <Field label={tr("名称","Name")}
                placeholder={tr("给 Bot 起个名字","Name your Bot")}
                placeholderTextColor={c.mute}
                value={edit.name}
                onChangeText={(name) => set({ ...edit, name })}
                maxLength={32}
              />
              <Field label={tr("角色指令","Role instructions")}
                multiline
                textAlignVertical="top"
                placeholder={tr("职责、工作方法与回答方式","Responsibilities, workflow and response style")}
                placeholderTextColor={c.mute}
                maxLength={12000}
                style={{minHeight:122,maxHeight:248}}
                value={edit.role}
                onChangeText={(role) => set({ ...edit, role })}
              />
              <View style={[row, { justifyContent: 'space-between' }]}>
                <Text style={{ color: c.text }}>{tr("启用员工","Enable Bot")}</Text>
                <Toggle
                  accessibilityLabel={tr("启用数字员工","Enable Bot")}
                  value={!edit.paused}
                  onValueChange={(v) => set({ ...edit, paused: !v })}
                />
              </View>
            </>
          )}
          {tab === 1 && (
            <>
              <Text style={{ color: c.sub }}>{tr("只随这位员工的对话发送给所选模型。请勿写入密钥。","Only shared with the chosen model in this Bot’s chats. Do not include keys.")}</Text>
              <Field
                multiline
                placeholder={tr("写下偏好或工作背景","Preferences or work context")}
                placeholderTextColor={c.mute}
                style={{minHeight:140,maxHeight:248}}
                textAlignVertical="top"
                maxLength={12000}
                value={edit.memory}
                onChangeText={(memory) => set({ ...edit, memory })}
              />
            </>
          )}
          {tab === 2 && (
            <>
              <Text style={{ color: c.sub }}>{tr("每行一项，点按下方项目勾选。事项只保存在本机。","One item per line. Tap below to check off. Tasks stay on this device.")}</Text>
              <Field
                multiline
                placeholder={tr("整理本周进度","Review this week’s progress")}
                placeholderTextColor={c.mute}
                textAlignVertical="top"
                style={{minHeight:80,maxHeight:248}}
                value={edit.items}
                maxLength={2000}
                onChangeText={(items) => set({ ...edit, items })}
              />
              <Group>
                {edit.items.split('\n').map((name, i, all) =>
                  name.trim() ? (
                    <Item
                      key={i}
                      title={name.replace(/^✓ /, '')}
                      icon={name.startsWith('✓ ') ? Check : ListTodo}
                      onPress={() => {
                        all[i] = name.startsWith('✓ ') ? name.slice(2) : '✓ ' + name
                        set({ ...edit, items: all.join('\n').slice(0, 2000) })
                      }}
                    />
                  ) : null,
                )}
              </Group>
            </>
          )}
          {!!source(edit) && tab < 2 && (
            <Group>
              <Item
                icon={BookOpen}
                title={tab === 1 ? tr("查看电脑 Bot 记忆","View computer Bot memory") : tr("查看已同步的角色","View synced role")}
                sub={
                  tab === 0
                    ? edit.role !== original.current?.role || edit.name !== original.current?.name
                      ? tr("保存后暂停跟随，保留手机改动","Save local edits and pause role sync")
                      : summary(edit)
                    : tr("可单独追加到手机记忆","Append to phone memory separately")
                }
                disabled={tab === 1 && !source(edit)?.memory}
                onPress={() => {
                  const r = source(edit)
                  if (!r) return
                  if (!equalBot(edit, original.current))
                    return ask(tr("请先保存修改","Save changes first"), tr("保存后再查看电脑资料。","Save before viewing the computer copy."), [{ text: tr("好","OK") }])
                  const inspect = tab === 1 ? r.memory : r.role
                  if (inspect) {
                    choose()
                    showItem?.(r.book.device, inspect.key)
                  }
                }}
              />
            </Group>
          )}
          <Button
            label={edit.id ? tr("保存修改","Save changes") : tr("创建员工","Create Bot")}
            disabled={!edit.name.trim()}
            onPress={() =>
              void saveEdit(edit).then((ok) => {
                if (ok) {
                  fromTemplate.current = undefined
                  showTemplates(undefined)
                  choose()
                }
              })
            }
          />
          {!!edit.id && !edit.paused && (
            <Button
              variant="secondary"
              icon={MessageSquarePlus}
              label={tr("另开话题","New topic")}
              onPress={() =>
                void saveEdit(edit).then((ok) => {
                  if (ok) void run('new', edit)
                })
              }
            />
          )}
        </>
      ) : (
        <>
          <PlainList>
            <View style={[row, { gap: 9 }]}>
              <TextInput
                style={[
                  field,
                  {
                    flex: 1,
                    borderRadius: corners.dialog,
                    backgroundColor: c.surface,
                    borderWidth: 0,
                    paddingHorizontal: 16,
                  },
                ]}
                placeholder={tr("搜索数字员工","Find a Bot")}
                placeholderTextColor={c.mute}
                value={q}
                onChangeText={search}
              />
              <Icon icon={Plus} label={tr("创建数字员工","New Bot")} circle color={c.blue} onPress={() => choose(empty)} />
            </View>
            <TemplateEntry open={() => {
              Keyboard.dismiss()
              showTemplates({ query: '', category: 'all' })
            }} />
            <Group title={tr("本机","On device")}>
              <Item title={tr("普通聊天","Regular chat")} icon={User} onPress={() => void run('new', empty)} />
              {filtered.map((b) => (
                <Item
                  key={b.id}
                  title={b.name}
                  sub={summary(b)}
                  leading={<LivingBot staticFace size={35} mascot={b.mascot} portrait={b.portrait}/>}
                  right={
                    source(b)?.review ? (
                      <Pressable
                        accessibilityRole="button"
                        accessibilityLabel={tr(`对比${b.name}的新版`, `Compare the new version of ${b.name}`)}
                        onPress={() => {
                          const s = source(b)
                          if (s) showItem?.(s.book.device, s.role.key)
                        }}
                        style={({ pressed }) => ({
                          minHeight: 44,
                          minWidth: 60,
                          alignItems: 'center',
                          justifyContent: 'center',
                          opacity: pressed ? 0.55 : 1,
                        })}
                      >
                        <Text style={{ color: c.blue, fontWeight: '600' }}>{tr("对比","Compare")}</Text>
                      </Pressable>
                    ) : (
                      <Icon label={tr("编辑","Edit") + b.name} icon={Pencil} onPress={() => choose(b)} />
                    )
                  }
                  onPress={() => (b.paused ? choose(b) : void run('open', b))}
                  long={() => choose(b)}
                />
              ))}
              {q && !filtered.length && !imported.length && <Item title={tr("没有匹配的员工","No matching Bots")} />}
            </Group>

            {grouped.map(({ book, items }) => (
              <Group key={book.device} title={tr("来自 ","From ") + book.label}>
                {items.map(({ role, review, memory }) => (
                  <Item
                    key={role.key}
                    icon={Bot}
                    title={role.name}
                    sub={review ? tr("有新版待确认","Update available") : memory ? tr("可离线查看 · 记忆独立保存","Available offline · Separate memory") : tr("可离线查看","Available offline")}
                    onPress={() => showItem?.(book.device, role.key)}
                  />
                ))}
              </Group>
            ))}
            {library && (
              <Group>
                <Item
                  icon={BookOpen}
                  title={sources.length ? tr("管理已同步的 Bots","Manage synced Bots") : tr("从电脑导入 Bots","Import Bots from computer")}
                  onPress={library}
                />
              </Group>
            )}
          </PlainList>
          <Text style={{ color: c.sub, fontSize: 13, lineHeight: 19 }}>
            {tr("当前模型 ·","Current model · ")} {state.model}{tr("。每位员工有独立的角色和记忆，点按名字继续会话。",". Each Bot has its own role and memory. Tap a name to resume.")}
          </Text>
        </>
      )}
    </ReturnList>
  )
}
