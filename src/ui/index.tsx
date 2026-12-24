import { corners } from './corners'
import { PromptProvider } from './prompts'
import { routesOf } from '../core/devices'
import { WindowContext } from '../development/WindowContext'
import React, { memo, useCallback, useContext, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import {
  Animated,
  AppState,
  I18nManager,
  Platform,
  ScrollView,
  StyleSheet,
  View,
} from 'react-native'
import {
  NavigationContainer,
  useFocusEffect,
  useIsFocused,
  DefaultTheme,
  DarkTheme,
  StackActions,
  CommonActions,
  useNavigationContainerRef,
  type NavigatorScreenParams,
} from '@react-navigation/native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { flushLiveDraft } from './draft'
import { KeyboardBottomSpacer, useKeyboardOpen } from './keyboardView'
import { createBottomTabNavigator, type BottomTabBarProps } from '@react-navigation/bottom-tabs'
import {
  createNativeStackNavigator,
  type NativeStackScreenProps,
  type NativeStackNavigationProp,
} from '@react-navigation/native-stack'
import {
  Folder,
  Inbox,
  MessageSquareText,
  PanelLeftClose,
  PanelLeftOpen,
  Plus,
  Search,
  Unlink,
} from 'lucide-react-native'
import { ComposeGlyph, navigationGlyphs } from './glyphs'
import { FirstConnectionProvider } from './firstConnection'
import { setupOnly } from './connectionState'
import { mobile, type Host } from '../core'
import { currentInboxEntry } from './inbox'
import { DesktopTabletop } from './tabletop'
import { stage } from '../stage'
import { quickRoute, type QuickAction } from './quickAccess'
import { intentDrafts, shortcutReceiver, reuseShortcutDraft } from './intentDrafts'
import { AppleTools } from './appleTools'
import { Welcome } from './welcome'
import { QuickTools } from './quickTools'
import { splitDesktop, linkedLayout, isShortLandscape } from './adaptive'
import { ComputerHome, type ComputerActions } from './computerHome'
import { layoutFor, mobileWindowPage, resolvePhoneDestination, resolveTarget, returnToDraft, routeAction } from './routes'
import Development from '../development'
import {
  Button,
  DelayedSpinner,
  DetailAtRoot,
  EASE_OUT,
  Empty,
  Header,
  IconButton,
  KitProvider,
  LayoutMetricsContext,
  ListPaneWidth,
  ListAtRoot,
  SheetPresence,
  easedBackdropGradient,
  emitTabReselect,
  useCommandOrigin,
  useLayoutMetrics,
  useScalePress,
  useWindowMetrics,
  Txt,
  styles,
  touch,
  useKit,
} from './kit'
import { FocusablePressable as Pressable, useSegmentTrack } from './gestures'
import { observeCommands, observeShortcut } from '../system'
import { transport } from '../../modules/kivio-transport'
import { CommandContext, Commands } from './commands'
import type { WorkspaceFilter } from './filters'
import { readPlace, rememberPlace, resumePage, tabs, type Place } from './resume'
import {
  FlowContext,
  currentDirectory,
  useDirectory,
  useFlow,
  useHost,
  freshness,
  useAction,
  type Page,
  type TabName,
  type Target,
} from './flow'
import { countTabAttention } from './feed'
import { DeviceDetails, LinkAccount, NetworkProxy, Notifications, Pair, Settings } from './connect'
import { Home, FeedList } from './home'
import { PhoneEntry } from './phoneAgent'
import { LocalTabs, usePhoneSwitch } from './phoneContext'
import { windowObserver } from '../../modules/kivio-agent'
import { NewConversation, Workspace } from './workspace'
import { getComposeMemory, hydrateComposeMemory } from './composeMemory'
import { resolveComposePage } from './newConversation'
import { BotDetails, BotItemView, Bots } from './bots'
import { TaskDetails, Tasks } from './tasks'
import { Usage } from './usage'
import { Receipts } from './recovery'
import { Team } from './collaboration'
import { Conversation } from './conversation'
import { deviceFollowUpHostKey, pruneFollowUpScopes } from './followUpQueue'
import { pruneLocalOutboxScopes } from './optimisticTimeline'
import { pruneLocalStabilityCaches, usePrewarmAgentCatalogs } from './useLocalStability'
import { LaunchSplash } from './chatLoading'
import { purgeMediaCache } from './richMedia'

type StackParams = { List: undefined; Detail: Page }
type TabParams = Record<TabName, NavigatorScreenParams<StackParams> | undefined>
export type LaunchTarget =
  | Target
  | { quick: QuickAction; draftTicket?: number }
  | { workspace: WorkspaceFilter }
  | { phoneTab: 'Tasks' }
  | { phonePair: true | 'link' | 'scan' }
  | { voiceTicket: number }
  | { scheduleId: string }
type Props = { target?: LaunchTarget; launchReady: boolean; direct?:boolean }
const DirectPhoneContext = React.createContext(false)
const FilterContext = React.createContext<WorkspaceFilter | undefined>(undefined)
const placeKey = 'ui-last-place'
let saving = Promise.resolve()
function savePlace(value?: Place) {
  saving = saving
    .then(() => (value ? transport.write(placeKey, JSON.stringify(value)) : transport.removeFile(placeKey)))
    .catch(() => {})
}
const Tabs = createBottomTabNavigator<TabParams>()
const Stack = createNativeStackNavigator<StackParams>()
const names = tabs

const hasComputers = () => !setupOnly(mobile.snapshot().hosts)
const isDirectoryReady = () => currentDirectory().ready
const selectBarChatBadge = () => countTabAttention(currentDirectory().hosts).chats
const selectBarBotBadge = () => countTabAttention(currentDirectory().hosts).bots
const selectBarIsSetup = () => setupOnly(currentDirectory().hosts)
const selectHasHosts = () => currentDirectory().hosts.length > 0

let openSheetCount = 0
const sheetListeners = new Set<() => void>()
function updateOpenSheets(delta: 1 | -1) {
  const prevOpen = openSheetCount > 0
  openSheetCount = Math.max(0, openSheetCount + delta)
  if ((openSheetCount > 0) !== prevOpen) {
    for (const fn of sheetListeners) fn()
  }
}
function subscribeHasOpenSheets(listener: () => void) {
  sheetListeners.add(listener)
  return () => {
    sheetListeners.delete(listener)
  }
}
const getHasOpenSheets = () => openSheetCount > 0

function useDeviceLayout(portal:boolean) {
  const connected = useSyncExternalStore(mobile.subscribe, hasComputers)
  const { width, height, fontScale, divider, tray } = useWindowMetrics()
  const { left, right } = useSafeAreaInsets()
  const safeWidth = Math.max(0, width - left - right)
  const base = layoutFor(safeWidth, fontScale, Platform.OS === 'ios' && Platform.isPad, connected)
  const split = portal || Platform.OS === 'ios' || isShortLandscape(safeWidth,height)
    ? linkedLayout(safeWidth,height,fontScale,connected,divider)
    : connected && divider ? splitDesktop(divider, fontScale) : { ...base, gap: 0 }
  const avoid = !connected && divider ? divider.panel + divider.gap : 0
  return { ...split, safeWidth: safeWidth - avoid, avoid, tray }
}
const launcherLinked = () => {
  const state = mobile.snapshot()
  return state.ready
    ? state.hosts.some((h) => !['login', 'approval', 'revoked', 'mismatch'].includes(h.status))
    : undefined
}

function LauncherActions() {
  const linked = useSyncExternalStore(mobile.subscribe, launcherLinked)
  const { zh, preferencesReady } = useKit()
  useEffect(() => {
    if (linked === undefined || !preferencesReady || !windowObserver?.updateLauncherActions) return
    void windowObserver.updateLauncherActions(linked, stage, zh).catch(() => {})
  }, [linked, preferencesReady, zh])
  return null
}

export default function App(props: Props) {
  // The phone shell can open a desktop draft before Navigation mounts.
  useEffect(() => { hydrateComposeMemory() }, [])
  return (
    <KitProvider>
      {!!windowObserver && <LauncherActions />}
      <PromptProvider>
        <FirstConnectionProvider>
          <PhoneEntry target={props.target}>
            {(handoff,direct) => <Navigation {...props} direct={direct} target={handoff} />}
          </PhoneEntry>
        </FirstConnectionProvider>
      </PromptProvider>
    </KitProvider>
  )
}

/**
 * Isolated zero-UI side-effect runner for live directory updates so `Navigation`,
 * `NavigationContainer`, `Tabs.Navigator`, and `LayoutMetricsContext` never re-render
 * on socket/host/thread updates.
 */
const DirectoryEffects = memo(function DirectoryEffects({
  target,
  mounted,
  place,
  pendingRef,
  openPage,
  switchList,
  remember,
  closeCommands,
  setFilter,
}: {
  target?: LaunchTarget
  mounted: boolean
  place?: Place
  pendingRef: React.MutableRefObject<boolean>
  openPage: (next: Page) => void
  switchList: (name: TabName) => void
  remember: () => void
  closeCommands: () => void
  setFilter: (next: WorkspaceFilter | undefined) => void
}) {
  const { notice, t, settings, preferencesReady } = useKit()
  const directory = useDirectory()
  const { ready } = directory
  const routes = routesOf(directory)
  const hasOpenSheets = useSyncExternalStore(subscribeHasOpenSheets, getHasOpenSheets)
  usePrewarmAgentCatalogs(routes)

  const seenHostsRef = useRef<Set<string>>(new Set())
  useEffect(() => {
    const active = new Map(routes.map((r) => [r.key, r.status]))
    for (const prev of seenHostsRef.current) {
      const st = active.get(prev)
      if (!st || st === 'revoked' || st === 'login' || st === 'mismatch') {
        purgeMediaCache(prev)
        seenHostsRef.current.delete(prev)
      }
    }
    for (const [k, st] of active) {
      if (st !== 'revoked' && st !== 'login' && st !== 'mismatch') {
        seenHostsRef.current.add(k)
      }
    }
    const validHostPairs = new Set<string>()
    const validFollowUpPairs = new Set<string>()
    for (const r of routes) {
      if (r.status === 'revoked' || r.status === 'login' || r.status === 'mismatch') continue
      const routePair = `${r.key}\u0000${r.environmentId}`
      validHostPairs.add(routePair)
      validFollowUpPairs.add(routePair)
      validFollowUpPairs.add(`${deviceFollowUpHostKey(r)}\u0000${r.environmentId}`)
    }
    pruneFollowUpScopes(validFollowUpPairs)
    pruneLocalOutboxScopes(validHostPairs)
    pruneLocalStabilityCaches(validHostPairs)
    if (!routes.length) purgeMediaCache()
  }, [routes])

  const authorization = useMemo(
    () =>
      JSON.stringify(
        routes.map((h) => [h.key, h.environmentId, ['login', 'approval', 'revoked'].includes(h.status)]),
      ),
    [routes],
  )
  useEffect(() => {
    if (!preferencesReady) return
    if (!settings.resume) savePlace()
    else if (mounted && !pendingRef.current) remember()
  }, [mounted, preferencesReady, settings.resume, authorization, remember, pendingRef])

  const frame = useContext(WindowContext)
  const last = useRef<LaunchTarget | undefined>(undefined)
  useEffect(() => {
    if (!mounted || !ready || !place || hasOpenSheets || !target || frame.initial !== target || !frame.restoring()) return
    const timer = setTimeout(() => {
      if (last.current !== target && frame.restoring()) {
        frame.cancel()
        last.current = target
        openPage({ name: 'quickTools', tool: 'terminal' })
      }
    }, 12000)
    return () => clearTimeout(timer)
  }, [mounted, ready, place, hasOpenSheets, frame, target, openPage])
  useEffect(() => {
    // Never pop a route containing an open form. The latest intent waits
    // until its sheet has closed, including any discard confirmation.
    if (!mounted || !ready || !place || hasOpenSheets) return
    if (!target) {
      if (!pendingRef.current || !settings.resume || !place.detail) return
      const host = routes.find((h) => h.key === place.detail?.key)
      // Wait for the local snapshot, never navigate late over a user's choice.
      const page = resumePage(place, routes)
      const task = place.detail.kind === 'automation' || place.detail.kind === 'schedule'
      if (
        !page &&
        (host?.status === 'connecting' ||
          (host?.status === 'online' && !(task ? host.taskListChecked : host.lastSync)))
      )
        return
      pendingRef.current = false
      if (page) openPage(page)
      else remember()
      return
    }
    if (last.current === target) return
    if (frame.initial === target && 'hostId' in target) {
      if (!frame.restoring()) return
      const host = routes.find((h) => h.key === target.hostId)
      if (host?.status === 'connecting' || (host?.status === 'online' && host.directoryReady === false))
        return
    }
    last.current = target
    pendingRef.current = false
    closeCommands()
    if ('scheduleId' in target) {
      openPage({ name: 'appleTools', scheduleId: target.scheduleId })
      return
    }
    if ('voiceTicket' in target) {
      openPage({ name: 'appleTools', voiceTicket: target.voiceTicket })
      return
    }
    if ('quick' in target) {
      const next = quickRoute(target.quick, directory.hosts, getComposeMemory(), stage)
      if (target.draftTicket !== undefined) {
        const id = target.draftTicket
        if (!intentDrafts.pending(id)) return
        const page = 'page' in next ? next.page : undefined
        const host = shortcutReceiver(directory.hosts, getComposeMemory().target, page)
        if (page?.name === 'new' && host && intentDrafts.bind(id, host, page)) {
          openPage({ ...page, draftTicket: id })
        } else {
          openPage({ name: 'appleTools', draftTicket: id })
        }
        return
      }
      if ('page' in next) openPage(next.page)
      else {
        if (next.filter) setFilter(next.filter)
        switchList(next.tab)
      }
      return
    }
    if ('phonePair' in target) {
      const page = resolvePhoneDestination(target, mobile.snapshot())
      if (page) openPage(page)
      return
    }
    if ('phoneTab' in target) {
      switchList(target.phoneTab)
      return
    }
    if ('workspace' in target) {
      setFilter(target.workspace)
      switchList('Workspace')
      return
    }
    const host = routes.find((h) => h.key === target.hostId)
    const next: Page | undefined =
      host && target.notificationId
        ? { name: 'reminder', hostId: host.key, notificationId: target.notificationId }
        : host && resolveTarget(host, target)
    if (next) openPage(next)
    else if (target === frame.initial) {
      frame.cancel()
      openPage({ name: 'quickTools', tool: 'terminal' })
    } else notice(t('此提醒的授权已失效。', 'This notification is no longer authorized.'))
  }, [
    target,
    frame,
    ready,
    directory.hosts,
    routes,
    mounted,
    place,
    hasOpenSheets,
    settings.resume,
    openPage,
    switchList,
    remember,
    closeCommands,
    setFilter,
    pendingRef,
    t,
    notice,
  ])

  return null
})

// A local phone action arrives with a hydrated, user-selected route. Seed the
// stack before rendering to avoid flashing another inbox under the conversation.
// External intents still go through the deferral and approval checks above.
function phoneDestination(target:LaunchTarget):Page|undefined {
  return resolvePhoneDestination(target, mobile.snapshot(), getComposeMemory())
}

const Navigation = memo(function Navigation({ target, launchReady, direct }: Props) {
  const backToPhone=usePhoneSwitch()
  const {notice,t}=useKit()
  const [origin]=useState(()=>direct&&target?{target,page:phoneDestination(target)}:undefined)
  const portal=!!origin && origin.target===target
  useEffect(()=>{
    if(portal&&!origin.page){
      backToPhone?.()
      notice(t('电脑连接已改变，请重新选择','Computer connection changed. Choose again.'))
    }
  },[portal,origin,backToPhone,t,notice])
  const { dark, c, settings, preferencesReady } = useKit()
  const ready = useSyncExternalStore(mobile.subscribe, isDirectoryReady)
  const device = useDeviceLayout(portal)
  const [sidebarCollapsed, setSidebarCollapsed] = useState(false)
  const toggleSidebar = useCallback(() => {
    if (!device.gap) setSidebarCollapsed((v) => !v)
  }, [device.gap])
  useEffect(() => {
    if (!device.wide && sidebarCollapsed) setSidebarCollapsed(false)
  }, [device.wide, sidebarCollapsed])
  const layoutMetrics = useMemo(() => {
    const canSplit = device.wide
    const collapsed = sidebarCollapsed && !device.gap
    const wide = canSplit && !collapsed
    const detailWidth = wide
      ? Math.max(0, device.safeWidth - device.rail - device.sidebar - device.gap)
      : Math.max(0, device.safeWidth - device.rail)
    return {
      gap: device.gap,
      rail: device.rail,
      sidebar: device.sidebar,
      wide,
      canSplit,
      sidebarCollapsed: collapsed,
      toggleSidebar,
      detailWidth,
    }
  }, [device.gap, device.rail, device.sidebar, device.wide, device.safeWidth, sidebarCollapsed, toggleSidebar])
  const { rail } = layoutMetrics
  const canSplitRef = useRef(layoutMetrics.canSplit)
  canSplitRef.current = layoutMetrics.canSplit
  const navigation = useNavigationContainerRef<TabParams>()
  const [mounted, setMounted] = useState(false)
  const [commands, show] = useState<'keyboard' | 'pointer' | false>(false)
  const commandsRef = useRef(commands)
  commandsRef.current = commands
  const closeCommands = useCallback(() => show(false), [])
  const [filter, setFilter] = useState<WorkspaceFilter>()
  const [place, start] = useState<Place|undefined>(()=>origin?{tab:'Home'}:undefined)
  const placeRef = useRef(place)
  placeRef.current = place
  const pending = useRef(!origin)
  const rememberOrigin = useCommandOrigin()
  const openCommands = useCallback(
    (button?: React.ElementRef<typeof View> | null, viaKeyboard = false) => {
      if (!openSheetCount && AppState.currentState === 'active') {
        if (button !== undefined) rememberOrigin(button)
        pending.current = false
        show(viaKeyboard ? 'keyboard' : 'pointer')
      }
    },
    [rememberOrigin],
  )
  useEffect(() => observeCommands(() => openCommands(null, true)), [openCommands])
  useEffect(() => {
    if(origin)return
    let active = true
    void saving
      .then(() => transport.read(placeKey))
      .catch(() => null)
      .then((raw) => {
        if (active) start(readPlace(raw))
      })
    return () => {
      active = false
    }
  }, [])
  const frame = useContext(WindowContext)
  const remember = useCallback(() => {
    if (!navigation.isReady()) return
    const state = navigation.getRootState()
    if (!state) return
    const current = navigation.getCurrentRoute()
    const page = current?.name === 'Detail' ? (current.params as Page) : undefined
    if (origin) {
      const host = portal && page && 'hostId' in page
        ? routesOf(mobile.snapshot()).find(h => h.key === page.hostId)
        : undefined
      frame.observePage(mobileWindowPage(host, page))
      return
    }
    if (settings.resume)
      savePlace(rememberPlace(state.routes[state.index].name as TabName, page, routesOf(mobile.snapshot())))
  }, [frame, navigation, settings.resume,origin,portal])
  const rememberRef = useRef(remember)
  rememberRef.current = remember
  const switchList = useCallback(
    (name: TabName) => {
      const stack = navigation.getRootState()?.routes.find((r) => r.name === name)?.state
      if (stack?.key && stack.index) navigation.dispatch({ ...StackActions.popToTop(), target: stack.key })
      navigation.navigate(name)
    },
    [navigation],
  )
  const openPage = useCallback(
    (next: Page) => {
      const state = navigation.getRootState()
      if (!state) return
      const tab = state.routes[state.index]
      const top = navigation.getCurrentRoute()
      const here = top?.name === 'Detail' ? (top.params as Page) : undefined
      const resumeVoice = here?.name === 'appleTools' && next.name === 'appleTools' && next.voiceTicket !== undefined
      if (top && tab.state?.key && (resumeVoice || reuseShortcutDraft(here, next))) {
        // Stay on the mounted editor, including any unflushed IME input.
        navigation.dispatch({ ...CommonActions.setParams(next), source: top.key, target: tab.state.key })
        return
      }
      const action = routeAction(here, next)
      if (action === 'ignore') return
      if (tab.state?.key)
        navigation.dispatch({
          ...(action === 'replace' ? StackActions.replace : StackActions.push)('Detail', next),
          target: tab.state.key,
        })
      else navigation.navigate(tab.name as TabName, { screen: 'Detail', params: next, initial: false })
    },
    [navigation],
  )
  useEffect(() => {
    const cleanups = [
      observeShortcut('newConversation', () => {
        const hosts = currentDirectory().hosts
        if (openSheetCount || commandsRef.current || setupOnly(hosts) || !navigation.isReady()) return
        pending.current = false
        openPage(resolveComposePage(hosts, getComposeMemory()))
      }),
      observeShortcut('toggleSidebar', () => {
        if (!canSplitRef.current || openSheetCount || commandsRef.current) return
        toggleSidebar()
      }),
      ...(['Home', 'Workspace', 'Bots', 'Tasks', 'Settings'] as const).map((tabName) =>
        observeShortcut(`tab:${tabName}`, () => {
          if (openSheetCount || commandsRef.current || !navigation.isReady()) return
          pending.current = false
          switchList(tabName)
        }),
      ),
    ]
    return () => cleanups.forEach((fn) => fn())
  }, [navigation, openPage, toggleSidebar, switchList])
  const base = dark ? DarkTheme : DefaultTheme
  const theme = useMemo(
    () => ({
      ...base,
      colors: {
        ...base.colors,
        background: c.bg,
        card: c.bg,
        text: c.text,
        primary: c.accent,
        border: c.border,
      },
    }),
    [base, c],
  )
  const handleCompose = useCallback(
    () => openPage(resolveComposePage(currentDirectory().hosts, getComposeMemory())),
    [openPage],
  )
  const renderTabBar = useCallback(
    (props: BottomTabBarProps) => <Bar {...props} onCompose={handleCompose} />,
    [handleCompose],
  )
  const tabScreenOptions = useMemo(
    () => ({ headerShown: false, tabBarPosition: (rail ? 'left' : 'bottom') as 'left' | 'bottom' }),
    [rail],
  )
  const handleTouchStart = useCallback(() => {
    pending.current = false
    frame.cancel()
  }, [frame])
  const handleNavReady = useCallback(() => {
    setMounted(true)
    if(portal) rememberRef.current()
  }, [portal])
  const handleNavStateChange = useCallback(
    (state: ReturnType<typeof navigation.getRootState>) => {
      if(portal && state?.routes[state.index]?.name==='Home' && navigation.getCurrentRoute()?.name==='List'){
        backToPhone?.()
        return
      }
      const currentPlace = placeRef.current
      // The nested tab stack first announces its List route during hydration.
      // This is not a navigation gesture and must not erase a pending detail.
      if (
        pending.current &&
        currentPlace?.detail &&
        state?.routes[state.index].name === currentPlace.tab &&
        navigation.getCurrentRoute()?.name === 'List'
      )
        return
      pending.current = false
      rememberRef.current()
    },
    [navigation,portal,backToPhone],
  )
  const handleCommandNavigate = useCallback(
    (to: TabName | Page) => {
      if (typeof to === 'string') switchList(to)
      else openPage(to)
    },
    [switchList, openPage],
  )
  const readyToRender = Boolean(ready && place && preferencesReady && launchReady)
  const initialRouteName: TabName =
    readyToRender && settings.resume && currentDirectory().hosts.length && !target && place ? place.tab : 'Home'
  return (
    <>
      <DirectoryEffects
        target={portal?undefined:target}
        mounted={mounted}
        place={place}
        pendingRef={pending}
        openPage={openPage}
        switchList={switchList}
        remember={remember}
        closeCommands={closeCommands}
        setFilter={setFilter}
      />
      {!readyToRender ? (
        <LaunchSplash />
      ) : (
        <LayoutMetricsContext.Provider value={layoutMetrics}>
          <CommandContext.Provider value={openCommands}>
            <SheetPresence.Provider value={updateOpenSheets}>
              <FilterContext.Provider value={filter}>
                <View style={[styles.page, { marginLeft: device.avoid }]} onTouchStart={handleTouchStart}>
                  <DirectPhoneContext.Provider value={portal}>
                  <NavigationContainer
                    initialState={origin?.page?{index:0,routes:[{name:'Home',state:{index:1,routes:[{name:'List'},{name:'Detail',params:origin.page}]}}]}:undefined}
                    ref={navigation}
                    theme={theme}
                    onReady={handleNavReady}
                    onStateChange={handleNavStateChange}
                  >
                    <Tabs.Navigator
                      initialRouteName={initialRouteName}
                      backBehavior="history"
                      tabBar={renderTabBar}
                      screenOptions={tabScreenOptions}
                    >
                      {names.map((name) => (
                        <Tabs.Screen key={name} name={name} component={TabStack} />
                      ))}
                    </Tabs.Navigator>
                  </NavigationContainer>
                  </DirectPhoneContext.Provider>
                </View>
              </FilterContext.Provider>
            </SheetPresence.Provider>
            {device.tray && <DesktopTabletop open={openPage} go={switchList}
              compose={handleCompose} search={() => openCommands(null)} />}
            {commands && (
              <Commands
                instant={commands === 'keyboard'}
                context={navigation.getCurrentRoute()?.params as Page | undefined}
                close={closeCommands}
                navigate={handleCommandNavigate}
              />
            )}
          </CommandContext.Provider>
        </LayoutMetricsContext.Provider>
      )}
    </>
  )
})
const dockOrder: readonly TabName[] = ['Home', 'Bots', 'Tasks', 'Settings']
const railOrder: readonly TabName[] = ['Home', 'Workspace', 'Bots', 'Tasks', 'Settings']

/**
 * Thin shell: on phones inside any Detail screen (Conversation, NewConversation, Tools, etc.),
 * returns null BEFORE subscribing to store selectors, keyboard state, safe area, or animation hooks.
 */
const Bar = memo(function Bar(props: BottomTabBarProps & { onCompose: () => void }) {
  const { rail } = useLayoutMetrics()
  const activeRoute = props.state.routes[props.state.index]
  const current = activeRoute?.state
  const inDetail = (current?.index ?? 0) > 0 || !!current?.routes.some((r) => r.name === 'Detail')
  const wasHiddenInDetail = useRef(false)
  const animateReturn = !inDetail && !rail && wasHiddenInDetail.current
  wasHiddenInDetail.current = inDetail && !rail
  const direct=useContext(DirectPhoneContext)
  if (activeRoute?.name==='Home' && !rail && (direct || Platform.OS==='ios')) return null
  if (inDetail && !rail) return null
  return <BarContent {...props} inDetail={inDetail} animateMount={animateReturn} />
})

function BarContent({
  state,
  navigation,
  onCompose,
  inDetail,
  animateMount,
}: { onCompose: () => void; inDetail: boolean; animateMount: boolean } & BottomTabBarProps) {
  const openCommands = React.useContext(CommandContext)
  const { c, t, feedback, reduceMotion } = useKit()
  const insets = useSafeAreaInsets()
  const chatCount = useSyncExternalStore(mobile.subscribe, selectBarChatBadge)
  const botCount = useSyncExternalStore(mobile.subscribe, selectBarBotBadge)
  const isSetup = useSyncExternalStore(mobile.subscribe, selectBarIsSetup)
  const { height, width, fontScale } = useWindowMetrics()
  const { rail, gap, canSplit, sidebarCollapsed, toggleSidebar } = useLayoutMetrics()

  const activeRoute = state?.routes[state.index]
  const activeName = activeRoute?.name as TabName | undefined
  const current = activeRoute?.state
  const keyboard = useKeyboardOpen(!inDetail || Boolean(rail))

  const order = rail ? railOrder : dockOrder
  const visibleRoutes = useMemo(
    () =>
      order.flatMap((name) => {
        const route = state.routes.find((item) => item.name === name)
        return route ? [{ name, key: route.key }] : []
      }),
    [state?.routes, order],
  )
  const activeDockIndex = Math.max(
    0,
    visibleRoutes.findIndex(
      (r) => r.name === activeName || (!rail && r.name === 'Home' && activeName === 'Workspace'),
    ),
  )

  const slider = useSegmentTrack(
    rail ? 0 : visibleRoutes.length,
    activeDockIndex,
    reduceMotion,
    (nextIdx) => {
      const targetRoute = visibleRoutes[nextIdx]
      if (!targetRoute) return
      const event = navigation.emit({
        type: 'tabPress',
        target: targetRoute.key,
        canPreventDefault: true,
      })
      if (!event.defaultPrevented) {
        feedback('select')
        navigation.navigate(targetRoute.name)
      }
    },
    () => feedback('select'),
  )

  const composeSpring = useScalePress(reduceMotion, 0.96)
  const switcherSpring = useScalePress(reduceMotion, 0.96)
  const dockHidden = (activeName === 'Home' && isSetup) || (!rail && (keyboard || inDetail))
  const [dockEnter] = useState(() => new Animated.Value(dockHidden || (animateMount && !reduceMotion) ? 0 : 1))
  const prevDockHidden = useRef(dockHidden || animateMount)
  useEffect(() => {
    const wasHidden = prevDockHidden.current
    prevDockHidden.current = dockHidden
    if (!dockHidden && wasHidden) {
      if (reduceMotion) {
        dockEnter.setValue(1)
        return
      }
      dockEnter.setValue(0)
      Animated.timing(dockEnter, {
        toValue: 1,
        duration: 180,
        easing: EASE_OUT,
        useNativeDriver: true,
        isInteraction: false,
      }).start()
    } else if (dockHidden) {
      dockEnter.setValue(0)
    }
  }, [dockHidden, reduceMotion, dockEnter])

  // Leave an escape route on other tabs (deep links and removing the last device).
  if (dockHidden) return null

  const labels: Record<TabName, string> = {
    Home: t('对话', 'Chats'),
    Bots: 'Bots',
    Workspace: t('项目', 'Projects'),
    Tasks: t('任务', 'Tasks'),
    Settings: t('设置', 'Settings'),
  }
  const badgeScale = Math.min(1.2, Math.max(1, fontScale))
  const badgeSize = Math.round(16 * badgeScale) + 2

  const children = visibleRoutes.map((route, idx) => {
    const name = route.name as TabName
    const selected = idx === activeDockIndex
    const Icon = navigationGlyphs[name]
    const color = selected ? c.text : c.muted
    const badge = name === 'Home' ? chatCount : name === 'Bots' ? botCount : 0
    return (
      <Pressable
        key={route.key}
        accessibilityRole="tab"
        accessibilityState={{ selected }}
        accessibilityLabel={labels[name] + (badge ? t('，待处理 ' + badge, ', ' + badge + ' need you') : '')}
        accessibilityHint={t('长按打开快速前往', 'Long press for the quick switcher')}
        delayLongPress={440}
        pressRetentionOffset={8}
        onLayout={rail ? undefined : (e) => slider.measure(idx, e.nativeEvent.layout)}
        onLongPress={(e) => {
          feedback('confirm')
          openCommands(typeof e.currentTarget === 'number' ? null : e.currentTarget)
        }}
        onPress={() => {
          const event = navigation.emit({ type: 'tabPress', target: route.key, canPreventDefault: true })
          if (event.defaultPrevented) return
          feedback('select')
          if (name !== activeName) {
            navigation.navigate(route.name)
          } else if (current?.key && current.index && current.index > 0) {
            navigation.dispatch({ ...StackActions.popToTop(), target: current.key })
          } else {
            emitTabReselect(name)
          }
        }}
        style={({ pressed }) => [
          styles.centered,
          {
            flex: rail ? undefined : 1,
            minHeight: rail ? 56 : 50,
            borderRadius: rail ? corners.field : corners.pill,
            borderCurve: 'continuous',
            gap: 2,
            paddingVertical: 5,
            paddingHorizontal: 4,
            opacity: pressed ? 0.72 : 1,
          },
        ]}
      >
        {Boolean(rail) && selected && (
          <TabPill color={c.dockActive} border={c.glassBorder} shadow={c.shadow} radius={16} />
        )}
        <View style={[styles.centered, { width: 44, height: 22 }]}>
          <Icon
            color={color}
            size={20}
            strokeWidth={selected ? 2 : 1.75}
            cutout={selected ? c.dockActive : undefined}
          />
          {!!badge && (
            <View
              style={[
                styles.centered,
                {
                  position: 'absolute',
                  start: 27,
                  top: -4,
                  borderWidth: 1.5,
                  borderColor: selected ? c.dockActive : c.bg,
                  borderRadius: badgeSize / 2,
                  minWidth: badgeSize,
                  height: badgeSize,
                  paddingHorizontal: 4,
                  backgroundColor: c.warning,
                },
              ]}
            >
              <Txt
                kind="meta"
                allowFontScaling={false}
                style={{
                  fontWeight: '700',
                  color: '#ffffff',
                  fontSize: Math.round(10 * badgeScale),
                  lineHeight: badgeSize - 3,
                }}
              >
                {badge > 99 ? '99+' : badge}
              </Txt>
            </View>
          )}
        </View>
        <Txt
          kind="meta"
          numberOfLines={1}
          style={{
            fontSize: 10.5,
            lineHeight: 14,
            letterSpacing: 0.1,
            maxWidth: '100%',
            fontWeight: selected ? '600' : '500',
            textAlign: 'center',
            color,
          }}
        >
          {labels[name]}
        </Txt>
      </Pressable>
    )
  })

  const composeButton = !isSetup && (
    <Animated.View style={{ transform: [{ scale: composeSpring.scale }], alignSelf: 'center' }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('新建对话', 'New conversation')}
        onPressIn={composeSpring.onPressIn}
        onPressOut={composeSpring.onPressOut}
        onPress={() => {
          feedback('select')
          onCompose()
        }}
        style={({ pressed }) => [
          styles.centered,
          {
            width: Math.max(touch, 52),
            height: Math.max(touch, 52),
            borderRadius: corners.pill,
            borderCurve: 'continuous',
            backgroundColor: Platform.OS === 'android' ? c.card : c.glass,
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: Platform.OS === 'android' ? c.border : c.glassBorder,
            boxShadow: `0 8px 20px -8px ${c.shadowStrong}`,
            opacity: pressed ? 0.85 : 1,
          },
        ]}
      >
        <ComposeGlyph color={c.text} size={20} strokeWidth={1.85} />
      </Pressable>
    </Animated.View>
  )

  return rail ? (
    <View
      style={{
        width: rail + insets.left,
        paddingLeft: insets.left,
        borderRightWidth: StyleSheet.hairlineWidth,
        borderColor: c.border,
        backgroundColor: c.bg,
      }}
    >
      <ScrollView
        showsVerticalScrollIndicator={false}
        contentContainerStyle={{
          flexGrow: 1,
          paddingTop: Math.max(height < 440 ? 8 : 14, insets.top + 8),
          paddingBottom: Math.max(height < 440 ? 8 : 14, insets.bottom + 8),
          paddingHorizontal: 8,
          gap: 6,
        }}
      >
        {composeButton && <View style={{ marginBottom: 4 }}>{composeButton}</View>}
        {canSplit && !gap && !isSetup && inDetail && (
          <View style={[styles.centered, { marginBottom: 4 }]}>
            <IconButton
              icon={sidebarCollapsed ? PanelLeftOpen : PanelLeftClose}
              size={18}
              fill={sidebarCollapsed ? c.soft : undefined}
              color={sidebarCollapsed ? c.accent : c.muted}
              label={
                sidebarCollapsed
                  ? t('展开侧边栏', 'Show sidebar')
                  : t('收起侧边栏', 'Hide sidebar')
              }
              onPress={() => {
                feedback('select')
                toggleSidebar()
              }}
            />
          </View>
        )}
        {children}
        {!isSetup && (
          <View style={[styles.centered, { marginTop: 'auto', paddingTop: 12 }]}>
            <Animated.View style={{ width: '100%', transform: [{ scale: switcherSpring.scale }] }}>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={t('快速前往', 'Quick switcher')}
                onPressIn={switcherSpring.onPressIn}
                onPressOut={switcherSpring.onPressOut}
                onPress={(e) => {
                  feedback('select')
                  openCommands(typeof e.currentTarget === 'number' ? null : e.currentTarget)
                }}
                style={({ pressed }) => [
                  styles.centered,
                  {
                    width: '100%',
                    minHeight: 50,
                    borderRadius: corners.field,
                    borderCurve: 'continuous',
                    gap: 2,
                    paddingVertical: 6,
                    backgroundColor: pressed ? c.hover : c.surface,
                    borderWidth: StyleSheet.hairlineWidth,
                    borderColor: c.border,
                  },
                ]}
              >
                <Search size={17} strokeWidth={1.85} color={c.secondary} />
                <Txt kind="mono" style={{ fontSize: 10, lineHeight: 13, color: c.muted }}>
                  {Platform.OS === 'ios' ? '⌘K' : 'Ctrl K'}
                </Txt>
              </Pressable>
            </Animated.View>
          </View>
        )}
      </ScrollView>
    </View>
  ) : (
    <Animated.View
      pointerEvents="box-none"
      style={{
        position: 'absolute',
        left: 0,
        right: 0,
        bottom: 0,
        flexDirection: 'row',
        alignItems: 'center',
        gap: width < 340 ? 6 : 10,
        paddingLeft: (width < 340 ? 10 : 14) + insets.left,
        paddingRight: (width < 340 ? 10 : 14) + insets.right,
        paddingTop: 28,
        paddingBottom: Math.max(8, insets.bottom + 2),
        backgroundImage: easedBackdropGradient(c.bg, 40),
        opacity: dockEnter,
        transform: [
          {
            translateY: dockEnter.interpolate({
              inputRange: [0, 1],
              outputRange: [10, 0],
            }),
          },
        ],
      }}
    >
      <View
        {...slider.handlers}
        style={{
          flex: 1,
          flexDirection: 'row',
          padding: 4,
          borderRadius: corners.pill,
          borderCurve: 'continuous',
          backgroundColor: Platform.OS === 'android' ? c.surface : c.glass,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: Platform.OS === 'android' ? c.border : c.glassBorder,
          boxShadow: `0 10px 24px -10px ${c.shadowStrong}`,
        }}
      >
        {slider.frame ? (
          <Animated.View
            pointerEvents="none"
            style={{
              position: 'absolute',
              ...(I18nManager.isRTL ? { end: 0 } : { start: 0 }),
              top: slider.frame.y,
              width: slider.frame.width,
              height: slider.frame.height,
              borderRadius: corners.pill,
              borderCurve: 'continuous',
              backgroundColor: c.dockActive,
              borderWidth: StyleSheet.hairlineWidth,
              borderColor: c.glassBorder,
              boxShadow: `0 1px 3px ${c.shadow}`,
              transform: [{ translateX: Animated.subtract(slider.track, slider.frame.width / 2) }],
            }}
          />
        ) : null}
        {children}
      </View>
      {composeButton}
    </Animated.View>
  )
}

// High-frequency tab rail indicator: crisp active pill with zero scaleX corner smearing or uninvited bounce.
function TabPill({
  color,
  border,
  shadow,
  radius = 999,
}: {
  color: string
  border: string
  shadow: string
  radius?: number
}) {
  return (
    <View
      pointerEvents="none"
      style={[
        StyleSheet.absoluteFill,
        {
          borderRadius: radius,
          borderCurve: 'continuous',
          backgroundColor: color,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: border,
          boxShadow: `0 1px 3px ${shadow}`,
        },
      ]}
    />
  )
}
type Navigator = NativeStackNavigationProp<StackParams, keyof StackParams>
function useStackFlow(navigation: Navigator, master = false) {
  // All transitions pass here, including asynchronous create and login results.
  // A detached screen can finish its write, but must not navigate on a different tab.
  return useMemo(() => {
    const visible = () => navigation.isFocused()
    const move = (next: Page, replace: boolean) => {
      if (!visible()) return
      const state = navigation.getState()
      const current = state.routes[state.index]
      const action = routeAction(current?.name === 'Detail' ? current.params : undefined, next)
      if (action === 'ignore') return
      if (master && state.index > 0) {
        navigation.reset({
          index: 1,
          routes: [
            { name: 'List', key: state.routes[0]?.key },
            { name: 'Detail', params: next },
          ],
        })
      } else if ((replace || action === 'replace') && state.index > 0) navigation.replace('Detail', next)
      else navigation.push('Detail', next)
    }
    return {
      open: (next: Page) => move(next, false),
      replace: (next: Page) => move(next, true),
      showDraft: (hostId: string, conversationId: string) => {
        if (!visible()) return
        const state = navigation.getState()
        const next = returnToDraft(state.routes[state.index - 1]?.params, hostId, conversationId)
        if (next) move(next, true)
        else navigation.goBack()
      },
      back: () => {
        if (visible()) navigation.goBack()
      },
      root: () => {
        if (visible()) navigation.popToTop()
      },
      tab: (key: TabName) => {
        if (visible()) navigation.getParent()?.navigate(key)
      },
      isVisible: visible,
    }
  }, [navigation, master])
}

const TabRootContext = React.createContext<TabName>('Home')

const TabListContent = memo(function TabListContent({ tab }: { tab: TabName }) {
  const filter = React.useContext(FilterContext)
  const direct=useContext(DirectPhoneContext)
  if (tab === 'Home' && direct) return null
  if (tab === 'Home' && Platform.OS==='ios')return <AppleTools standalone/>
  if (tab === 'Home') return <Home />
  if (tab === 'Bots') return <Bots />
  if (tab === 'Workspace') return <Workspace filter={filter} />
  if (tab === 'Settings') return <Settings asTab />
  return <Tasks />
})

function TabStack({ route }: { route: { name: TabName } }) {
  const { c, dark, reduceMotion } = useKit()
  const { canSplit } = useLayoutMetrics()
  const stackScreenOptions = useMemo(
    () => ({
      headerShown: false,
      contentStyle: { backgroundColor: c.bg },
      animation: (reduceMotion || canSplit ? 'none' : Platform.OS === 'android' ? 'slide_from_right' : 'default') as
        | 'none'
        | 'slide_from_right'
        | 'default',
      gestureEnabled: true,
      fullScreenGestureEnabled: Platform.OS === 'ios',
      // In iOS Release builds react-native-screens owns statusBarStyle per screen;
      // bind it explicitly to Kivio's active theme so icons never turn invisible.
      ...(Platform.OS === 'ios'
        ? { statusBarStyle: (dark ? 'light' : 'dark') as 'light' | 'dark', statusBarAnimation: 'fade' as const }
        : {}),
    }),
    [c.bg, dark, reduceMotion, canSplit],
  )
  const renderColumnsLayout = useCallback(
    ({
      state,
      descriptors,
      children,
    }: {
      state: { index: number; routes: { key: string; params?: Page }[] }
      descriptors: Record<string, { navigation: unknown }>
      children: React.ReactNode
    }) => (
      <Columns
        tab={route.name}
        index={state.index}
        selection={state.routes[state.index]?.params}
        active={descriptors[state.routes[state.index]!.key]!.navigation as Navigator}
      >
        {children}
      </Columns>
    ),
    [route.name],
  )
  const returnTab = useRef<NonNullable<React.ContextType<typeof LocalTabs>>['current']>(null)
  return (
    <TabRootContext.Provider value={route.name}>
      <LocalTabs.Provider value={route.name==='Home' && Platform.OS==='ios' ? returnTab : null}>
      <Stack.Navigator
        screenOptions={stackScreenOptions}
        layout={renderColumnsLayout}
      >
        <Stack.Screen name="List" component={ListScreen} />
        <Stack.Screen name="Detail" component={Screen} />
      </Stack.Navigator>
      </LocalTabs.Provider>
    </TabRootContext.Provider>
  )
}

// Wide split-view layout (iPad / Android tablet / foldable): keeps a persistent collapsible
// sidebar list beside the detail stack. On phones, ListScreen renders directly inside the native
// stack so iOS/Android push & interactive swipe-back reveal the real list smoothly.
function Columns({
  tab,
  index,
  active,
  selection,
  children,
}: {
  tab: TabName
  index: number
  active: Navigator
  selection?: Page
  children: React.ReactNode
}) {
  const metrics = useLayoutMetrics()
  const { sidebar, sidebarCollapsed, toggleSidebar } = metrics
  const { c } = useKit()
  const insets = useSafeAreaInsets()
  const master = useStackFlow(active, true)
  // Always keep the sidebar visible when no detail is open yet so the user is never stranded.
  // Resizing across a split threshold must not reparent the stack. A live
  // terminal, file selection or unsent draft stays mounted in the same subtree.
  const direct = useContext(DirectPhoneContext)
  const linked = tab === 'Home' && (direct || Platform.OS === 'ios')
  const linkedDetail = selection && ['chat','new','tools'].includes(selection.name)
  const allowSidebar = metrics.canSplit && (!linked || !!linkedDetail || metrics.gap > 0 && index > 0)
  const showSidebar = allowSidebar && (!sidebarCollapsed || index === 0)
  const context = useMemo(
    () => ({
      ...master,
      open: (next: Page) => {
        if (sidebarCollapsed && index === 0) toggleSidebar()
        master.open(next)
      },
      replace: (next: Page) => {
        if (sidebarCollapsed && index === 0) toggleSidebar()
        master.replace(next)
      },
      selection,
    }),
    [master, selection, sidebarCollapsed, index, toggleSidebar],
  )
  const detailMetrics = useMemo(() => {
    const detailWidth = showSidebar
      ? Math.max(0, metrics.detailWidth - (metrics.wide ? 0 : sidebar))
      : metrics.detailWidth + (metrics.wide ? sidebar : 0)
    return { ...metrics, canSplit:allowSidebar, wide: showSidebar, detailWidth }
  }, [metrics, showSidebar, sidebar,allowSidebar])
  return (
    <View style={{ flex: 1, flexDirection: 'row' }}>
      {showSidebar && (
        <View
          style={{
            width: sidebar,
            marginRight: metrics.gap,
            borderRightWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
          }}
        >
          <ListAtRoot.Provider value={index === 0}>
            <ListPaneWidth.Provider value={sidebar || null}>
              <FlowContext.Provider value={context}>
                {linked ? <LinkedSessions selection={selection}/> : <TabListContent tab={tab} />}
              </FlowContext.Provider>
            </ListPaneWidth.Provider>
          </ListAtRoot.Provider>
        </View>
      )}
      <LayoutMetricsContext.Provider value={detailMetrics}>
        <View style={{ flex: 1, minWidth: 0, paddingRight: metrics.rail ? insets.right : 0, backgroundColor: c.bg }}>{children}</View>
      </LayoutMetricsContext.Provider>
    </View>
  )
}

/** Reuse the phone's computer directory inside the tablet sidebar. Going
 * back returns to the same selected workspace, even after a rotation. */
function LinkedSessions({ selection }: { selection?: Page }) {
  const flow = useFlow()
  const actions: ComputerActions = useRef(null)
  const safe = useSafeAreaInsets()
  const { c, t, notice } = useKit()
  const selected =
    selection?.name === 'chat'
      ? selection.conversationId
      : selection?.name === 'tools'
        ? selection.id
        : undefined
  return (
    <View
      style={{
        flex: 1,
        paddingTop: safe.top,
        paddingLeft: safe.left,
        paddingBottom: safe.bottom,
        backgroundColor: c.surface,
      }}
    >
      <ComputerHome
        actions={actions}
        panel={{
          back: flow.root,
          selected,
          host: selection && 'hostId' in selection ? selection.hostId : undefined,
        }}
        manage={flow.root}
        go={(target) => {
          const next = phoneDestination(target)
          if (next) flow.open(next)
          else notice(t('工作区已变化，请重新选择', 'The workspace changed. Choose again.'))
        }}
      />
    </View>
  )
}

function ShortcutHint({ keys, label }: { keys: string; label: string }) {
  const { c } = useKit()
  return (
    <View style={[styles.row, { gap: 6 }]}>
      <View
        style={{
          paddingHorizontal: 7,
          paddingVertical: 2.5,
          borderRadius: corners.icon,
          backgroundColor: c.surface,
          borderWidth: StyleSheet.hairlineWidth,
          borderColor: c.border,
        }}
      >
        <Txt kind="mono" style={{ fontSize: 11, lineHeight: 14, color: c.secondary }}>
          {keys}
        </Txt>
      </View>
      <Txt kind="meta" style={{ fontSize: 12 }}>
        {label}
      </Txt>
    </View>
  )
}

function FocusedKeyboardSpacer({
  baseInset,
  backgroundColor,
  reduceMotion,
}: {
  baseInset: number
  backgroundColor: string
  reduceMotion: boolean
}) {
  const focused = useIsFocused()
  return (
    <KeyboardBottomSpacer
      baseInset={baseInset}
      backgroundColor={backgroundColor}
      active={focused}
      reduceMotion={reduceMotion}
    />
  )
}

function SplitListPlaceholder({
  tab,
  flow,
}: {
  tab: TabName
  flow: ReturnType<typeof useStackFlow>
}) {
  const hasHosts = useSyncExternalStore(mobile.subscribe, selectHasHosts)
  const { c, t } = useKit()
  const insets = useSafeAreaInsets()
  const mod = Platform.OS === 'ios' ? '⌘' : 'Ctrl+'
  const meta =
    tab === 'Workspace'
      ? {
          icon: Folder,
          title: t('选择项目对话', 'Select a thread'),
          body: t(
            '从左侧项目或工作集打开已有对话，或直接开始新的工作。',
            'Pick a thread on the left, or start a new conversation.',
          ),
          canCompose: hasHosts,
        }
      : tab === 'Bots'
        ? {
            icon: navigationGlyphs.Bots,
            title: t('选择一位 Bot 同事', 'Select a Bot'),
            body: t(
              '点选左侧 Bot 进入主对话，长按查看资料与待办事项。',
              'Select a Bot on the left to open its chat, or long press for details.',
            ),
            canCompose: false,
          }
        : tab === 'Tasks'
          ? {
              icon: navigationGlyphs.Tasks,
              title: t('选择一项任务', 'Select a task'),
              body: t(
                '点选左侧定时任务或自动化计划查看运行记录与执行时间。',
                'Pick a schedule or automation on the left to inspect runs and controls.',
              ),
              canCompose: false,
            }
          : tab === 'Settings'
            ? {
                icon: navigationGlyphs.Settings,
                title: t('设备与偏好设置', 'Settings and devices'),
                body: t(
                  '在左侧点选电脑、网络代理、通知活动或模型用量查看详细信息。',
                  'Choose a computer, network proxy, notifications, or usage on the left to inspect details.',
                ),
                canCompose: false,
              }
            : {
                icon: MessageSquareText,
                title: t('选择一项工作', 'Choose a conversation'),
                body: t(
                  '从左侧列表选择对话继续协作，或随时新建对话。',
                  'Pick a conversation on the left, or start a new one anytime.',
                ),
                canCompose: hasHosts,
              }

  return (
    <View
      style={[
        styles.page,
        styles.centered,
        {
          backgroundColor: c.bg,
          paddingHorizontal: 32,
          paddingTop: insets.top,
          paddingBottom: insets.bottom,
        },
      ]}
    >
      <Empty icon={meta.icon} title={meta.title} body={meta.body}>
        {meta.canCompose && (
          <Button
            icon={Plus}
            label={t('新建对话', 'New conversation')}
            onPress={() => flow.open(resolveComposePage(currentDirectory().hosts, getComposeMemory()))}
          />
        )}
        <View
          style={[
            styles.wrap,
            { justifyContent: 'center', gap: 12, marginTop: 18, maxWidth: 420 },
          ]}
        >
          <ShortcutHint keys={`${mod}K`} label={t('快速前往', 'Quick switcher')} />
          <ShortcutHint keys={`${mod}N`} label={t('新建对话', 'New chat')} />
          <ShortcutHint keys={`${mod}\\`} label={t('收起侧栏', 'Toggle sidebar')} />
          <ShortcutHint keys={`${mod}↵`} label={t('发送消息', 'Send')} />
        </View>
      </Empty>
    </View>
  )
}

function ListScreen({ navigation }: NativeStackScreenProps<StackParams, 'List'>) {
  const tab = React.useContext(TabRootContext)
  const { canSplit, rail } = useLayoutMetrics()
  const { c, reduceMotion } = useKit()
  const insets = useSafeAreaInsets()
  const flow = useStackFlow(navigation, true)
  const focused = useIsFocused()
  const pageStyle = useMemo(
    () => [
      styles.page,
      {
        backgroundColor: c.bg,
        paddingLeft: rail ? 0 : insets.left,
        paddingRight: rail ? 0 : insets.right,
      },
    ],
    [c.bg, rail, insets.left, insets.right],
  )

  if (canSplit && !(tab === 'Home' && Platform.OS === 'ios')) {
    return <SplitListPlaceholder tab={tab} flow={flow} />
  }

  return (
    <ListAtRoot.Provider value={focused}>
      <ListPaneWidth.Provider value={null}>
        <FlowContext.Provider value={flow}>
          <View style={pageStyle}>
            <TabListContent tab={tab} />
            <KeyboardBottomSpacer baseInset={0} backgroundColor={c.bg} active={focused} reduceMotion={reduceMotion} />
          </View>
        </FlowContext.Provider>
      </ListPaneWidth.Provider>
    </ListAtRoot.Provider>
  )
}
function Screen({ route, navigation }: NativeStackScreenProps<StackParams, 'Detail'>) {
  const flow = useStackFlow(navigation)
  const { canSplit, rail } = useLayoutMetrics()
  const { c, reduceMotion } = useKit()
  const insets = useSafeAreaInsets()
  const atDetailRoot = canSplit && navigation.getState().index === 1
  const hasDockedComposer = route.params.name === 'chat' || route.params.name === 'new' || route.params.name === 'appleTools'
  const dockBaseInset = hasDockedComposer ? insets.bottom : 0
  const pageStyle = useMemo(
    () => [
      styles.page,
      {
        backgroundColor: c.bg,
        paddingLeft: rail ? 0 : insets.left,
        paddingRight: rail ? 0 : insets.right,
      },
    ],
    [c.bg, rail, insets.left, insets.right],
  )
  return (
    <DetailAtRoot.Provider value={atDetailRoot}>
      <FlowContext.Provider value={flow}>
        <View style={pageStyle}>
          <Detail page={route.params} />
          <FocusedKeyboardSpacer
            baseInset={dockBaseInset}
            backgroundColor={c.bg}
            reduceMotion={reduceMotion}
          />
        </View>
      </FlowContext.Provider>
    </DetailAtRoot.Provider>
  )
}
const Detail = memo(function Detail({ page: p }: { page: Page }) {
  const flow = useFlow(),
    { t, notice } = useKit()
  const h = useHost(
    'hostId' in p ? p.hostId : undefined,
    p.name === 'chat',
    p.name === 'device' || p.name === 'reminder',
  )
  const quoting = useRef(false)
  switch (p.name) {
    case 'settings':
      return <Settings />
    case 'link':
      return <LinkAccount fromPhone={p.fromPhone} />
    case 'pair':
      return <Pair fromPhone={p.fromPhone} scanNow={p.scanNow} />
    case 'notifications':
      return <Notifications />
    case 'proxy':
      return <NetworkProxy />
    case 'feed':
      return <FeedList section={p.section} />
    case 'choose':
      return <Workspace choose draftTicket={p.draftTicket} />
    case 'appleConnect':
      return (
        <>
          <Header title={t('连接电脑', 'Connect a computer')} onBack={flow.back} />
          <ScrollView contentContainerStyle={{ flexGrow: 1, paddingBottom: 42 }} keyboardShouldPersistTaps="handled">
            <Welcome computerOnly />
          </ScrollView>
        </>
      )
    case 'appleTools':
      return <AppleTools draftTicket={p.draftTicket} voiceTicket={p.voiceTicket} scheduleId={p.scheduleId} />
    case 'quickTools':
      return <QuickTools key={p.tool} tool={p.tool} />
    case 'usage':
      return <Usage />
    case 'receipts':
      return <Receipts />
    case 'runs':
      return <Tasks history />
    case 'desktopTasks':
      return <Tasks fromPhone />
  }
  if (!h || (p.name !== 'device' && ['login', 'revoked', 'approval', 'mismatch'].includes(h.status)))
    return (
      <>
        <Header title="Kivio" onBack={flow.back} />
        <Empty icon={Unlink} title={t('此授权已不可用', 'Authorization unavailable')} />
      </>
    )
  switch (p.name) {
    case 'reminder':
      return <Reminder host={h} page={p} />
    case 'device':
      return <DeviceDetails host={h} />
    case 'chat':
      return <Conversation host={h} page={p} />
    case 'new':
      return <NewConversation host={h} {...p} />
    case 'bot':
      return <BotDetails host={h} id={p.id} />
    case 'team':
      return <Team host={h} {...p} />
    case 'item':
      return <BotItemView host={h} id={p.id} botId={p.botId} />
    case 'task':
      return <TaskDetails host={h} {...p} />
    case 'tools':
      return (
        <Development
          hostId={h.key}
          conversationId={p.id}
          initial={p.initial}
          diffId={p.diffId}
          initialPath={p.initialPath}
          initialFolder={p.initialFolder}
          onBack={flow.back}
          onQuote={(text: string) => {
            if (quoting.current || !flow.isVisible()) return
            quoting.current = true
            const current = () => routesOf(mobile.snapshot()).find((x) =>
              x.key === h.key && x.environmentId === h.environmentId && x.hostKeyId === h.hostKeyId &&
              !['revoked', 'login', 'approval', 'mismatch', 'upgrade'].includes(x.status),
            )
            const latestHost = current()
            if (!latestHost) {
              quoting.current = false
              notice(t('请重新核验电脑后再引用', 'Verify this computer before quoting'))
              return
            }
            flushLiveDraft(latestHost, p.id)
              .then(async () => {
                const host = current()
                if (!host || !flow.isVisible()) throw new Error('computer changed')
                const nextDraft = [host.drafts[p.id], text].filter(Boolean).join('\n')
                await mobile.draft(host.key,p.id,nextDraft)
                if (!current()) throw new Error('computer changed')
                if (flow.isVisible()) flow.showDraft(h.key,p.id)
              })
              .catch(() => {
                quoting.current = false
                notice(t('无法保存引用', 'Could not save quote'))
              })
          }}
        />
      )
  }
})

function Reminder({ host, page }: { host: Host; page: Extract<Page, { name: 'reminder' }> }) {
  const flow = useFlow()
  const { t } = useKit(),
    { busy, run } = useAction()
  const [checked, check] = useState(false)
  const [revision, refresh] = useState(0)
  const waiting = host.status === 'connecting' || (host.status === 'online' && !checked)
  useFocusEffect(
    useCallback(() => {
      check(false)
      if (host.status !== 'online') return
      let active = true
      void mobile
        .refreshInbox(host.key)
        .then(() => {
          if (!active || !flow.isVisible()) return
          const current = routesOf(mobile.snapshot()).find((h) => h.key === host.key)
          const event = current?.notices.find((n) => n.id === page.notificationId)
          if (!event || !currentInboxEntry(current, host, event)) return
          const next = current && resolveTarget(current, page)
          if (next?.name === 'chat') flow.replace(next)
        })
        .catch(() => {})
        .finally(() => {
          if (active) check(true)
        })
      return () => {
        active = false
      }
    }, [host.key, host.status, page, flow, revision]),
  )
  return (
    <>
      <Header title={host.label} subtitle={freshness(host, t)} onBack={flow.back} />
      <Empty
        icon={Inbox}
        title={
          waiting
            ? t('正在核对提醒', 'Checking notification')
            : host.status === 'online'
              ? t('原提醒已过期或不可用', 'This notification expired or is unavailable')
              : t('连接电脑后查看原提醒', 'Reconnect to verify this notification')
        }
      >
        <Button
          variant="secondary"
          label={t('刷新', 'Refresh')}
          busy={busy}
          onPress={() =>
            run(async () => {
              await mobile.refresh()
              refresh((v) => v + 1)
            })
          }
        />
      </Empty>
    </>
  )
}
