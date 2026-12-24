import { corners } from './corners'
import { MotionPress as Pressable } from './phoneMotion'
import { useCallback, useContext, useLayoutEffect, useEffect, useMemo, useRef, useState } from 'react'
import {
  Animated,
  AppState,
  Keyboard,
  StyleSheet,
  Linking,
  Platform,
  ScrollView,
  Share,
  Text,
  TextInput,
  View,
} from 'react-native'
import { useFocusEffect } from '@react-navigation/native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { useKeyboardOpen } from './keyboardView'
import { LocalTabs } from './phoneContext'
import * as Picker from 'expo-image-picker'
import * as Documents from 'expo-document-picker'
import * as Clipboard from 'expo-clipboard'
import {
  Sparkles,
  Bot,
  ShieldCheck,
  ListChecks,
  CalendarDays,
  Check,
  ChevronRight,
  Cloud,
  Copy,
  FileText,
  Image as Photo,
  MapPin,
  Mic,
  Monitor,
  Plus,
  Share2,
  Smartphone,
  SquarePen,
  Settings,
  WandSparkles,
} from 'lucide-react-native'
import { appleDevice, cancelDictation, dictation, type AppleProfile } from '../system'
import { AppleModelSheet } from './appleModelSheet.ios'
import { appleGroups, appleModels, applePlanningRoute, type ApplePlanningRoute } from './appleModelLibrary'
import { ModelSettings, RolePicker } from './modelRoleList'
import { deviceChoices, deviceSelection } from './appleDecision'
import { decisionOnly, groupName, type ModelRole } from './modelRoles'
import { appleContent, appleMap, systemTime, type AppleAction, type SystemActions } from './appleTask'
import { SystemCard } from './appleSystemCard.ios'
import { reserveSystemAction, settleSystemAction } from './appleSystemActions'
import { appleRequest, appleSpeechOrigin, canSpeakToModel, localChangeInput, modelScope, prepareAppleChange, prepareAppleTurn, type AppleDictation, type AppleSource, type AppleTurn } from './appleTurn'
import { useDirectory, useFlow } from './flow'
import { historyPanel } from './adaptive'
import { WorkspaceIndex } from './workspaceIndex'
import { ComputerHome, type ComputerActions } from './computerHome'
import { Computers, type ComputerLink } from './phoneComputers'
import { homeFor, launchPhone, rootTab } from './phonePlaces'
import { mobile } from '../core'
import { getComposeMemory } from './composeMemory'
import { resolvePhoneDestination } from './routes'
import { readPerformance } from './replyStats'
import { Button, Row, Sheet, Txt, styles, useKit, useWindowMetrics } from './kit'
import { localSeed } from './projectBrief'
import { appleStarters } from './starterPrompts'
import { randomUUID } from 'expo-crypto'
import { useAppleShelf } from './appleShelf.ios'
import { ShortcutSheet } from './appleShortcutSheet.ios'
import { shortcutAvailable, shortcutReturns, shortcutList, shortcutURL, type ShortcutReceipt } from './appleShortcut'
import { acceptShortcut, reserveShortcut } from './appleShortcutRuns'
import { appleRevisionInput, usesAnswer } from './appleRevision'
import { appleEfforts, type AppleThread } from './applePreferences'
import { assistantPolicy, currentMapTargets, selectedReply, type ApplePlanIssue } from './appleAssistant'
import { usePrompt } from './prompts'
import { PhonePane, usePhonePane } from './phonePane'
import { ChatHeader, type MenuChoice } from './phoneMenus'
import { TaskList } from './phoneSchedules'
import { approvalLabels } from './phoneIntent'
import { Composer, Start, Message, settingsColumn, Group, Item, row, Top } from './phoneKit'
import { AppleDrawer } from './appleDrawer.ios'
import { useLibrary } from './libraryBrowser'
import { useDesktopCopies } from './desktopCopies'
import { CloudDownload } from 'lucide-react-native'
import { ReturnList } from './phoneForms'
import { AppleFollowUps, AppleSteering, appleModelStep, followUpRoute, type AppleLine } from './appleFollowUps'
import { ModelIssue, modelIssue } from './modelIssue'
import { PendingMessages, type PendingChoice, type PendingLine } from './phoneFollowUps'
import { FollowUpChoices, GeneralSettings } from './phonePreferences'
import type {BotWrite} from '../core/libraryBots'
import { BookOpen as LibraryBook, Brain as PhoneMemory } from 'lucide-react-native'
import { BotDesk, ThemeGallery } from './phoneWorkspace'
import { SkillLibrary } from './skillLibrary'
import { enabledSkills, skillDraft } from './phoneSkills'
import { withFormat } from './skillRecipes'
import { displayChange } from './replyState'
import { AppleLocalIssue, localAppleReply, shorterAppleTurn } from './appleRecovery'
import { present } from './phoneVisual'
import { NavPill } from './phoneDock'
import { navOnLeft, effortPicker, type PhonePage } from './phoneSelection'
import type { PhoneBot, PhoneSkill, ToolEvent } from '../../modules/kivio-agent'
import { appendShortcutText, intentDrafts, voiceLaunch } from './intentDrafts'

type Pending = 'voice' | 'image' | 'document' | 'model' | 'event'
type Menu = 'input' | 'source' | 'followUp'
const calendarAvailable = Number.parseInt(String(Platform.Version), 10) >= 17

function ActionRow({
  item,
  applied,
  receipt,
  reserved,
  disabled,
  press,
}: {
  item: AppleAction
  applied: boolean
  receipt?: ShortcutReceipt
  reserved:boolean
  disabled: boolean
  press: () => void
}) {
  const { c, zh, t } = useKit()
  if(item.kind==='reminder' || item.kind==='sms')
    return <SystemCard {...{item,applied,reserved,disabled,press}}/>
  if (item.kind === 'shortcut') {
    const sent = receipt?.state === 'waiting'
    const done = applied || receipt?.state === 'returned'
    const status = done ? t('已收到返回','Returned') :
      sent ? t('已交给快捷指令，尚未收到回执','Handed off · No response yet') :
      receipt?.state === 'cancelled' ? t('已取消 · 重新运行','Cancelled · Run again') :
      receipt?.state === 'failed' ? t('运行失败 · 重试','Failed · Retry') :
      disabled ? t('当前不可用','Unavailable') : t('运行快捷指令','Run shortcut')
    return <Pressable accessibilityRole="button" accessibilityLabel={[item.name,item.text,status].filter(Boolean).join(' ')}
      disabled={disabled||sent||done} onPress={press}
      style={({pressed})=>[styles.row,{padding:14,gap:12,borderRadius:corners.card,
        backgroundColor:pressed?c.hover:c.card,borderWidth:1,borderColor:c.border}]}>
      <View style={[styles.centered,{backgroundColor:done?c.successSoft:c.soft,borderRadius:corners.inset,width:38,height:38}]}>
        {done?<Check size={20} color={c.success}/>:<WandSparkles size={20} color={c.accent}/>}
      </View>
      <View style={{flex:1,gap:4}}>
        <Txt kind="label">{item.name}</Txt>
        {!!item.text&&<Text style={{color:c.text}}>{item.text}</Text>}
        {!!receipt?.output&&<Text selectable style={{color:c.text,fontSize:15,lineHeight:21}}>{receipt.output}</Text>}
        <Txt kind="meta" style={{color:done?c.success:sent||disabled?c.secondary:c.accent}}>{status}</Txt>
      </View>
      {!done&&!sent&&!disabled&&<ChevronRight size={18} color={c.muted}/>}
    </Pressable>
  }
  const Icon = applied ? Check : item.kind === 'event' ? CalendarDays : item.kind === 'map' ? MapPin : Monitor
  const title =
    item.kind === 'event'
      ? item.title
      : item.kind === 'map'
        ? item.place
        : t('交给电脑', 'Continue on computer')
  const detail =
    item.kind === 'event'
      ? systemTime(item.start, zh, item.end) + (item.location ? '  ·  ' + item.location : '')
      : item.kind === 'map'
        ? t('在地图中查看', 'Open in Maps')
        : t('选择项目并核对草稿', 'Choose a project and review')
  const label = applied
    ? item.kind === 'map'
      ? t('已打开地图', 'Maps opened')
      : t('日程已保存', 'Event saved')
    : item.kind === 'event'
      ? t('在日历中确认', 'Review in Calendar')
      : detail
  return (
    <Pressable
      accessibilityLabel={[label, title, item.kind === 'event' ? detail : ''].join(' ').trim()}
      accessibilityRole="button"
      disabled={disabled || applied}
      onPress={press}
      style={({ pressed }) => [
        styles.row,
        {
          padding: 14,
          gap: 12,
          backgroundColor: pressed ? c.hover : c.card,
          borderRadius: corners.card,
          borderWidth: 1,
          borderColor: c.border,
        },
      ]}
    >
      <View
        style={[
          styles.centered,
          { backgroundColor: applied ? c.successSoft : c.soft, borderRadius: corners.inset, width: 38, height: 38 },
        ]}
      >
        <Icon size={20} color={applied ? c.success : c.accent} />
      </View>
      <View style={{ flex: 1, gap: 3 }}>
        <Txt kind="label">{title}</Txt>
        <Txt kind="meta" style={{ color: applied ? c.success : c.secondary }}>
          {applied ? label : detail}
        </Txt>
      </View>
      {!applied && <ChevronRight size={18} color={c.muted} />}
    </Pressable>
  )
}

