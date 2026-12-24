import { corners } from '../ui/corners'
import { usePrompt } from '../ui/prompts'
import type { TerminalTarget } from './windowTerminal'
import { WindowContext } from './WindowContext'
import React, { useContext, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useIsFocused } from '@react-navigation/native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { AppState, ScrollView, StatusBar, StyleSheet, Text, View } from 'react-native'
import { phone } from '../../modules/kivio-agent'
import { AnchorPopup, MotionPress } from '../ui/phoneMotion'
import type { AnchorRect } from '../ui/popupPlacement'
import { TerminalSurface, type TerminalHandle } from './terminalSurface'
import * as Clipboard from 'expo-clipboard'
import { FocusablePressable as Pressable } from '../ui/gestures'
import {
  Check,
  ChevronLeft,
  ClipboardPaste,
  Copy,
  Power,
  SquareTerminal,
  ArrowDown,
  Type as TextCursorInput,
} from 'lucide-react-native'
import { TerminalKeys, useTerminalInput } from './terminalKeys'
import { Button, IconButton, Txt, styles, useKit, useWindowMetrics } from '../ui/kit'
import { useKeyboardOpen, useTypingViewport } from '../ui/keyboardView'
import { useAction } from '../ui/flow'
import type { Dock } from './index'
import {
  liveControls,
  terminalAttachment,
  terminalFont,
  terminalZoom,
  terminalLayout,
  terminalPaste,
  terminalPoll,
  type Control,
} from './controls'

type Output = { data: string; cursor: number; truncated: boolean; code?: number | null }

