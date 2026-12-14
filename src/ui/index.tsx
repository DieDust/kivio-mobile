import { routesOf } from '../core/devices'
import React, { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import { AppState, Keyboard, Platform, ScrollView, StyleSheet, View, useWindowDimensions } from 'react-native'
import {
  NavigationContainer,
  useFocusEffect,
  DefaultTheme,
  DarkTheme,
  StackActions,
  useNavigationContainerRef,
  type NavigatorScreenParams,
} from '@react-navigation/native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { createBottomTabNavigator, type BottomTabBarProps } from '@react-navigation/bottom-tabs'
import {
  createNativeStackNavigator,
  type NativeStackScreenProps,
  type NativeStackNavigationProp,
} from '@react-navigation/native-stack'
import { Inbox, MessageSquareText, Unlink } from 'lucide-react-native'
import { navigationGlyphs } from './glyphs'
import { FirstConnectionProvider } from './firstConnection'
import { setupOnly } from './connectionState'
import { mobile, type Host } from '../core'
import { currentInboxEntry } from './inbox'
import { layoutFor, resolveTarget, routeAction } from './routes'
import Development from '../development'
import {
  Button,
  DelayedSpinner,
  Empty,
  Header,
  KitProvider,
  ListPaneWidth,
  ListAtRoot,
  SheetPresence,
  useCommandOrigin,
  Txt,
  styles,
  useKit,
} from './kit'
import { FocusablePressable as Pressable } from './gestures'
import { observeCommands } from '../system'
import { transport } from '../../modules/kivio-transport'
import { CommandContext, Commands } from './commands'
import type { WorkspaceFilter } from './filters'
import { readPlace, rememberPlace, resumePage, tabs, type Place } from './resume'
import {
  FlowContext,
  useDirectory,
  useFlow,
  useHost,
  freshness,
  useAction,
  type Page,
  type TabName,
  type Target,
} from './flow'
import { countPending } from './feed'
import { DeviceDetails, LinkAccount, Notifications, Pair, Settings } from './connect'
import { Home, FeedList } from './home'
import { NewConversation, Workspace } from './workspace'
import { BotDetails, BotItemView, Bots } from './bots'
import { TaskDetails, Tasks } from './tasks'
import { Usage } from './usage'
import { Receipts } from './recovery'
import { Team } from './collaboration'
import { Conversation } from './conversation'

type StackParams = { List: undefined; Detail: Page }
type TabParams = Record<TabName, NavigatorScreenParams<StackParams> | undefined>
export type LaunchTarget = Target | { workspace: WorkspaceFilter }
type Props = { target?: LaunchTarget; launchReady: boolean }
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

function useLayout() {
  const connected = useSyncExternalStore(mobile.subscribe, hasComputers)
  const { width, fontScale } = useWindowDimensions()
  const { left, right } = useSafeAreaInsets()
  return layoutFor(width - left - right, fontScale, Platform.OS === 'ios' && Platform.isPad, connected)
}
export default function App(props: Props) {
  return (
    <KitProvider>
      <FirstConnectionProvider>
        <Navigation {...props} />
      </FirstConnectionProvider>
    </KitProvider>
  )
}
function Navigation({ target, launchReady }: Props) {
  const { notice, t, dark, c, settings, preferencesReady } = useKit(),
    directory = useDirectory(),
    { hosts, ready } = directory,
    routes = routesOf(directory)
  const { rail } = useLayout()
  const navigation = useNavigationContainerRef<TabParams>()
  const [mounted, setMounted] = useState(false)
  const [commands, show] = useState(false)
  const [sheets, updateSheets] = React.useReducer((value: number, delta: 1 | -1) => value + delta, 0)
  const [filter, setFilter] = useState<WorkspaceFilter>()
  const [place, start] = useState<Place>()
  const pending = useRef(true)
  const last = useRef<LaunchTarget | undefined>(undefined)
  const rememberOrigin = useCommandOrigin()
  const openCommands = useCallback(
    (button?: React.ElementRef<typeof View> | null) => {
      if (!sheets && AppState.currentState === 'active') {
        if (button !== undefined) rememberOrigin(button)
        pending.current = false
        show(true)
      }
    },
    [sheets, rememberOrigin],
  )
  useEffect(() => observeCommands(() => openCommands(null)), [openCommands])
  useEffect(() => {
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
  const remember = useCallback(() => {
    if (!navigation.isReady() || !settings.resume) return
    const state = navigation.getRootState()
    if (!state) return
    const current = navigation.getCurrentRoute()
    const page = current?.name === 'Detail' ? (current.params as Page) : undefined
    savePlace(rememberPlace(state.routes[state.index].name as TabName, page, routesOf(mobile.snapshot())))
  }, [navigation, settings.resume])
  const authorization = JSON.stringify(
    routes.map((h) => [h.key, h.environmentId, ['login', 'approval', 'revoked'].includes(h.status)]),
  )
  useEffect(() => {
    if (!preferencesReady) return
    if (!settings.resume) savePlace()
    else if (mounted && !pending.current) remember()
  }, [mounted, preferencesReady, settings.resume, authorization, remember])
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
      const action = routeAction(top?.name === 'Detail' ? (top.params as Page) : undefined, next)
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
    // Never pop a route containing an open form. The latest intent waits
    // until its sheet has closed, including any discard confirmation.
    if (!mounted || !ready || !place || sheets) return
    if (!target) {
      if (!pending.current || !settings.resume || !place.detail) return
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
      pending.current = false
      if (page) openPage(page)
      else remember()
      return
    }
    if (last.current === target) return
    last.current = target
    pending.current = false
    show(false)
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
    else notice(t('此提醒的授权已失效。', 'This notification is no longer authorized.'))
  }, [
    target,
    ready,
    routes,
    mounted,
    place,
    sheets,
    settings.resume,
    openPage,
    switchList,
    remember,
    t,
    notice,
  ])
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
  if (!ready || !place || !preferencesReady || !launchReady)
    return (
      <View style={[styles.page, styles.centered]}>
        <DelayedSpinner color={c.accent} />
      </View>
    )
  return (
    <CommandContext.Provider value={openCommands}>
      <SheetPresence.Provider value={updateSheets}>
        <FilterContext.Provider value={filter}>
          <View
            style={styles.page}
            onTouchStart={() => {
              pending.current = false
            }}
          >
            <NavigationContainer
              ref={navigation}
              theme={theme}
              onReady={() => setMounted(true)}
              onStateChange={(state) => {
                // The nested tab stack first announces its List route during hydration.
                // This is not a navigation gesture and must not erase a pending detail.
                if (
                  pending.current &&
                  place.detail &&
                  state?.routes[state.index].name === place.tab &&
                  navigation.getCurrentRoute()?.name === 'List'
                )
                  return
                pending.current = false
                remember()
              }}
            >
              <Tabs.Navigator
                initialRouteName={settings.resume && hosts.length && !target ? place.tab : 'Home'}
                backBehavior="history"
                tabBar={(props) => <Bar {...props} />}
                screenOptions={{ headerShown: false, tabBarPosition: rail ? 'left' : 'bottom' }}
              >
                {names.map((name) => (
                  <Tabs.Screen key={name} name={name} component={TabStack} />
                ))}
              </Tabs.Navigator>
            </NavigationContainer>
          </View>
        </FilterContext.Provider>
      </SheetPresence.Provider>
      {commands && (
        <Commands
          context={navigation.getCurrentRoute()?.params as Page | undefined}
          close={() => show(false)}
          navigate={(to) => {
            if (typeof to === 'string') switchList(to)
            else openPage(to)
          }}
        />
      )}
    </CommandContext.Provider>
  )
}
function Bar({ state, navigation }: BottomTabBarProps) {
  const openCommands = React.useContext(CommandContext)
  const { c, t, feedback } = useKit(),
    { hosts } = useDirectory()
  const { height, width, fontScale } = useWindowDimensions()
  const { rail } = useLayout()
  const count = countPending(hosts)
  const [keyboard, show] = useState(Keyboard.isVisible())
  useEffect(() => {
    const up = Keyboard.addListener('keyboardDidShow', () => show(true)),
      down = Keyboard.addListener('keyboardDidHide', () => show(false))
    return () => {
      up.remove()
      down.remove()
    }
  }, [])
  // Phone conversations use the whole screen, including any detail opened from a chat.
  // Keep the tab stack mounted so Back returns to the original list and scroll position.
  const current = state.routes[state.index]?.state
  const inChat = current?.routes.some(
    (r) => r.name === 'Detail' && (r.params as Page | undefined)?.name === 'chat',
  )
  // Leave an escape route on other tabs (deep links and removing the last device).
  if (state.routes[state.index]?.name === 'Home' && setupOnly(hosts)) return null
  if (!rail && (keyboard || inChat)) return null
  const labels = {
    Home: t('首页', 'Home'),
    Bots: 'Bots',
    Workspace: t('工作台', 'Workspace'),
    Tasks: t('任务', 'Tasks'),
  }
  const shortLabel = (rail || (width - 8) / 4) / fontScale < 72
  const badgeScale = Math.min(1.25, Math.max(1, fontScale))
  const badgeSize = Math.round(17 * badgeScale) + 3
  const children = state.routes.map((route, i) => {
    const name = route.name as TabName,
      selected = i === state.index,
      Icon = navigationGlyphs[name]
    const color = selected ? c.accent : c.muted
    const badge = name === 'Home' ? count : 0
    return (
      <Pressable
        key={route.key}
        accessibilityRole="tab"
        accessibilityState={{ selected }}
        accessibilityLabel={labels[name] + (badge ? t('，待处理 ' + badge, ', ' + badge + ' need you') : '')}
        accessibilityHint={t('长按打开快速前往', 'Long press for the quick switcher')}
        delayLongPress={460}
        pressRetentionOffset={8}
        onLongPress={(e) => {
          feedback('select')
          openCommands(typeof e.currentTarget === 'number' ? null : e.currentTarget)
        }}
        onPress={() => {
          const event = navigation.emit({ type: 'tabPress', target: route.key, canPreventDefault: true })
          if (!selected && !event.defaultPrevented) {
            feedback('select')
            navigation.navigate(route.name)
          }
        }}
        style={({ pressed }) => [
          styles.centered,
          {
            flex: rail ? undefined : 1,
            minHeight: rail ? 76 : 60,
            borderRadius: 12,
            gap: 3,
            paddingVertical: 5,
            opacity: pressed ? 0.65 : 1,
          },
        ]}
      >
        <View style={[styles.centered, { width: 56, height: 28 }]}>
          {selected && !!rail && (
            <View style={[StyleSheet.absoluteFill, { borderRadius: 16, backgroundColor: c.soft }]} />
          )}
          <Icon color={color} size={25} strokeWidth={1.8} cutout={selected ? c.onAccent : undefined} />
          {!!badge && (
            <View
              style={[
                styles.centered,
                {
                  position: 'absolute',
                  start: 34,
                  top: -4,
                  borderWidth: 1.5,
                  borderColor: c.bg,
                  borderRadius: badgeSize / 2,
                  minWidth: badgeSize,
                  height: badgeSize,
                  paddingHorizontal: 4,
                  backgroundColor: c.accent,
                },
              ]}
            >
              <Txt
                kind="meta"
                allowFontScaling={false}
                style={{
                  fontWeight: '700',
                  color: c.onAccent,
                  fontSize: Math.round(11 * badgeScale),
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
          style={{
            fontSize: 12,
            lineHeight: 17,
            maxWidth: '100%',
            fontWeight: selected ? '600' : '500',
            textAlign: 'center',
            color,
          }}
        >
          {name === 'Workspace' && shortLabel ? t('工作台', 'Work') : labels[name]}
        </Txt>
      </Pressable>
    )
  })
  return rail ? (
    <View style={{ width: rail, borderRightWidth: StyleSheet.hairlineWidth, borderColor: c.border }}>
      <ScrollView contentContainerStyle={{ paddingVertical: height < 400 ? 4 : 16 }}>{children}</ScrollView>
    </View>
  ) : (
    <View
      style={{
        flexDirection: 'row',
        paddingHorizontal: 8,
        paddingVertical: 3,
        borderTopWidth: StyleSheet.hairlineWidth,
        borderColor: c.border,
      }}
    >
      {children}
    </View>
  )
}
type Navigator = NativeStackNavigationProp<StackParams>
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

function TabStack({ route }: { route: { name: TabName } }) {
  const { reduceMotion } = useKit()
  const { wide } = useLayout()
  return (
    <Stack.Navigator
      screenOptions={{
        headerShown: false,
        animation: reduceMotion || wide ? 'none' : 'default',
        gestureEnabled: true,
      }}
      layout={({ state, descriptors, children }) => (
        <Columns
          tab={route.name}
          index={state.index}
          selection={state.routes[state.index]?.params}
          active={descriptors[state.routes[state.index]!.key]!.navigation as Navigator}
        >
          {children}
        </Columns>
      )}
    >
      <Stack.Screen
        name="List"
        component={NoSelection}
        options={{ contentStyle: { backgroundColor: 'transparent' } }}
      />
      <Stack.Screen name="Detail" component={Screen} />
    </Stack.Navigator>
  )
}

// Keep a single list instance mounted throughout the lifetime of its tab. A
// change in available width moves the detail surface, never the selected object.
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
  const { wide, sidebar } = useLayout()
  const filter = React.useContext(FilterContext)
  const { c } = useKit()
  const master = useStackFlow(active, true)
  const context = useMemo(
    () => ({ ...master, selection: wide ? selection : undefined }),
    [master, selection, wide],
  )
  const atRoot = index === 0
  const hideList = !wide && !atRoot
  const hideDetail = !wide && atRoot
  return (
    <View style={{ flex: 1, flexDirection: 'row' }}>
      <View
        pointerEvents={hideList ? 'none' : 'auto'}
        accessibilityElementsHidden={hideList}
        importantForAccessibility={hideList ? 'no-hide-descendants' : 'auto'}
        style={
          wide ? { width: sidebar, borderRightWidth: 1, borderColor: c.border } : StyleSheet.absoluteFill
        }
      >
        <ListAtRoot.Provider value={atRoot}>
          <ListPaneWidth.Provider value={sidebar || null}>
            <FlowContext.Provider value={context}>
              {tab === 'Home' ? (
                <Home />
              ) : tab === 'Bots' ? (
                <Bots />
              ) : tab === 'Workspace' ? (
                <Workspace filter={filter} />
              ) : (
                <Tasks />
              )}
            </FlowContext.Provider>
          </ListPaneWidth.Provider>
        </ListAtRoot.Provider>
      </View>
      <View
        pointerEvents={hideDetail ? 'none' : 'auto'}
        accessibilityElementsHidden={hideDetail}
        importantForAccessibility={hideDetail ? 'no-hide-descendants' : 'auto'}
        style={{ flex: 1, opacity: hideDetail ? 0 : 1 }}
      >
        {children}
      </View>
    </View>
  )
}
function NoSelection() {
  const { wide } = useLayout(),
    { t } = useKit()
  return wide ? (
    <View style={[styles.page, styles.centered]}>
      <Empty icon={MessageSquareText} title={t('选择一项工作', 'Choose an item')} />
    </View>
  ) : null
}
function Screen({ route, navigation }: NativeStackScreenProps<StackParams, 'Detail'>) {
  const flow = useStackFlow(navigation)
  return (
    <FlowContext.Provider value={flow}>
      <View style={styles.page}>
        <Detail page={route.params} />
      </View>
    </FlowContext.Provider>
  )
}
function Detail({ page: p }: { page: Page }) {
  const flow = useFlow(),
    { t, notice } = useKit()
  const h = useHost('hostId' in p ? p.hostId : undefined, p.name === 'chat')
  const quoting = useRef(false)
  switch (p.name) {
    case 'settings':
      return <Settings />
    case 'link':
      return <LinkAccount />
    case 'pair':
      return <Pair />
    case 'notifications':
      return <Notifications />
    case 'feed':
      return <FeedList section={p.section} />
    case 'choose':
      return <Workspace choose />
    case 'usage':
      return <Usage />
    case 'receipts':
      return <Receipts />
    case 'runs':
      return <Tasks history />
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
          onBack={flow.back}
          onQuote={(text: string) => {
            if (quoting.current || !flow.isVisible()) return
            quoting.current = true
            const draft = routesOf(mobile.snapshot()).find((x) => x.key === h.key)?.drafts[p.id] || ''
            mobile
              .draft(h.key, p.id, [draft, text].filter(Boolean).join('\n'))
              .then(() => {
                if (flow.isVisible()) flow.back()
              })
              .catch(() => {
                quoting.current = false
                notice(t('无法保存引用', 'Could not save quote'))
              })
          }}
        />
      )
  }
}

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