export function AppleTools({
  draftTicket,
  voiceTicket,
  scheduleId,
  standalone = false,
}: {
  draftTicket?: number
  voiceTicket?: number
  scheduleId?: string
  standalone?: boolean
}) {
  const insets = useSafeAreaInsets()
  const keyboard = useKeyboardOpen()
  const [awake, wake] = useState<number>()
  const { t, c, zh, notice, reduceMotion, feedback } = useKit()
  const { height, width: windowWidth, fontScale } = useWindowMetrics()
  const { open, back, tab } = useFlow()
  const { hosts } = useDirectory()
  const [text, changeText] = useState('')
  const editor = useRef('')
  const spokenDraft = useRef<AppleDictation | undefined>(undefined)
  const edit = useCallback((next:string) => {
    spokenDraft.current = undefined
    editor.current = next
    changeText(next)
  },[])
  const [source, attach] = useState<AppleSource>()
  const [configuring, configure] = useState<false | 'groups' | ModelRole>(false)
  const assigning = useRef(false)
  const [profile, setProfile] = useState<AppleProfile>({ support: 'unavailable' })
  const [local, state] = useState<boolean>()
  const [ready, loaded] = useState(false)
  const [menu, show] = useState<Menu>()
  const [visible, display] = useState(false)
  const [answer, inspect] = useState('')
  const [busy, setBusy] = useState<Pending>()
  const afterClose = useRef<(() => void) | undefined>(undefined)
  const pending = useRef<Pending | undefined>(undefined)
  const generation = useRef(0)
  const initialized = useRef<number | undefined>(undefined)
  const log = useRef<React.ComponentRef<typeof ScrollView>>(null)
  const online = profile.enabled === 'yes' && !!profile.model
  const available = ready && local !== undefined && (local || online)
  const { change, settings: theme } = useKit()
  const ask = usePrompt()
  const input = useRef<React.ComponentRef<typeof TextInput>>(null)
  const computerActions: ComputerActions = useRef(null)
  const [scheduleFocus, openSchedule] = useState(scheduleId)
  const [screen, navigate] = useState<PhonePage | 'Skills' | 'Theme' | 'Tasks' | 'Connections'>(() =>
    scheduleId ? 'Tasks' : standalone && voiceTicket===undefined && draftTicket===undefined ? rootTab(launchPhone(theme.resume,theme.phoneHome)) : 'Home'
  )
  const [parent, returnTo] = useState<PhonePage>('Home')
  const [subMenu, anchor] = useState<'mode' | 'access' | 'model' | null>(null)
  const [unfold, expandDock] = useState(false)
  const [typing, focus] = useState(false)
  const [editing, editBot] = useState(false)
  const botBack = useRef<() => boolean>(null)
  const settingsPosition = useRef(0)
  const skillBack = useRef<() => boolean>(null)
  const [manual, choose] = useState<{ key: string; scope: string; id: string }>()
  const [draft, prepare] = useState<PhoneSkill>()
  const persona = modelScope(profile)
  const shelf = useAppleShelf(persona)
  const { turns, update, scope, book, bot, prefs } = shelf
  const [shortcutsOpen,showShortcuts] = useState(false)
  const [localActions,availability]=useState<SystemActions>({})
  useEffect(()=>{
    let active=true
    const refresh=()=>void appleDevice.localActions().then(value=>{if(active)availability(value)}).catch(()=>{})
    refresh()
    const sub=AppState.addEventListener('change',next=>{if(next==='active')refresh()})
    return ()=>{active=false;sub.remove()}
  },[])
  const registered = useMemo(() => shortcutList(prefs.shortcuts),[prefs.shortcuts])
  const {ready:shelfReady,commit} = shelf
  useEffect(()=>{
    if(!shelfReady)return
    return shortcutReturns.attach(receipt=>{
      void commit(s=>acceptShortcut(s,receipt,Date.now()))
    })
  },[shelfReady,commit])
  const chosen =
    manual?.scope === scope && manual.key === shelf.key
      ? enabledSkills(book, zh).find((x) => x.id === manual.id)
      : undefined
  const activeTab = screen === 'Skills' || screen === 'Theme' || screen==='Tasks' || screen==='Connections' ? null : screen
  const [sidebarCollapsed, collapseSidebar] = useState(false)
  const sidebarSize = standalone ? historyPanel(windowWidth - insets.left - insets.right, height, fontScale) : 0
  const indexVisible = screen === 'Workspace' && !!hosts.length
  const pinned = indexVisible || (screen === 'Home' && !sidebarCollapsed) ? sidebarSize : 0
  const pane = usePhonePane(screen === 'Home' && !subMenu && !menu && !unfold && !busy, () => {
    Keyboard.dismiss()
    expandDock(false)
  }, pinned ? pinned + insets.left : 0)
  const resetUI = () => {
    anchor(null)
    expandDock(false)
    Keyboard.dismiss()
    focus(false)
    pane.close()
  }
  const go = (target: typeof screen) => {
    resetUI()
    if(target==='Skills'||target==='Theme'||target==='Tasks'||target==='Connections'){
      if(activeTab)returnTo(activeTab)
    } else if(standalone && theme.resume && theme.phoneHome!==homeFor[target]){
      change({phoneHome:homeFor[target]})
    }
    navigate(target)
  }
  const localTabs = useContext(LocalTabs)
  useLayoutEffect(() => {
    if (!standalone || !localTabs) return
    localTabs.current = go
    return () => { if (localTabs.current === go) localTabs.current=null }
  })
  useEffect(() => {
    if (!scheduleId) return
    navigate('Tasks')
    openSchedule(scheduleId)
  }, [scheduleId])
  const skills = (row?: PhoneSkill) => {
    prepare(row)
    go('Skills')
  }
  const switchTo = (target: PhonePage) => {
    go(target)
  }
  const chooseSkill = (row?: PhoneSkill) => {
    if (shelf.readonly || busy) return notice(t('请先新建对话', 'Start a new chat first'))
    choose(row ? { key: shelf.key, scope, id: row.id } : undefined)
    if (row?.starter && !text.trim()) edit(row.starter)
    go('Home')
    requestAnimationFrame(() => input.current?.focus())
  }
  const strength = appleEfforts(profile)
  const selectedEffort = strength.values.includes(prefs.levels[persona]) ? prefs.levels[persona] : ''
  const effort = effortPicker({ ...strength, selected: selectedEffort }, (value) => {
    void shelf.commit((p) => ({ ...p, levels: { ...p.levels, [persona]: value } }))
  }, zh)
  const level = prefs.approval
  const approvalNames = approvalLabels(t)
  const setApproval = (value: typeof level) => {
    const submit = () => void shelf.commit((p) => ({ ...p, approval: value }))
    if (value !== 'full' || value === level) return submit()
    ask(
      t('开启完全访问？', 'Allow full access?'),
      t(
        '明确要求的单个地图查询会直接打开。日程、发送附件和电脑操作仍需确认。',
        'Single requested map lookups will open immediately. Calendar, attachments and computer actions still need confirmation.',
      ),
      [
        { text: t('取消', 'Cancel'), style: 'cancel' },
        { text: t('开启', 'Allow'), onPress: submit },
      ],
    )
  }
  const followMode = theme.followUp ?? 'queue'
  const route = followUpRoute(shelf.key, scope, level)
  const liveRoute = useRef(route)
  liveRoute.current = route
  const [outbox] = useState(() => new AppleFollowUps())
  const [lines, reflect] = useState(outbox.lines)
  const [working, showRequest] = useState<{question:string; file?:string; id:number}>()
  const active = useRef<{route:string; question:string; fromQueue:boolean;revision:boolean; locked:boolean; spoken?:AppleDictation; steering?:AppleSteering} | undefined>(undefined)
  const recover = useCallback(() => {
    const sent = active.current
    active.current = undefined
    showRequest(undefined)
    outbox.pause()
    if (!sent || sent.revision || sent.locked) return
    // The next draft belongs to the user. Preserve it even if the original request
    // fails while they are typing, or the conversation loses focus.
    if (sent.fromQueue || sent.route !== liveRoute.current) outbox.retainDraft(sent.route, sent.question)
    else {
      outbox.retainDraft(sent.route, editor.current)
      edit(sent.question)
      spokenDraft.current = sent.spoken
    }
    reflect(outbox.lines)
  }, [outbox, edit])
  const current = turns[turns.length - 1]
  const empty = !current
  const waiting = busy === 'model' || busy === 'voice'
  const dirty = !!text.trim() || !!source
  const output = (answer || (current ? present(current.reply.text, false, current.marked,current.servings).plain : text)).trim()

  const provider = online
    ? profile.model!
    : local
      ? t('Apple 智能', 'Apple Intelligence')
      : t('未配置', 'Not configured')
  const expand = (kind: Menu, body = '') => {
    Keyboard.dismiss()
    inspect(body)
    show(kind)
    display(true)
  }
  const dismiss = (then?: () => void) => {
    afterClose.current = then
    display(false)
  }
  const dismissed = () => {
    const then = afterClose.current
    afterClose.current = undefined
    show(undefined)
    inspect('')
    then?.()
  }
  const settings = () => {
    if (profile.support === 'rust') configure('groups')
    else notice(t('本机模型不可用，请检查 Apple 智能。', 'Check Apple Intelligence availability.'))
  }
  useEffect(() => {
    if (draftTicket === undefined || initialized.current === draftTicket) return
    initialized.current = draftTicket
    const incoming = intentDrafts.takeForDevice(draftTicket)
    if (!incoming) return notice(t('这条任务已过期，请重新起草。', 'This task expired. Please prepare it again.'))
    const draft = outbox.receiveDraft(route, incoming,
      !!(pending.current || editor.current.trim() || source || chosen || menu || configuring))
    if (draft) edit(draft)
    else {
      reflect(outbox.lines)
      notice(t('快捷指令已保留为单独的草稿。', 'Saved the shortcut as a separate draft.'))
    }
  }, [draftTicket, route, outbox, source, chosen, menu, configuring, edit, t, notice])

  useFocusEffect(
    useCallback(() => {
      let live = true,
        revision = 0
      const refresh = async () => {
        const id = ++revision
        const [p, value] = await Promise.all([
          appleDevice.profile().catch((): AppleProfile => ({ support: 'unavailable' })),
          appleDevice.state().catch(() => 'unavailable'),
        ])
        if (!live || revision !== id) return
        setProfile(p)
        state(value === 'available')
        loaded(true)
      }
      void refresh()
      const unsubscribe = voiceLaunch.subscribe(wake)
      const sub = AppState.addEventListener('change', (v) => {
        if (v === 'active') void refresh()
      })
      return () => {
        live = false
        sub.remove()
        unsubscribe()
        ++generation.current
        if (pending.current === 'voice') void cancelDictation().catch(() => {})
        if (pending.current === 'model') void appleDevice.cancel().catch(() => {})
        pending.current = undefined
        recover()
        afterClose.current = undefined
        setBusy(undefined)
        loaded(false)
      }
    }, []),
  )

  const start = (kind: Pending) => {
    Keyboard.dismiss()
    setBusy(kind)
    pending.current = kind
    return ++generation.current
  }
  const finish = (id: number) => {
    if (generation.current !== id) return
    pending.current = undefined
    setBusy(undefined)
  }
  const stop = () => {
    if (pending.current === 'voice') void cancelDictation().catch(() => {})
    if (pending.current === 'model') void appleDevice.cancel().catch(() => {})
    if (pending.current === 'model') recover()
    finish(++generation.current)
  }
  const pick = async (kind: 'image' | 'document') => {
    if (pending.current) return
    const id = start(kind)
    try {
      let label: string, body: string | undefined
      if (kind === 'image') {
        const photo = await Picker.launchImageLibraryAsync({
          mediaTypes: ['images'],
          allowsMultipleSelection: false,
          quality: 1,
          preferredAssetRepresentationMode: Picker.UIImagePickerPreferredAssetRepresentationMode.Compatible,
        })
        if (photo.canceled || id !== generation.current) return
        label = t('图片文字', 'Photo text')
        body = await appleDevice.recognize(photo.assets[0].uri)
      } else {
        const doc = await Documents.getDocumentAsync({
          multiple: false,
          copyToCacheDirectory: true,
          type: ['application/pdf', 'text/plain', 'text/markdown', 'text/csv', 'application/json'],
        })
        if (doc.canceled || id !== generation.current) return
        label = doc.assets[0].name
        body = await appleDevice.document(doc.assets[0].uri)
      }
      if (!body?.trim()) throw Error('empty')
      if (id === generation.current) attach({ label, body, image: kind === 'image' })
    } catch {
      if (generation.current === id)
        notice(
          kind === 'image'
            ? t('没有识别到文字，请换一张清晰的图片。', 'Choose a clear image with text.')
            : t(
                '请选择可复制文字的文稿，最多 24 页、12000 字。',
                'Choose a text PDF or document up to 24 pages and 12,000 characters.',
              ),
        )
    } finally {
      finish(id)
    }
  }
  const bottom = () => requestAnimationFrame(() => log.current?.scrollToEnd({ animated: !reduceMotion }))
  const submit = async (question: string, approved = false, revision?:AppleTurn, queued?:AppleLine, automatic = false) => {
    if (liveRoute.current!==route || (queued && (queued.route!==route || !outbox.lines.includes(queued)))) return
    if (assigning.current || pending.current || (!source && !question.trim()) || !shelf.ready || shelf.readonly) return
    Keyboard.dismiss()
    if (!queued && !revision && !source && ['/skills', '/技能', '/'].includes(question.trim().toLowerCase())) {
      edit('')
      skills()
      return
    }
    if (!available) {
      settings()
      return
    }
    if (!approved && (level === 'always' || (source && online) || (revision && usesAnswer(revision)))) {
      ask(
        online ? t('提交给模型？','Ask the model?') : t('在本机处理？','Process on this device?'),
        (online ? provider : t('在设备上处理', 'On this device')) + (source ? ' · ' + source.label : '')+
        (revision&&usesAnswer(revision)?t('\n只改写已有回答，不重复执行操作。','\nOnly the previous answer will be rewritten. No actions will run.'):''),
        [
          { text: t('取消', 'Cancel'), style: 'cancel' },
          { text: t('继续','Continue'), onPress: () => void submit(question, true, revision, queued) },
        ],
      )
      return
    }
    const turn = revision?appleRevisionInput(turns,revision,scope):prepareAppleTurn(question, source, scope, current, turns)
    if (!turn) return notice(t('内容太长，请缩短文字再发送。', 'Shorten the input and try again.'))
    const id = start('model'),
      began = Date.now()
    const record = Math.max(began, (current?.id ?? 0) + 1)
    const spoken = !revision && !queued && !source
      ? appleSpeechOrigin(spokenDraft.current, route, editor.current, question) : undefined
    outbox.begin(automatic)
    reflect(outbox.lines)
    if (queued) {
      outbox.remove(queued.id)
      reflect(outbox.lines)
    } else if (!revision) edit('')
    const steering = !source && !revision ? new AppleSteering(() => appleDevice.cancel()) : undefined
    active.current = {route,question,fromQueue:!!queued,revision:!!revision,locked:false,spoken:spoken && {route,kind:spoken},steering}
    showRequest({question, file: source?.label, id: record})
    let payload = turn.input
    let instruction = revision ? appleRequest(revision) : question.trim()
    let changed = false
    let requestVersion = 0
    let shortened = false
    let contextExcerpt = 'excerpt' in turn && !!turn.excerpt
    bottom()
    try {
      const plan = turn.mode === 'plan'
      const expected = {
        ...profile,
        effort: selectedEffort,
        nested: strength.nested ? ('yes' as const) : ('no' as const),
      }
      let excerpt=false
      let performance: AppleTurn['performance']
      const call = async (explicit: PhoneSkill | undefined, model: ApplePlanningRoute, repair?: ApplePlanIssue) => {
        const version = requestVersion
        // For an explicitly pinned chat profile the bridge checks both
        // profile IDs. One normal call handles planning and the answer.
        const decision = model === 'planner' || model === 'classifier'
        const local = !revision && !source && !explicit ? localActions : {}
        const policy = assistantPolicy(turn.mode, calendarAvailable, book, bot, explicit, online, prefs.memory, decision,
          !revision && !source ? registered : [],local,instruction,active.current?.spoken?.kind,
          source && !revision ? (source.image ? 'photo' : 'document') : undefined, repair, changed)
        excerpt=excerpt||policy.excerpt
        const request = decision || (changed && repair) ? instruction
          : changed && !online ? localChangeInput(payload, instruction) : payload
        const options = model === 'classifier'
          ? deviceChoices(policy.choices, policy.shortcuts) : undefined
        const response = online ? await appleDevice.online(request,
          options ? JSON.stringify(options) : policy.system, model !== 'chat', expected) : undefined
        if (version !== requestVersion) throw Error('superseded')
        if (response) {
          const envelope = JSON.parse(response)
          const issue = modelIssue(envelope?.error)
          if (issue) throw issue
          performance = readPerformance(envelope?.performance)
        }
        const raw = online ? appleContent(response) : await localAppleReply(request,
          (text) => plan ? appleDevice.plan(text, policy.system, policy.material) : appleDevice.process(text, turn.mode),
          () => {
            if (!plan || source || revision || repair || shortened || generation.current !== id ||
                version !== requestVersion || !active.current || liveRoute.current !== route ||
                AppState.currentState !== 'active') return
            const compact = shorterAppleTurn(payload, instruction, changed)
            if (compact) {
              shortened = true
              contextExcerpt = true
            }
            return compact
          })
        if (version !== requestVersion) throw Error('superseded')
        if (!raw) throw Error('invalid')
        if (options) return deviceSelection(raw, options, policy.choices, policy.shortcuts, instruction)
        return selectedReply(raw, turn.mode, calendarAvailable, policy.choices, policy.shortcuts, instruction,local,policy.templates,policy.material)
      }
      const integrate = () => {
        if (source || revision || route !== liveRoute.current || !active.current)
          return false
        const next = outbox.integrateChange(route, question)
        if (!next) return false
        // No tools have run yet. Re-plan the corrected plain-text request
        // before exposing an out-of-date result or opening a map.
        const corrected = prepareAppleChange(next, scope, current, turns)
        if (!corrected) throw Error('invalid')
        question = next.draft
        instruction = next.request
        changed = true
        requestVersion++
        shortened = false
        performance = undefined
        payload = corrected.input
        contextExcerpt = !!corrected.excerpt
        active.current.question = question
        active.current.spoken = undefined
        showRequest({question, id: record})
        reflect(outbox.lines)
        return true
      }
      const resolve = async () => {
        const currentRequest = () => generation.current === id && !!active.current && liveRoute.current === route
        const foreground = () => AppState.currentState === 'active'
        const model = applePlanningRoute(profile, {
          mode: turn.mode, attachment: !!source, revision: !!revision, manualSkill: !!chosen,
          spoken: !!active.current?.spoken, hasContext: changed || payload !== instruction,
        })
        const separate = model === 'planner' || model === 'classifier'
        const step = await appleModelStep(() => call(chosen, model), currentRequest, integrate,
          separate ? () => {
            if (!foreground()) throw Error('inactive')
            return call(chosen, 'chat')
          } : undefined, steering)
        if (!step || step.again) return step
        const first = step.value
        const planned = separate && !step.usedFallback
        let reply = first.reply
        let format = first.format
        const used = chosen || first.skill
        // A selector never runs OS actions. Only disclose a private skill
        // to the answering model after the selector requested that skill.
        const needsContext = planned && payload !== instruction
        const included = 'included' in first && first.included
        let repaired = false
        if (needsContext || (!reply?.actions.length && (planned || (reply && !included && !chosen && used && book.custom.some((s) => s.id === used.id))))) {
          if (!foreground()) return
          const answer = await appleModelStep(() => call(used, 'chat'), currentRequest, integrate, undefined, steering)
          if (!answer || answer.again) return answer
          reply = answer.value.reply
          format = answer.value.format
        } else if (!reply && 'issue' in first && first.issue && online && plan && !source && !revision &&
          !step.usedFallback && foreground()) {
          // Repair only a rejected plan, once on this provider. A network
          // failure, an attachment and a previous action are never replayed.
          const issue = first.issue
          const retry = await appleModelStep(() => call(chosen, 'chat', issue), currentRequest, integrate, undefined, steering)
          if (!retry || retry.again) return retry
          reply = retry.value.reply
          format = undefined
          repaired = true
        }
        // Reject a stale proposal before creating a card. Give the current
        // request one chance without the interrupted place or any old reply.
        if (changed && reply && !currentMapTargets(reply, instruction)) {
          if (!shortened && !repaired && !step.usedFallback && !source && !revision && foreground()) {
            const retry = await appleModelStep(() => call(chosen, 'chat', 'place'), currentRequest, integrate, undefined, steering)
            if (!retry || retry.again) return retry
            reply = retry.value.reply
            format = undefined
            repaired = true
          }
          if (!reply || !currentMapTargets(reply, instruction)) throw Error('stale-place')
        }
        if (!reply) throw Error('invalid')
        return { again:false as const, reply, used: repaired ? chosen : used, format, repaired }
      }
      let response = await resolve()
      // Opening Shortcuts can temporarily background the app. Fold any edit
      // into the recoverable draft, but only replan while we're on screen.
      while (response?.again && generation.current === id && AppState.currentState === 'active') response = await resolve()
      if (!response || response.again || generation.current !== id) return
      const { reply, used, format } = response
      if(contextExcerpt)notice(t('上轮内容较长，已选取相关片段。','Used relevant parts of the long previous exchange.'))
      else if(excerpt)notice(t('本次使用了部分角色与记忆，原文已保留。','Used an excerpt of the role and memory. The originals are unchanged.'))
      const result = reply
      const completed = source && !result.actions.length ? withFormat([source.image ? 'photo' : 'document'],
        turn.mode === 'summary' ? 'summary' : format) : undefined
      const activity: ToolEvent[] = source
        ? [{ kind: source.image ? 'ocr' : 'document', target: source.label, state: 'done' }]
        : []
      const item: AppleTurn = {
        id: record,
        question: question.trim(),
        ...(changed || revision?.currentRequest ? { currentRequest: instruction } : {}),
        attachment: source?.label,
        scope,
        reply: result,
        applied: [],
        activity,
        skill: used ? { id: used.id, name: used.name } : undefined,
        duration: Date.now() - began,
        performance,
        procedure: completed,
      }
      if (active.current) active.current.locked = true
      const saved = revision ? await shelf.revise(revision,'regenerate',item) : await update((old) => [...old, item], completed)
      if (!saved && active.current) active.current.locked = false
      if (!saved || generation.current !== id) return
      active.current = undefined
      showRequest(undefined)
      if(!revision && !queued) {
        attach(undefined)
        choose(undefined)
      }
      outbox.finish(route, !revision && !result.actions.length && route===liveRoute.current)
      bottom()
      if (level === 'full' && !source && !revision && !response.repaired && !changed && !contextExcerpt && !outbox.lines.some(x=>x.priority) &&
          liveRoute.current===route && AppState.currentState==='active' && result.actions.length === 1 && result.actions[0].kind === 'map') {
        finish(id)
        await launch(item, result.actions[0])
      }
    } catch (e) {
      if (id === generation.current && active.current) active.current.locked = false
      if (id === generation.current)
        notice(
          e instanceof ModelIssue || e instanceof AppleLocalIssue
            ? e.label(t) + t('输入已保留。', ' Your input is saved.')
            : e instanceof Error && e.message === 'policy'
            ? t('请缩短角色或技能说明。', 'Shorten the Bot or skill instructions.')
            : e instanceof Error && e.message === 'stale-place'
            ? t('未能从新要求核实地点。没有打开地图，输入已保留。', 'Could not verify the updated place. Maps stayed closed. Your input is saved.')
            : online
              ? t('模型没有返回有效结果，内容已保留。', 'No valid reply. Your input is still here.')
              : t('本机暂时无法处理，请缩短内容或切换模型。', 'Try less text or switch models.'),
        )
    } finally {
      if (generation.current === id && active.current) recover()
      finish(id)
    }
  }
  const follow = (op:PendingChoice|'guide'|'queue', line?: PendingLine, approved = false) => {
    const original = line && outbox.lines.find((item) => item.id === line.id)
    if (line && !original) return
    if (op === 'remove' && original) {
      outbox.remove(original.id)
      reflect(outbox.lines)
      return
    }
    if (original && (op === 'edit' || original.held || original.route !== route)) {
      if (editor.current.trim() || (source && !busy)) return notice(t('先处理输入框中的草稿','Finish your draft first'))
      outbox.remove(original.id)
      reflect(outbox.lines)
      edit(original.text)
      requestAnimationFrame(()=>input.current?.focus())
      if(original.route!==route)notice(t('模型或会话已更改，请核对后再发送','Model or chat changed. Review before sending.'))
      return
    }
    if (original && op === 'send') {
      if (source || chosen) return notice(t('请先处理附件或指定的技能','Finish your attachment or selected skill first'))
      void submit(original.text, false, undefined, original)
      return
    }
    const request = active.current
    const draftText = editor.current.trim()
    if (!request || request.route !== route || liveRoute.current !== route || pending.current!=='model') return
    if (original && op === 'promote') {
      if (!outbox.promote(original.id,route)) return
    } else {
      if (!draftText) return
      if (level === 'always' && !approved) {
        return ask(online ? t('提交给模型？','Ask the model?') : t('在本机处理？','Process on this device?'),online ? provider : t('在设备上处理','On this device'),[
          { text:t('取消','Cancel'), style:'cancel' },
          { text:t('继续','Continue'), onPress:()=>{
            if (request===active.current && editor.current.trim()===draftText) follow(op, line, true)
          } },
        ])
      }
      if (!outbox.offer(route, draftText, op==='guide'))
        return notice(t('队列已满，输入已保留。','Queue full. Your draft is still here.'))
      edit('')
      Keyboard.dismiss()
    }
    if (op==='promote' || op==='guide') {
      const accepted = !request.locked && request.steering?.guide()
      notice(accepted ? t('已收到引导','Guidance received') : t('已排在下一条','Will send next'))
    }
    reflect(outbox.lines)
    feedback('confirm')
  }

  useEffect(() => {
    if (busy || pending.current) return
    const item = outbox.next(route, available && shelf.ready && !shelf.readonly && !source && !chosen &&
      screen==='Home' && !menu && !configuring && !subMenu && !unfold && !pane.visible && AppState.currentState === 'active')
    if (item) void submit(item.text, true, undefined, item, true)
  }, [busy, route, lines, available, shelf.ready, shelf.readonly, source, chosen, screen, menu, configuring, subMenu, unfold, pane.visible, outbox])

  const listen = async () => {
    if (pending.current) return
    const id = start('voice')
    try {
      const spoken = (await dictation())?.trim()
      if (id !== generation.current || !spoken) return
      const before = editor.current
      const next = appendShortcutText(before, spoken)
      if (!next || liveRoute.current !== route || before !== text) {
        outbox.retainDraft(route, spoken)
        reflect(outbox.lines)
        return notice(t('听写已保留为单独的草稿。', 'Saved the dictation as a separate draft.'))
      }
      edit(next)
      spokenDraft.current = { route, kind: before.trim() ? 'mixed' : 'voice' }
      finish(id)
      if (!outbox.lines.length && canSpeakToModel(AppState.currentState === 'active', available, before, source)) void submit(next)
      else if (ready && !available && !source && !text.trim()) settings()
    } catch {
      if (id === generation.current)
        notice(t('无法听写，请检查语音和麦克风权限。', 'Check microphone and speech permissions.'))
    } finally {
      finish(id)
    }
  }
  useEffect(() => {
    if (
      !ready ||
      !shelf.ready ||
      (awake ?? voiceTicket) === undefined ||
      AppState.currentState !== 'active' ||
      !voiceLaunch.take((awake ?? voiceTicket)!)
    )
      return
    if (!pending.current && !dirty && !lines.length && !menu && !configuring) {
      go('Home')
      void listen()
    }
  }, [ready, shelf.ready, voiceTicket, awake])

  const handoff = (draft: string) => {
    if (!hosts.length) return open({ name: 'pair' })
    const value = intentDrafts.open({ action: 'new', draft })
    if (value?.draftTicket === undefined)
      return notice(t('请选择不超过 12000 个字符的文字。', 'Use up to 12,000 characters.'))
    open({ name: 'choose', draftTicket: value.draftTicket })
  }
  const launch = async (turn: AppleTurn, item: AppleAction) => {
    if (
      pending.current ||
      turn.scope !== scope ||
      turn.applied.includes(item) ||
      !turn.reply.actions.includes(item)
    )
      return
    Keyboard.dismiss()
    if (item.kind === 'project') {
      handoff(turn.question)
      return
    }
    const id = start('event')
    try {
      if(item.kind==='reminder' || item.kind==='sms'){
        if(AppState.currentState!=='active' || route!==liveRoute.current)return
        if(item.kind==='reminder' && item.due*1000<=Date.now())
          return notice(t('提醒时间已过，请重新指定。','That time has passed. Choose another.'))
        const key={thread:shelf.key,scope,turn:turn.id,index:turn.reply.actions.indexOf(item),token:randomUUID()}
        if(!await commit(s=>reserveSystemAction(s,key,item,localActions,Date.now())))return
        let result='cancelled'
        if(generation.current===id && AppState.currentState==='active' && route===liveRoute.current){
          try{
            result=item.kind==='reminder' ? await appleDevice.addReminder(item.title,item.due)
              : await appleDevice.composeMessage(item.phone,item.text)
          }catch{result='uncertain'}
        }
        await commit(s=>settleSystemAction(s,key,result))
        if(generation.current!==id || route!==liveRoute.current)return
        if(result==='denied'){
          ask(t('未开启提醒事项','Reminders access is off'),
            t('允许后，点卡片就能保存。','Allow access, then tap the card to save.'),[
              {text:t('取消','Cancel'),style:'cancel'},
              {text:t('去设置','Settings'),onPress:()=>void Linking.openSettings().catch(()=>{})},
            ])
        }else if(result==='cancelled' && item.kind==='sms')
          notice(t('已取消，未发送信息。','Cancelled. No message sent.'))
        else if(['invalid','failed','unavailable'].includes(result))
          notice(t('本次操作未完成，请检查系统应用。','Unable to complete. Check the system app.'))
        return
      }
      if(item.kind==='shortcut'){
        if(AppState.currentState!=='active' || !shortcutAvailable(item,registered,turn.question))return
        const token=randomUUID()
        const url=shortcutURL(appleDevice.returnScheme,item,token)
        if(!await commit(s=>reserveShortcut(s,shelf.key,scope,turn.id,item,token,Date.now())))return
        try {
          if(generation.current!==id || AppState.currentState!=='active' || route!==liveRoute.current)
            {
              await commit(s=>acceptShortcut(s,{id:token,state:'cancelled',output:undefined},Date.now()))
              return
            }
          await Linking.openURL(url)
        } catch {
          await commit(s=>acceptShortcut(s,{id:token,state:'failed',output:undefined},Date.now()))
          notice(t('请检查快捷指令是否仍然存在。','Check that the shortcut is still installed.'))
        }
        return
      }
      const map = item.kind === 'map'
      const done = map
        ? (await Linking.openURL(appleMap(item.place)), true)
        : await appleDevice.calendar(item.title, item.location, item.start, item.end)
      if (done && generation.current === id) {
        const updateCode = map ? 'directions' : 'reminders'
        await update(
          (old) =>
            old.map((v) =>
              v.id !== turn.id
                ? v
                : {
                    ...v,
                    applied: [...v.applied, item],
                    activity: [
                      ...(v.activity || []),
                      { kind: map ? 'map' : 'calendar_saved', state: map ? 'sent' : 'done' },
                    ],
                    procedure: v.applied.length + 1 === v.reply.actions.length ? [updateCode] : undefined,
                  },
            ),
          map ? undefined : [updateCode],
        )
      }
    } catch {
      if (id === generation.current) notice(t('无法打开对应的应用', 'Unable to open app'))
    } finally {
      finish(id)
    }
  }
  const apply = (turn: AppleTurn, item: AppleAction) => {
    // The card itself shows the command and its exact input. Tapping it is
    // the only way to hand off a shortcut, even in full-access mode.
    if(item.kind==='shortcut'||item.kind==='reminder'||item.kind==='sms')return void launch(turn,item)
    if (level === 'always') {
      ask(
        t('继续操作？', 'Continue?'),
        item.kind === 'event'
          ? item.title
          : item.kind === 'map'
            ? item.place
            : t('交给电脑', 'Continue on computer'),
        [
          { text: t('取消', 'Cancel'), style: 'cancel' },
          { text: t('继续', 'Continue'), onPress: () => void launch(turn, item) },
        ],
      )
    } else void launch(turn, item)
  }
  const copy = async (value: string) => {
    try {
      await Clipboard.setStringAsync(value)
      notice(t('已复制', 'Copied'))
    } catch {
      notice(t('无法复制', 'Could not copy'))
    }
  }
  const shortcuts = () => showShortcuts(true)
  const clear = () => {
    outbox.clear()
    reflect(outbox.lines)
    attach(undefined)
    edit('')
    choose(undefined)
    go('Home')
  }
  const replaceDraft = (to: () => void) => {
    if (busy) return
    const next = () => {
      clear()
      to()
    }
    if (!dirty && !lines.length) return next()
    ask(
      t('放弃当前草稿？', 'Discard draft?'),
      lines.length ? t('切换对话将清除草稿和队列里的消息。','Switching chats clears drafts and queued messages.')
        : t('切换对话会清空未发送的文字和附件。', 'Switching chats clears unsent text and attachments.'),
      [
        { text: t('取消', 'Cancel'), style: 'cancel' },
        { text: t('放弃', 'Discard'), style: 'destructive', onPress: next },
      ],
    )
  }
  const restart = () => replaceDraft(() => shelf.start(bot?.paused ? '' : bot?.id))
  const pickThread = (entry: AppleThread) => replaceDraft(() => shelf.open(entry))
  const manage = (entry: AppleThread) =>
    ask(entry.title, t('本机对话', 'On this device'), [
      { text: t('取消', 'Cancel'), style: 'cancel' },
      {
        text: t('分享', 'Share'),
        onPress: () =>
          void Share.share({
            message: entry.turns
              .map((v) => [v.question, present(v.reply.text, false, v.marked,v.servings).plain].join('\n'))
              .join('\n\n'),
          }).catch(() => notice(t('无法分享', 'Cannot share'))),
      },
      {
        text: t('删除对话', 'Delete conversation'),
        style: 'destructive',
        onPress: () => void shelf.forget(entry.id),
      },
    ])
  const actions = (entry: AppleTurn, action: string, body: string) => {
    if (action === 'copy') void copy(body)
    if(action==='branch')return replaceDraft(()=>void shelf.revise(entry,'branch').then(ok=>{if(ok)bottom()}))
    if(action==='deleteTurn')return ask(t('删除这轮对话？','Delete this turn?'),
      turns.length===1?t('删除本机的最后一组问答和这条对话记录。','This removes the final turn and this local chat.')
      :t('只删除这一问一答，后面的消息保留。','Later messages will stay.'),
      [{text:t('取消','Cancel'),style:'cancel'},{text:t('删除','Delete'),style:'destructive',onPress:()=>void shelf.revise(entry,'deleteTurn')}])
    if(action==='regenerate'){
      if(shelf.readonly||entry.scope!==scope)return notice(t('请先恢复原来的模型或 Bot','Restore the original model or Bot first'))
      if(dirty)return notice(t('先处理输入框中的草稿','Finish the current draft first'))
      return void submit(entry.question||t('总结','Summarize'),false,entry)
    }
    if (action === 'share')
      void Share.share({ message: body }).catch(() => notice(t('无法分享', 'Cannot share')))
    if (action === 'repeat') {
      if(text.trim()&&text!==body)return notice(t('先处理输入框中的草稿','Finish the current draft first'))
      edit(body)
      input.current?.focus()
    }
    if (action === 'handoff') handoff(body)
    if (action === 'replyView' || action === 'mark') {
      const patch = displayChange(action, body)
      if (patch) void update((items) => items.map((x) => (x.id === entry.id ? { ...x, ...patch } : x)))
      return
    }
    if (action === 'skill' && entry.procedure) skills(skillDraft(entry.procedure, book))
  }
  const runBot = async (op: string, row: BotWrite) => {
    if (busy) return false
    if (op === 'open' || op === 'new') {
      replaceDraft(() => void shelf.run(op, row))
      return true
    }
    return shelf.run(op, row)
  }
  const connect = () => go('Workspace')
  const openDesktop = (target:ComputerLink) => {
    const next = resolvePhoneDestination(target, mobile.snapshot(), getComposeMemory())
    if(next)open(next)
    else notice(t('请检查电脑连接','Check your computer connection'))
  }
  const copies=useDesktopCopies({
    busy:!!busy || editing || !shelf.ready,
    write:shelf.importCopy,
    connect,
    openChat:id=>{
      const saved=prefs.threads.find(th=>th.id===id)
      if(saved)pickThread(saved)
    },
  })
  const resources=useLibrary({
    connect,
    attach:(label,body)=>{
      if(source||busy)return notice(t('请先移除附件或等待任务完成','Remove the existing attachment or wait for completion.'))
      attach({label,body,image:false})
      go('Home')
    },
    bot:runBot,bots:prefs.bots,suspended:!!busy||editing||!shelf.ready,
    memory:prefs.memory||'',
    writeMemory:async(previous,next)=>!busy && await shelf.commit(s=>(s.memory||'')===previous?{...s,memory:next}:s)
  })
  const folder=prefs.folders?.find(f=>f.source===shelf.selectedFolder)
  const homeTitle = shelf.thread?.title || folder?.name || bot?.name || t('新对话', 'New chat')
  const inChat = screen === 'Home'
  const groups = useMemo(() => appleGroups(profile), [profile.catalog])
  const deviceName = local ? t('Apple 智能', 'Apple Intelligence') : t('本机工具', 'Device tools')
  const models = useMemo(() => ({
    ...appleModels(profile, groups, deviceName),
    appleIntelligence: !!local,
  }), [profile, groups, deviceName, local])
  const assign = async (action: ModelRole, id: string) => {
    if (pending.current || assigning.current || profile.support !== 'rust') return
    if (models.assignments[action] === id) return configure(false)
    if (action !== 'light' && source) return notice(t('请先移除附件，再切换模型。', 'Remove the attachment before switching models.'))
    if (action !== 'light' && outbox.lines.length) return notice(t('请先完成或清空排队消息。', 'Finish or clear queued messages first.'))
    assigning.current = true
    try {
      const changed = await appleDevice.save({ action, id, revision: profile.revision || 'initial' })
      if (!changed) throw Error('unavailable')
      setProfile(changed)
      configure(false)
    } catch {
      notice(t('切换未完成，请重新选择。', 'Could not switch models. Please try again.'))
      try {
        setProfile(await appleDevice.profile())
      } catch {}
    } finally {
      assigning.current = false
    }
  }
  const modelRows: MenuChoice[] = [
    ...models.profiles
      .filter((p) => !decisionOnly(p.model) && (p.endpoint !== 'device' || local))
      .map((p) => ({
        key: p.id,
        title: p.model,
        icon: p.endpoint === 'device' ? Smartphone : Cloud,
        detail: p.endpoint === 'device' ? undefined : groupName(p),
        checked: p.id === models.assignments.chat,
        run: () => void assign('chat', p.id),
      })),
    {
      key: 'add',
      title: t('模型管理', 'Manage models'),
      icon: Plus,
      run: settings,
    },
  ]

  const titleFor = {
    Bots: 'Bots',
    Settings: t('设置', 'Settings'),
    Tasks: t('定时任务', 'Schedules'),
    Connections:t('管理连接','Manage connections'),
    Workspace:t('电脑','Computers'),
    Theme: t('外观', 'Appearance'),
    Skills: t('技能与习惯', 'Skills & habits'),
    Home: homeTitle,
  }
  const bottomInset = keyboard ? 0 : Math.max(insets.bottom - 10, 0)
  const canSend = !busy && !shelf.readonly && shelf.ready
  const canSuggest = canSend && available && !keyboard && !typing && !configuring && !subMenu && !menu &&
    !pane.visible && !unfold && !text && !source && !chosen && !lines.length
  const fillStarter = (value: string) => {
    if (liveRoute.current !== route || editor.current || pending.current || AppState.currentState !== 'active') return
    edit(value)
    requestAnimationFrame(() => input.current?.focus())
  }
  const activeChoice = (v: 'mode' | 'model' | 'access' | null) => {
    if (!busy) {
      anchor(v)
      if (v) {
        Keyboard.dismiss()
        expandDock(false)
      }
    }
  }
  const menuView = !!subMenu
  const currentTasks = prefs.threads
    .flatMap((th) =>
      th.turns
        .filter((rec) => rec.reply.actions.length > 0 || rec.activity?.length)
        .map((rec) => ({ th, rec })),
    )
    .sort((a, b) => b.rec.id - a.rec.id)
  const clearFocus = () => {
    if (typing) Keyboard.dismiss()
    if (unfold) expandDock(false)
    if (subMenu) anchor(null)
  }
  // One history view on iPhone, iPad and in narrow multitasking windows.
  const drawer = (
    <AppleDrawer
      prefs={prefs}
      selected={shelf.key}
      keyboard={keyboard}
      busy={!!busy || !shelf.ready}
      create={(group) => group ? replaceDraft(() => shelf.start('', group)) : restart()}
      open={pickThread}
      manage={manage}
      importCopies={() => copies.open()}
      models={() => { pane.close(); settings() }}
      skills={() => skills()}
      tasks={() => go('Tasks')}
      settings={() => go('Settings')}
    />
  )
  const header = (
    <ChatHeader
      title={homeTitle}
      sidebar={() => {
        resetUI()
        if (sidebarSize) collapseSidebar(value => !value)
        else pane.open('drawer')
      }}
      more={[
        !standalone&&{icon:Monitor,label:t('返回电脑','Back to computer'),run:back},
        {icon:SquarePen,label:t('新建对话','New chat'),run:restart},
        !!shelf.thread&&{icon:SquarePen,label:t('管理当前对话','Chat options'),run:()=>shelf.thread&&manage(shelf.thread)},
        !!output&&{icon:Copy,label:t('复制','Copy'),run:()=>void copy(output)},
        !!output&&{icon:Share2,label:t('分享','Share'),run:()=>void Share.share({message:output}).catch(()=>notice(t('无法分享','Unable to share')))},
        (!standalone||!!hosts.length)&&{icon:Monitor,label:hosts.length?t('交给电脑','Continue on computer'):t('连接电脑','Connect a computer'),divider:true,
          run:()=>output?handoff(output):open({name:hosts.length?'choose':'appleConnect'})},
        profile.support==='rust'&&{icon:online?Cloud:Smartphone,label:t('模型','Model'),detail:provider,run:settings},
        {icon:WandSparkles,label:t('Siri 与快捷指令','Siri and Shortcuts'),run:shortcuts},
        standalone&&{icon:Settings,label:t('设置','Settings'),run:()=>go('Settings')},
      ]}
      manage={shelf.thread ? () => shelf.thread && manage(shelf.thread) : undefined}
      menu={subMenu}
      setMenu={activeChoice}
      room={height - insets.top - insets.bottom}
      titles={{
        model: online || local ? provider : t('添加模型', 'Add model'),
        mode: effort.title,
        access: approvalNames[level],
      }}
      choices={{
        model: modelRows,
        mode: effort.rows,
        access: (['always', 'sensitive', 'full'] as const).map((k, i) => ({
          key: k,
          title: approvalNames[k],
          checked: level === k,
          icon: ShieldCheck,
          detail: [
            t('发送和操作前确认', 'Review before sending or acting'),
            t('确认日程、地图和附件', 'Review calendars, maps and files'),
            t('直接打开地图，其余操作仍需确认', 'Open maps directly, review other actions'),
          ][i],
          run: () => setApproval(k),
        })),
      }}
    />
  )
  return (
    <>
      {resources.panel}
      {copies.panel}
      <View style={{ flex: 1, flexDirection:'row', backgroundColor: c.surface, overflow: 'hidden' }}>
        {!!pinned && (
          <View style={{ width:pinned+insets.left, paddingLeft:insets.left, paddingTop:insets.top+7,
            paddingBottom:bottomInset+8, borderRightWidth:StyleSheet.hairlineWidth, borderRightColor:c.border }}>
            {indexVisible ? <WorkspaceIndex manage={()=>go('Connections')}/> : drawer}
          </View>
        )}
        <View style={{ flex:1, minWidth:0, overflow:'hidden' }} {...pane.handlers}>
        <Animated.View
          accessibilityElementsHidden={!!pane.visible}
          style={{
            flex: 1,
            backgroundColor: c.bg,
            transform: [{ translateX: pane.positions.chat }],
            paddingTop: standalone ? insets.top : 0,
            paddingLeft: pinned ? 0 : insets.left,
            paddingRight: insets.right,
            paddingBottom: bottomInset,
          }}
        >
          <View style={{ width: '100%', maxWidth: screen === 'Bots' && editing ? 1040 : 760, alignSelf: 'center', flex: 1 }}>
            {inChat ? (
              <View style={{ flex: 1,zIndex:subMenu?26:0 }}>
                {header}
                <View
                  style={{ flex: 1 }}
                  onTouchStart={() => {
                    if (!menuView) clearFocus()
                  }}
                >
                  {empty && busy !== 'model' ? (
                    <Start
                      keyboard={keyboard || typing}
                      bot={bot?.name} mascot={bot?.mascot} portrait={bot?.portrait}
                      starters={canSuggest ? {
                        seed: appleStarters(scope, book, prefs.threads, shelf.who, shelf.selectedFolder,
                          zh, localActions.reminders, undefined, { profile, approval: level }),
                        fill: fillStarter,
                      }:undefined}
                      project={canSuggest && folder && !bot && profile.enabled === 'yes' && profile.lightOff !== 'yes' ? {
                        seed:localSeed({...folder,id:folder.source},prefs.threads,zh),
                        resume:id=>{const saved=prefs.threads.find(r=>r.id===id);if(saved)pickThread(saved)},
                        fill: fillStarter,
                      }:undefined}
                      onSelect={(action) =>
                        action === 'bots' ? go('Bots') : action === 'computers' ? connect() : expand('input')
                      }
                    />
                  ) : (
                    <ScrollView
                      ref={log}
                      keyboardDismissMode="interactive"
                      keyboardShouldPersistTaps="handled"
                      contentContainerStyle={{ paddingHorizontal: 19, paddingVertical: 16, gap: 26 }}
                    >
                      {turns.map((entry) => (
                        <Message
                          key={entry.id}
                          turn={{
                            recordId:String(entry.id),
                            prompt: entry.question || t('总结附件', 'Summarize attachment'),
                            file: entry.attachment,
                            text: entry.reply.text,
                            skill: entry.skill,
                            activity: entry.activity,
                            duration: entry.duration,
                            performance:entry.performance,
                            completed: entry.procedure ? true : undefined,
                            procedure: entry.procedure,
                            marked: entry.marked,
                            metrics:entry.metrics,servings:entry.servings,chartIndex:entry.chartIndex,chartTable:entry.chartTable,toolsExpanded:entry.toolsExpanded,toolDetails:entry.toolDetails,
                          }}
                          click={(type, body) => actions(entry, type, body)}
                          running={false}
                          busy={!!busy}
                          book={book}
                          actions={['copy','regenerate','deleteTurn','branch', 'repeat', 'share', 'handoff', 'skill']}
                        >
                          {entry.reply.actions.map((item, i) => (
                            <ActionRow
                              key={i}
                              item={item}
                              applied={entry.applied.includes(item)}
                              receipt={entry.shortcut}
                              reserved={!!entry.localRuns?.[i]}
                              disabled={!canSend || entry.scope !== scope ||
                                (item.kind==='sms' && (!localActions.messages || !!entry.imported || !!entry.attachment)) ||
                                (item.kind==='reminder' && (!localActions.reminders || !!entry.imported || !!entry.attachment)) ||
                                (item.kind==='shortcut' &&
                                (!!entry.imported || !shortcutAvailable(item,registered,entry.question)))}
                              press={() => apply(entry, item)}
                            />
                          ))}
                        </Message>
                      ))}
                      {busy === 'model' && working && current?.id!==working.id && (
                        <Message mascot={bot?.mascot} portrait={bot?.portrait}
                          turn={{ prompt: working.question || t('总结附件', 'Summarize attachment'), file: working.file }}
                          live={{ text: '', calls: [], stage: t('正在处理…', 'Working…') }}
                          busy
                          running
                          click={() => {}}
                        />
                      )}
                    </ScrollView>
                  )}
                </View>
                {shelf.readonly ? (
                  <View style={{ padding: 22, paddingBottom: 82 }}>
                    <Button label={t('新建对话', 'New chat')} onPress={restart} />
                  </View>
                ) : (
                  <>
                    {(busy === 'image' || busy === 'document' || busy === 'voice') && (
                      <Txt kind="meta" style={{ paddingHorizontal: 18, paddingBottom: 6 }}>
                        {busy === 'voice' ? t('在听…', 'Listening…') : t('正在提取文字…', 'Reading…')}
                      </Txt>
                    )}
                    <PendingMessages
                      key={shelf.key}
                      lines={lines}
                      running={busy==='model'}
                      locked={!!busy && busy!=='model'}
                      onPress={follow}
                    />
                    <Composer
                      keyboard={keyboard}
                      inputRef={input}
                      state={{ active: waiting, prefs: { navSide: theme.navSide || 'left' } }}
                      input={text}
                      set={(value) => {
                        if (busy === 'voice') stop()
                        edit(value)
                      }}
                      doc={busy!=='model' && source ? { name: source.label, text: source.body } : undefined}
                      remove={() => attach(undefined)}
                      edit={() => expand('source')}
                      add={busy==='model'?[]:[
                        {icon:Sparkles,label:t('技能','Skills'),detail:chosen?.name,run:()=>skills()},
                        {icon:LibraryBook,label:t('本机资料','Library'),run:()=>resources.open()},
                        {icon:Photo,label:t('照片或截屏','Photo or screenshot'),run:()=>void pick('image')},
                        {icon:FileText,label:t('文稿','Document'),run:()=>void pick('document')},
                        dirty&&{icon:Mic,label:t('继续听写','Dictate'),run:()=>void listen()},
                      ]}
                      skill={busy==='model'?undefined:chosen?.name}
                      clearSkill={() => choose(undefined)}
                      changeSkill={() => skills()}
                      focusChanged={(v) => {
                        focus(v)
                        if (v) {
                          anchor(null)
                          expandDock(false)
                        }
                      }}
                      followUp={busy==='model'?followMode:undefined}
                      alternate={()=>follow(followMode==='queue'?'guide':'queue')}
                      send={() => busy==='model'?follow(followMode):void submit(text)}
                      voice={() => (busy === 'voice' ? stop() : void listen())}
                      recording={busy === 'voice'}
                      stop={stop}
                      locked={!canSend && !waiting}
                      allowDocument
                      maxLength={12000}
                    />
                  </>
                )}
              </View>
            ) : (
              <>
                {screen==='Workspace'?null:activeTab && !editing ? (
                  <View style={row}>
                    <Txt
                      style={{
                        color: c.text,
                        fontSize: 22,
                        fontWeight: '600',
                        flex: 1,
                        paddingHorizontal: 20,
                        paddingTop: 14,
                        paddingBottom: 12,
                      }}
                    >
                      {titleFor[screen]}
                    </Txt>
                  </View>
                ) : (
                  <Top
                    title={titleFor[screen]}
                    back={() => {
                      if (screen === 'Bots' && botBack.current?.()) return
                      if (screen === 'Skills' && skillBack.current?.()) return
                      go(parent)
                    }}
                  />
                )}
                {screen==='Workspace' && <ComputerHome indexed={!!pinned} go={openDesktop} manage={()=>go('Connections')} actions={computerActions}/>}
                {screen==='Connections' && <Computers go={openDesktop}/>}
                {screen === 'Theme' && <ThemeGallery />}
                {screen === 'Skills' && (
                  <SkillLibrary
                    key={scope}
                    book={book}
                    save={shelf.saveBook}
                    online={online}
                    review={body=>appleDevice.reviewSkill(JSON.stringify({...body,custom:book.custom,disabled:book.disabled}), body.model===false ? {support:profile.support} : profile)}
                    active={chosen?.id}
                    choose={chooseSkill}
                    initial={draft}
                    back={skillBack}
                    context={bot?.name || 'Kivio'}
                  />
                )}
                {screen === 'Bots' && (
                  <BotDesk
                    sources={resources.sources} showItem={resources.showItem} library={()=>resources.open(undefined,'bot')}
                    state={{ model: provider, bots: prefs.bots, history: prefs.threads }}
                    run={runBot}
                    onBack={botBack}
                    editing={editBot}
                  />
                )}
                {screen === 'Tasks' && (
                  <TaskList
                    port={appleDevice.schedule}
                    focus={scheduleFocus}
                    consumed={openSchedule}
                    notifications={() => void Linking.openSettings().catch(() => notice(t('请从系统设置开启通知', 'Allow notifications in Settings')))}
                    computers={() => hosts.length ? open({name:'desktopTasks'}) : connect()}
                    extra={<>
                      <Item icon={CalendarDays} title={t('整理日程', 'Plan your day')} onPress={() => {
                        go('Home')
                        if (!text) edit(t('帮我安排一个日程，', 'Help schedule an event, '))
                        requestAnimationFrame(() => input.current?.focus())
                      }} />
                      <Item icon={WandSparkles} title={t('Siri 与快捷指令', 'Siri and Shortcuts')} onPress={shortcuts} />
                    </>}
                    activity={currentTasks.length ? (
                      <Group>
                          {currentTasks.map(({ th, rec }) => (
                            <Item
                              key={th.id + rec.id}
                              icon={rec.applied.length ? Check : ListChecks}
                              title={rec.question || rec.attachment || t('任务', 'Task')}
                              sub={
                                rec.reply.actions.length > rec.applied.length
                                  ? t('查看待确认操作', 'Review proposed actions')
                                  : rec.applied.length
                                    ? t('查看执行记录', 'View progress')
                                    : present(rec.reply.text, false, rec.marked,rec.servings).plain.slice(0, 62)
                              }
                              onPress={() => pickThread(th)}
                            />
                          ))}
                      </Group>
                    ) : <Text style={{color:c.secondary, paddingVertical:14}}>{t('还没有手机操作记录','No phone activity yet')}</Text>}
                  />
                )}
                {screen === 'Settings' && (
                  <ReturnList position={settingsPosition} contentContainerStyle={{ ...settingsColumn, paddingBottom: 94 }}>
                      <GeneralSettings left={navOnLeft(theme.navSide)} choose={side=>change({navSide:side})}
                        appearance={()=>go('Theme')}/>
                      {profile.support === 'rust' && (
                        <ModelSettings choices={models} sources={groups} manage={settings}
                          open={role => { if (!pending.current) configure(role) }} />
                      )}
                      <Group title={t('电脑', 'Computer')}>
                        <Item icon={Monitor} title={t('管理连接','Manage connections')} onPress={()=>go('Connections')}/>
                        <Item icon={ListChecks} title={t('电脑任务','Desktop tasks')} onPress={()=>hosts.length?open({name:'desktopTasks'}):connect()}/>
                        <Item icon={CloudDownload} title={t('导入对话与项目','Import chats & projects')} onPress={()=>copies.open()}/>
                        <Item icon={LibraryBook} title={t('本机资料与同步','Library and sync')} onPress={()=>resources.open()}/>
                      </Group>
                      <Group title={t('手机', 'Phone')}>
                        <Item
                          icon={ShieldCheck}
                          title={t('操作等级', 'Permissions')}
                          value={approvalNames[level]}
                          onPress={() => {
                            go('Home')
                            anchor('access')
                          }}
                        />
                      </Group>
                      <Group title="Agent">
                        <Item icon={ListChecks} title={t('任务进行时','While a task runs')}
                          value={followMode==='guide'?t('引导','Guide'):t('排队','Queue')}
                          onPress={()=>expand('followUp')}/>
                        <Item icon={PhoneMemory} title={t('手机记忆','Phone memory')} onPress={resources.memory}/>
                        <Item
                          icon={Bot}
                          title={t('数字员工', 'Bots')}
                          value={String(Object.keys(prefs.bots).length)}
                          onPress={() => go('Bots')}
                        />
                        <Item
                          icon={Sparkles}
                          title={t('技能与习惯', 'Skills & habits')}
                          onPress={() => skills()}
                        />
                        <Item
                          icon={WandSparkles}
                          title={t('Siri 与快捷指令', 'Siri and Shortcuts')}
                          onPress={shortcuts}
                        />
                      </Group>
                      <Group>
                        <Item
                          icon={Settings}
                          title={t('更多设置', 'More settings')}
                          onPress={() => tab('Settings')}
                        />
                      </Group>
                  </ReturnList>
                )}
              </>
            )}
            {!!activeTab && (
              <NavPill
                active={activeTab}
                open={unfold}
                expand={expandDock}
                select={switchTo}
                hidden={typing || keyboard || editing || !!menu || menuView || !!pane.visible || !!busy}
                left={navOnLeft(theme.navSide)}
                compose={activeTab==='Workspace'?()=>computerActions.current?.compose():restart}
              />
            )}
          </View>
        </Animated.View>
        </View>
        <PhonePane pane={pane} keyboard={0}>
          {pane.visible === 'drawer' ? (
            drawer
          ) : (
            <View style={{ paddingHorizontal: 16 }}>
              <Group title={t('当前对话', 'Current chat')}>
                <Item title={t('新建对话', 'New chat')} icon={Plus} onPress={restart} />
                <Item title={t('技能与习惯', 'Skills & habits')} icon={Sparkles} onPress={() => skills()} />
                <Item
                  title={t('电脑', 'Computers')}
                  icon={Monitor}
                  onPress={() => {
                    pane.close()
                    connect()
                  }}
                />
              </Group>
            </View>
          )}
        </PhonePane>
      </View>
      {shortcutsOpen && <ShortcutSheet prefs={prefs} save={commit} close={()=>showShortcuts(false)}/>}
      {!!menu && (
        <Sheet
          visible={visible}
          onDismiss={dismissed}
          close={() => dismiss()}
          title={
            menu === 'followUp' ? t('任务进行时','While a task runs') : menu === 'input'
              ? t('添加', 'Add')
              : source?.label || t('原文', 'Source')
          }
        >
          {menu==='followUp' && <View style={{paddingHorizontal:16}}><FollowUpChoices close={()=>dismiss()}/></View>}
          {menu === 'input' && (
            <>
              <Row
                icon={Sparkles}
                title={t('技能', 'Skills')}
                subtitle={chosen?.name || t('自动选择', 'Automatic')}
                onPress={() => dismiss(() => skills())}
              />
              <Row icon={LibraryBook} title={t('本机资料','On this device')} onPress={()=>dismiss(()=>resources.open())}/>
              <Row
                icon={Photo}
                title={t('照片或截屏', 'Photo or screenshot')}
                onPress={() => dismiss(() => void pick('image'))}
              />
              <Row
                icon={FileText}
                title={t('文稿', 'Document')}
                onPress={() => dismiss(() => void pick('document'))}
              />
              {dirty && (
                <Row icon={Mic} title={t('继续听写', 'Dictate')} onPress={() => dismiss(() => void listen())} />
              )}
            </>
          )}
          {menu === 'source' && source && (
            <>
              <Row
                icon={Copy}
                title={t('复制原文', 'Copy text')}
                onPress={() => dismiss(() => void copy(source.body))}
              />
              <Txt selectable style={{ padding: 20 }}>
                {source.body}
              </Txt>
            </>
          )}
        </Sheet>
      )}
      {configuring && configuring !== 'groups' && (
        <RolePicker role={configuring}
          choices={configuring === 'decision' ? { ...models, installed: false } : models}
          select={id => void assign(configuring, id)}
          close={() => configure(false)}
          manage={settings}
        />
      )}
      {configuring === 'groups' && (
        <AppleModelSheet
          profile={profile}
          groups={groups}
          local={!!local}
          close={() => configure(false)}
          changed={setProfile}
        />
      )}
    </>
  )
}