export function Terminal({
  top,
  target,
  dock,
  online,
  connecting,
  windows,
  workspace,
  workdir,
  quote,
}: {
  top?: { label: string; back: () => void; waiting: React.ReactNode }
  target?: TerminalTarget
  dock: Dock
  online: boolean
  connecting: boolean
  windows: boolean
  workspace: string
  workdir: string
  quote: (s: string) => void
}) {
  const { t, c, notice, feedback } = useKit()
  const ask = usePrompt()
  const keyboardOpen = useKeyboardOpen()
  const insets = useSafeAreaInsets()
  const [tail, setTail] = useState(true)
  const frame = useContext(WindowContext)
  const [prior] = useState(() => frame.prior(target, workdir))
  const [font, setFont] = useState(prior?.font ?? (phone && windows ? 12 : 13))
  const { busy, run } = useAction()
  const surface = useRef<TerminalHandle>(null)
  const [sessionId, setSession] = useState(prior?.sessionId ?? '')
  const [ready, setReady] = useState(false)
  const [loadFailed, setLoadFailed] = useState(false)
  const { fontScale, height } = useWindowMetrics()
  const shallow = height - insets.top - insets.bottom < 400
  const layout = terminalLayout(useTypingViewport().usable, fontScale)
  const gridFont = terminalFont(font, fontScale)
  const [pageKey, reload] = useState(0)
  useEffect(() => {
    if (ready || loadFailed) return
    const timer = setTimeout(() => setLoadFailed(true), 12000)
    return () => clearTimeout(timer)
  }, [ready, loadFailed, pageKey])
  const [failed, setFailed] = useState(false)
  const [truncated, setTruncated] = useState(false)
  const [exit, setExit] = useState<number>()
  const size = useRef({ cols: 80, rows: 24 })
  const cursor = useRef(0)
  const acknowledged = useRef<((cursor: number) => void) | undefined>(undefined)
  const controls = useRef<ReturnType<typeof liveControls> | undefined>(undefined)
  const epoch = useRef(0)
  const closing = useRef(false)
  const [active, setActive] = useState(AppState.currentState === 'active')
  useEffect(() => {
    const listener = AppState.addEventListener('change', (state) => {
      if (state !== 'active') {
        epoch.current++
        controls.current?.stop()
      }
      setActive(state === 'active')
    })
    return () => listener.remove()
  }, [])
  const focused = useIsFocused()
  const [checking, setChecking] = useState(!!prior)
  useLayoutEffect(() => {
    if (focused && target && exit === undefined && !failed)
      return frame.display({ target, workdir, sessionId, font })
  }, [frame, focused, target, workdir, sessionId, font, exit, failed])
  const uncertain = useRef(false)
  useLayoutEffect(() => {
    // Reuse only a surviving, scoped PTY. Never create another process or
    // replay input because a connection disappeared.
    if (sessionId && !online) {
      setChecking(true)
      setFailed(false)
    }
  }, [sessionId, online])
  const streaming = !!sessionId && online && ready && !failed && exit === undefined && focused && active
  const running = streaming && !checking
  useLayoutEffect(() => {
    const version = ++epoch.current
    if (!streaming)
      return () => {
        epoch.current++
      }
    let empty = 0
    let wake: (() => void) | undefined
    let cancelOutput: (() => void) | undefined
    const input = liveControls(
      async (payload) => {
        if (version !== epoch.current || closing.current || AppState.currentState !== 'active') return
        await dock('data' in payload ? 'dock_terminal_write' : 'dock_terminal_resize', {
          sessionId,
          ...payload,
        })
        if ('data' in payload) {
          empty = 0
          wake?.()
        }
      },
      () => {
        if (version === epoch.current) {
          epoch.current++
          setFailed(true)
        }
      },
      () => {
        uncertain.current = true
      },
    )
    // Reconnection has to read the original session successfully before the
    // keyboard is armed. A host restart can invalidate a still visible shell.
    let enabled = false
    const enableInput = () => {
      if (enabled || version !== epoch.current) return
      enabled = true
      controls.current = input
      setChecking(false)
      input.add(size.current)
      surface.current?.arm(version)
      if (uncertain.current) {
        uncertain.current = false
        notice(t('请核对上次输入，断线后未重发', 'Check your last input. It was not replayed.'))
      }
    }
    if (!checking && !uncertain.current) enableInput()
    async function read() {
      while (version === epoch.current) {
        const page = (await dock('dock_terminal_read', { sessionId, cursor: cursor.current })) as Output
        if (version !== epoch.current) return
        if (
          typeof page?.data !== 'string' ||
          !/^[a-zA-Z0-9+/=]*$/.test(page.data) ||
          !Number.isSafeInteger(page.cursor) ||
          page.cursor < cursor.current
        )
          throw Error()
        if (page.truncated) setTruncated(true)
        if (page.data) {
          if (page.cursor === cursor.current) throw Error('REPEATED_PAGE')
          empty = 0
          await new Promise<void>((resolve, reject) => {
            const timer = setTimeout(reject, 10000)
            cancelOutput = () => {
              clearTimeout(timer)
              reject()
            }
            acknowledged.current = (n) => {
              if (n === page.cursor) {
                clearTimeout(timer)
                resolve()
              }
            }
            surface.current?.output(page.data, !!page.truncated, page.cursor)
          })
          if (version !== epoch.current) return
          cursor.current = page.cursor
          cancelOutput = undefined
          acknowledged.current = undefined
          if (page.code == null) enableInput()
        } else if (page.code == null) {
          cursor.current = page.cursor
          enableInput()
          await new Promise<void>((resolve) => {
            const timer = setTimeout(resolve, terminalPoll(++empty))
            wake = () => {
              clearTimeout(timer)
              resolve()
            }
          })
          wake = undefined
        }
        if (version !== epoch.current) return
        if (page.code != null) {
          input.stop()
          setExit(page.code)
          return
        }
      }
    }
    read().catch(() => {
      input.stop()
      if (epoch.current === version) {
        epoch.current++
        setFailed(true)
      }
    })
    return () => {
      input.stop()
      controls.current = undefined
      cancelOutput?.()
      acknowledged.current = undefined
      wake?.()
      epoch.current++
      surface.current?.arm(0)
    }
  }, [streaming, dock, sessionId, online, focused, active, ready])

  function control(payload: Control) {
    if (running && !closing.current && AppState.currentState === 'active') controls.current?.add(payload)
  }
  const input = useTerminalInput(running, (data) => control({ data }))
  const activeAt = (version: number) =>
    epoch.current === version && !closing.current && AppState.currentState === 'active'

  function reloadView() {
    cursor.current = 0
    setReady(false)
    setLoadFailed(false)
    setTail(true)
    reload((n) => n + 1)
  }
  function attach() {
    void run(async () => {
      const version = epoch.current
      const receipt = await dock('dock_terminal_create', size.current)
      // An old session ID is no longer valid after a desktop service restart.
      // A network reconnect to the same shell should retain scrollback and cursor.
      if (!activeAt(version)) return
      const next = terminalAttachment(sessionId, cursor.current, receipt)
      cursor.current = next.cursor
      if (!next.same) {
        setTruncated(false)
        setTail(true)
        surface.current?.command('reset')
      }
      if (next.replaced)
        notice(t('已连接新终端，旧命令未重发', 'Connected to a new terminal. Previous input was not sent.'))
      setSession(next.session)
      setExit(undefined)
      setFailed(false)
    })
  }

  function paste(proposed?: string) {
    void run(async () => {
      const version = epoch.current
      const value = terminalPaste(proposed ?? (await Clipboard.getStringAsync()))
      if (!activeAt(version)) return
      if (value.kind === 'blocked')
        return notice(t('内容太长或包含终端控制字符', 'Clipboard contains control characters or is too large'))
      if (value.kind === 'empty') return notice(t('剪贴板为空', 'Clipboard is empty'))
      const apply = (text: string) => {
        if (!text || !activeAt(version)) return
        input.reset()
        surface.current?.command('paste', text, version)
      }
      if (value.kind === 'single') return apply(value.text)
      const trailing = value.withoutReturn !== value.text && !!value.withoutReturn
      ask(
        t('粘贴到这台电脑？', 'Paste into this computer?'),
        workspace + '\n' + t('回车或制表符可能直接执行命令。', 'Newlines and tabs can run commands.'),
        [
          { text: t('取消', 'Cancel'), style: 'cancel' },
          ...(trailing
            ? [{ text: t('去掉末尾回车', 'Trim trailing Enter'), onPress: () => apply(value.withoutReturn) }]
            : []),
          { text: t('原样粘贴', 'Paste as is'), style: 'destructive', onPress: () => apply(value.text) },
        ],
        value.text,
      )
    })
  }

  function endSession() {
    const version = epoch.current
    const end = () =>
      run(async () => {
        if (!activeAt(version)) return
        closing.current = true
        epoch.current++
        input.reset()
        controls.current?.stop()
        try {
          await dock('dock_terminal_close', { sessionId })
          setSession('')
          setExit(undefined)
          setTruncated(false)
          setFailed(false)
          surface.current?.command('reset')
        } catch (e) {
          setFailed(true)
          throw e
        } finally {
          closing.current = false
        }
      })
    if (exit !== undefined) {
      void end()
      return
    }
    ask(
      t('结束终端进程？', 'End the terminal session?'),
      t(
        '关闭会中断进程。直接返回可保留电脑上的进程。',
        'Closing stops the process. Go back to keep it running.',
      ),
      [
        { text: t('取消', 'Cancel'), style: 'cancel' },
        { text: t('结束进程', 'End session'), style: 'destructive', onPress: end },
      ],
    )
  }

  return (
    <View style={{ flex: 1, backgroundColor: !sessionId && top ? c.bg : '#151618' }}>
      {top && (!sessionId ? top.waiting : (
        <>
          {focused && <StatusBar barStyle="light-content" />}
          <View style={{ height: insets.top, backgroundColor: '#1c1e23' }} />
        </>
      ))}
      {!!sessionId && (!layout.hideTools || !running) && (
        <View style={[term.toolbar, top && term.merged]}>
          {top && (
            <IconButton icon={ChevronLeft} color="#e0e5f0" label={t('返回', 'Back')} onPress={top.back} />
          )}
          <View style={[term.identity, top && { paddingLeft: 0, paddingRight: 4 }]}>
            <View
              style={[
                term.dot,
                { backgroundColor: running ? '#5ad5a0' : exit !== undefined ? '#aab2c3' : '#edb562' },
              ]}
            />
            <View style={{ flex: 1 }}>
              <Text numberOfLines={1} ellipsizeMode="middle" style={term.host}>
                {workspace}
              </Text>
              {top && !layout.focus && top.label !== workspace && (
                <Text numberOfLines={1} ellipsizeMode="middle" style={term.machine}>
                  {top.label}
                </Text>
              )}
            </View>
          </View>
          <IconButton
            icon={ClipboardPaste}
            disabled={!running || busy}
            color="#e0e5f0"
            label={t('粘贴', 'Paste')}
            onPress={() => paste()}
          />
          <IconButton
            icon={Copy}
            color="#e0e5f0"
            label={t('复制终端内容', 'Copy terminal output')}
            onPress={() => surface.current?.command('copy')}
          />
          <TerminalTypeface value={font} onChange={setFont} />
          <IconButton
            icon={Power}
            label={t('结束终端进程', 'End session')}
            color="#ff948c"
            disabled={!online || busy}
            onPress={endSession}
          />
        </View>
      )}
      {!!sessionId && (loadFailed || truncated || !online || failed || checking || exit !== undefined) && (
        <View
          style={[
            styles.row,
            {
              gap: 8,
              paddingHorizontal: 20,
              paddingVertical: 6,
              backgroundColor: '#1d1e22',
              borderBottomWidth: StyleSheet.hairlineWidth,
              borderColor: '#2d2f36',
            },
          ]}
        >
          <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail" style={{ color: '#ff877a', flex: 1, minWidth: 0 }}>
            {loadFailed
              ? t('终端显示暂不可用', 'Terminal view unavailable')
              : !online
                ? connecting
                  ? t('正在恢复连接…', 'Reconnecting…')
                  : t('已离线，输入已暂停', 'Offline. Input paused.')
                : failed
                  ? t('连接中断，未重放按键', 'Disconnected. Input was not replayed.')
                  : exit !== undefined
                    ? 'Exit ' + exit
                    : checking
                      ? t('正在恢复终端…', 'Resuming terminal…')
                      : t('早期输出已截断', 'Earlier output truncated')}
          </Txt>
          {loadFailed ? (
            <Button variant="plain" label={t('重新加载', 'Reload')} onPress={reloadView} />
          ) : (
            online &&
            failed && (
              <Button
                variant="plain"
                label={t('重新连接', 'Reconnect')}
                busy={busy}
                disabled={!ready}
                onPress={attach}
              />
            )
          )}
        </View>
      )}
      <View style={{ flex: 1, minHeight: 0, flexDirection: layout.sideKeys ? 'row' : 'column' }}>
        <TerminalSurface
          ref={surface}
          key={pageKey}
          gridFont={gridFont}
          guardWrapped={windows}
          onReload={reloadView}
          onError={() => {
            setReady(false)
            setLoadFailed(true)
          }}
          onEvent={(data) => {
            if (data.failed) {
              setReady(false)
              setLoadFailed(true)
              return
            }
            if (typeof data.zoom === 'number') {
              if (running && data.epoch && activeAt(data.epoch)) {
                const next = terminalZoom(font, fontScale, data.fromFont, data.zoom)
                if (next !== font) {
                  feedback('select')
                  setFont(next)
                }
              }
              return
            }
            if (data.epoch === epoch.current && running) {
              if (typeof data.review === 'string') return paste(data.review)
              if (data.paste) return paste()
            }
            if (data.ready) {
              setLoadFailed(false)
              setReady(true)
            }
            if (typeof data.tail === 'boolean') setTail(data.tail)
            if (typeof data.cursor === 'number') acknowledged.current?.(data.cursor)
            if (Number.isInteger(data.cols) && Number.isInteger(data.rows)) {
              size.current = { cols: Math.max(10, data.cols!), rows: Math.max(3, data.rows!) }
              control(size.current)
            }
            if (data.epoch === epoch.current && typeof data.input === 'string' && data.input)
              input.type(data.input)
            if (typeof data.copy === 'string') {
              const version = epoch.current
              if (!activeAt(version)) return
              const selected = data.copy as string
              if (!selected) {
                if (data.screen) return notice(t('当前屏幕没有输出', 'No visible output'))
                return surface.current?.command('screen')
              }
              const canQuote = running && data.epoch === version
              const passage = selected.slice(0, 8000).replace(/[\uD800-\uDBFF]$/, '')
              ask(
                data.screen ? t('当前终端输出', 'Visible output') : t('所选内容', 'Selection'),
                canQuote
                  ? passage.length < selected.length
                    ? t(
                        '草稿只引用预览中的前 8000 个字符，复制保留完整内容。',
                        'Only the preview goes into the draft. Copy keeps all of the text.',
                      )
                    : t(
                        '加入草稿后可以编辑，发送前请核对隐私内容。',
                        'Review private data before sending the draft.',
                      )
                  : undefined,
                [
                  { text: t('取消', 'Cancel'), style: 'cancel' },
                  {
                    text: t('复制', 'Copy'),
                    onPress: () => {
                      if (!activeAt(version)) return
                      void Clipboard.setStringAsync(selected)
                        .then(() => notice(t('已复制', 'Copied')))
                        .catch(() => notice(t('复制失败', 'Copy failed')))
                    },
                  },
                  ...(canQuote
                    ? [
                        {
                          text: t('加入草稿', 'Add to draft'),
                          onPress: () => {
                            if (!activeAt(version))
                              return notice(t('连接已变化，请重新选择', 'Connection changed. Select again.'))
                            quote(
                              passage
                                .split(/\r?\n/)
                                .map((line) => '> ' + line)
                                .join('\n') + '\n',
                            )
                          },
                        },
                      ]
                    : []),
                ],
                passage,
              )
            }
          }}
        />
        {!sessionId ? (
          <ScrollView
            contentContainerStyle={term.empty}
            style={[StyleSheet.absoluteFill, { backgroundColor: c.surface }]}
            keyboardShouldPersistTaps="handled"
          >
            <View style={term.welcome}>
              {!shallow && (
                <View style={[term.mark, { backgroundColor: c.hover }]}>
                  <SquareTerminal color={c.text} size={28} />
                </View>
              )}
              <Text
                style={[term.title, { color: c.text }, shallow && { fontSize: 18 }]}
                numberOfLines={shallow ? 1 : 2}
              >
                {workspace}
              </Text>
              <Text
                style={[term.path, { color: c.secondary }]}
                numberOfLines={shallow ? 2 : 3}
                ellipsizeMode="middle"
                selectable
              >
                {workdir}
              </Text>
              {!shallow && <View style={{ height: 8 }} />}
              <Button
                busy={busy}
                disabled={!loadFailed && (!online || !ready)}
                label={
                  loadFailed
                    ? t('重新加载终端', 'Reload terminal')
                    : !online
                      ? t('等待电脑连接', 'Waiting for computer')
                      : !ready
                        ? t('正在准备终端', 'Preparing terminal')
                        : t('打开或恢复终端', 'Open or resume terminal')
                }
                onPress={loadFailed ? reloadView : attach}
              />
              <Text style={[term.note, { color: c.secondary }]}>
                {t(
                  '在电脑上运行。返回对话时进程会保留。',
                  'Runs on your computer. Going back keeps the session running.',
                )}
              </Text>
            </View>
          </ScrollView>
        ) : (
          <>
            {!tail && (
              <View style={term.bottom}>
                <Pressable
                  accessibilityRole="button"
                  onPress={() => surface.current?.command('latest')}
                  style={term.latest}
                >
                  <ArrowDown size={15} color="#fff" />
                  <Text style={term.newest}>{t('回到最新', 'Jump to latest')}</Text>
                </Pressable>
              </View>
            )}
            <View
              style={{
                paddingBottom: !keyboardOpen && insets.bottom > 0 ? Math.max(4, insets.bottom - 6) : 0,
                backgroundColor: '#1b1c20',
              }}
            >
              <TerminalKeys input={input} side={layout.sideKeys} />
            </View>
          </>
        )}
      </View>
    </View>
  )
}

function TerminalTypeface({ value, onChange }: { value: number; onChange: (v: number) => void }) {
  const { c, t, feedback } = useKit()
  const anchorRef = useRef<React.ElementRef<typeof View>>(null)
  const [anchor, open] = useState<AnchorRect>()
  const { width, height, fontScale } = useWindowMetrics()
  useEffect(() => open(undefined), [width, height])
  const options = phone ? [10, 12, 13, 15, 17, 20] : [10, 12, 13, 15, 17]
  if (!options.includes(value)) options.push(value)
  const row = Math.max(46, Math.ceil(fontScale * 24 + 18))
  return (
    <>
      <MotionPress
        ref={anchorRef}
        accessibilityLabel={t('终端字号', 'Terminal font size') + ' ' + value}
        accessibilityHint={phone ? t('也可双指缩放终端', 'You can also pinch the terminal to resize') : undefined}
        accessibilityRole="button"
        accessibilityState={{ expanded: !!anchor }}
        hitSlop={2}
        style={({ pressed }) => ({
          width: 44,
          height: 44,
          borderRadius: corners.pill,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: pressed || anchor ? '#36383c' : 'transparent',
        })}
        onPress={() =>
          anchorRef.current?.measureInWindow((x, y, w, h) => {
            if (!w || !h) return
            feedback('select')
            open({ x, y, width: w, height: h })
          })
        }
      >
        <TextCursorInput size={19} strokeWidth={1.8} color="#e0e5f0" />
      </MotionPress>
      {anchor && (
        <AnchorPopup
          anchor={anchor}
          intent="actions"
          cardWidth={Math.min(252, 180 * Math.max(fontScale, 1))}
          estimatedHeight={options.length * row + 12}
          onClose={() => open(undefined)}
        >
          {(close, maxHeight) => (
            <ScrollView
              style={{ maxHeight }}
              contentContainerStyle={{ padding: 6 }}
              keyboardShouldPersistTaps="handled"
            >
              {options
                .sort((a, b) => a - b)
                .map((n) => {
                  const selected = n === value
                  const color = selected ? c.accent : c.text
                  return (
                    <MotionPress
                      key={n}
                      accessibilityRole="menuitem"
                      accessibilityState={{ selected }}
                      onPress={() => {
                        if (!selected) {
                          feedback('select')
                          onChange(n)
                        }
                        close()
                      }}
                      style={({ pressed }) => ({
                        height: row,
                        paddingHorizontal: 14,
                        borderRadius: corners.field,
                        flexDirection: 'row',
                        alignItems: 'center',
                        backgroundColor: selected ? c.soft : pressed ? c.hover : 'transparent',
                      })}
                    >
                      <Text
                        style={{ flex: 1, fontFamily: phone ? 'monospace' : undefined, color, fontSize: n + 1 }}
                      >
                        Aa {n}
                      </Text>
                      {selected && <Check color={color} size={17} />}
                    </MotionPress>
                  )
                })}
            </ScrollView>
          )}
        </AnchorPopup>
      )}
    </>
  )
}

const term = StyleSheet.create({
  toolbar: {
    flexDirection: 'row',
    paddingHorizontal: 10,
    alignItems: 'center',
    backgroundColor: '#1c1e23',
    minHeight: 48,
    borderBottomColor: '#3b3d46',
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  merged: { paddingLeft: 3, paddingRight: 7, minHeight: 50, paddingVertical: 3 },
  machine: { color: '#a5afc1', fontSize: 12, marginTop: 1 },
  identity: { flex: 1, flexDirection: 'row', alignItems: 'center', gap: 8, paddingLeft: 6 },
  dot: { width: 7, height: 7, borderRadius: corners.pill },
  host: { flexShrink: 1, color: '#f0f2fa', fontSize: 14, fontWeight: '500' },
  empty: {
    flexGrow: 1,
    justifyContent: 'center',
    alignItems: 'center',
    paddingHorizontal: 22,
    paddingVertical: 15,
  },
  welcome: { gap: 12, maxWidth: 430, width: '100%', alignItems: 'stretch' },
  mark: {
    alignItems: 'center',
    justifyContent: 'center',
    alignSelf: 'center',
    width: 58,
    height: 58,
    borderRadius: corners.field,
  },
  title: { fontSize: 21, fontWeight: '600', textAlign: 'center' },
  path: { ...styles.mono, fontSize: 13, lineHeight: 19, textAlign: 'center' },
  note: { textAlign: 'center', fontSize: 13, lineHeight: 19 },
  bottom: { height: 0, zIndex: 2, alignItems: 'center' },
  latest: {
    position: 'absolute',
    bottom: 10,
    paddingVertical: 10,
    paddingHorizontal: 15,
    borderRadius: corners.pill,
    backgroundColor: '#394252',
    flexDirection: 'row',
    alignItems: 'center',
    gap: 5,
  },
  newest: { color: '#fff', fontSize: 13, fontWeight: '500' },
})
