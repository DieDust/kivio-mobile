import React, { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useIsFocused } from '@react-navigation/native'
import { Alert, AppState, ScrollView, View } from 'react-native'
import { WebView } from 'react-native-webview'
import * as Clipboard from 'expo-clipboard'
import { Button, Txt, styles, useKit } from '../ui/kit'
import { useAction } from '../ui/flow'
import type { Dock } from './index'
import { liveControls, type Control } from './controls'
const source = {
  html: require('../generated/terminal.json').html as string,
  baseUrl: 'https://terminal.invalid/',
}
const keys = [
  ['Esc', '\x1b'],
  ['Tab', '\t'],
  ['↑', '\x1b[A'],
  ['↓', '\x1b[B'],
  ['←', '\x1b[D'],
  ['→', '\x1b[C'],
  ['Ctrl+C', '\x03'],
  ['Ctrl+D', '\x04'],
  ['Ctrl+L', '\x0c'],
  ['Enter', '\r'],
]
type Output = { data: string; cursor: number; truncated: boolean; code?: number | null }
export function Terminal({ dock, online }: { dock: Dock; online: boolean }) {
  const { t, c, notice, reduceMotion } = useKit()
  const [stops, updateStops] = useState<number[]>([])
  const { busy, run } = useAction()
  const web = useRef<WebView<object>>(null)
  const [sessionId, setSession] = useState('')
  const [ready, setReady] = useState(false)
  const [failed, setFailed] = useState(false)
  const [truncated, setTruncated] = useState(false)
  const [exit, setExit] = useState<number>()
  const size = useRef({ cols: 80, rows: 24 }),
    cursor = useRef(0)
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
  const running = !!sessionId && online && ready && !failed && exit === undefined && focused && active
  useLayoutEffect(() => {
    const version = ++epoch.current
    if (!running) return
    const input = liveControls(
      async (payload) => {
        if (version !== epoch.current || closing.current || AppState.currentState !== 'active') return
        await dock('data' in payload ? 'dock_terminal_write' : 'dock_terminal_resize', {
          sessionId,
          ...payload,
        })
      },
      () => {
        if (version === epoch.current) {
          epoch.current++
          setFailed(true)
        }
      },
    )
    controls.current = input
    // Resize before any input, including keys arriving during the first read.
    input.add(size.current)
    web.current?.injectJavaScript('window.inputEpoch=' + version + ';true')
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
          await new Promise<void>((resolve, reject) => {
            const timer = setTimeout(reject, 10000)
            acknowledged.current = (n) => {
              if (n === page.cursor) {
                clearTimeout(timer)
                resolve()
              }
            }
            web.current?.injectJavaScript(
              'window.output(' +
                JSON.stringify(page.data) +
                ',' +
                !!page.truncated +
                ',' +
                page.cursor +
                ');true',
            )
          })
          if (version !== epoch.current) return
          cursor.current = page.cursor
        } else await new Promise((resolve) => setTimeout(resolve, 180))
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
      epoch.current++
      web.current?.injectJavaScript('window.inputEpoch=0;true')
    }
  }, [running, dock, sessionId])
  function control(payload: Control) {
    if (running && !closing.current && AppState.currentState === 'active') controls.current?.add(payload)
  }
  return (
    <View style={{ flex: 1 }}>
      <View style={[styles.wrap, { paddingHorizontal: 12 }]}>
        {!sessionId ? (
          <Button
            busy={busy}
            disabled={!online || !ready}
            label={t('打开或恢复终端', 'Open or resume terminal')}
            onPress={() =>
              run(async () => {
                const result = (await dock('dock_terminal_create', size.current)) as { sessionId: string }
                if (!result?.sessionId) throw Error()
                cursor.current = 0
                setExit(undefined)
                setFailed(false)
                setTruncated(false)
                setSession(result.sessionId)
                web.current?.injectJavaScript('window.terminal.reset();window.terminal.focus();true')
              })
            }
          />
        ) : (
          <>
            <Button
              variant="plain"
              label={t('复制选区', 'Copy selection')}
              onPress={() => web.current?.injectJavaScript('window.copySelection();true')}
            />
            <Button
              variant="plain"
              disabled={!running}
              label={t('粘贴', 'Paste')}
              onPress={() =>
                run(async () => {
                  const version = epoch.current
                  const value = await Clipboard.getStringAsync()
                  if (value && version === epoch.current && !closing.current)
                    web.current?.injectJavaScript(
                      'if(window.inputEpoch===' +
                        version +
                        ')window.terminal.paste(' +
                        JSON.stringify(value) +
                        ');true',
                    )
                })
              }
            />
            <Button
              variant="danger"
              busy={busy}
              disabled={!online}
              label={t('退出终端', 'Close')}
              onPress={() => {
                const end = () =>
                  run(async () => {
                    closing.current = true
                    epoch.current++
                    try {
                      await dock('dock_terminal_close', { sessionId })
                      setSession('')
                      setExit(undefined)
                      setTruncated(false)
                      setFailed(false)
                      web.current?.injectJavaScript('window.terminal.reset();true')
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
                Alert.alert(
                  t('结束终端进程？', 'End the terminal session?'),
                  t(
                    '关闭会中断进程。要保留进程，请直接返回。',
                    'Closing stops the process. Go back to keep it running.',
                  ),
                  [
                    { text: t('取消', 'Cancel'), style: 'cancel' },
                    { text: t('结束进程', 'End session'), style: 'destructive', onPress: end },
                  ],
                )
              }}
            />
          </>
        )}
      </View>
      {(truncated || !online || failed || exit !== undefined) && (
        <View style={[styles.wrap, { paddingHorizontal: 16 }]}>
          <Txt kind="meta" style={{ color: c.danger }}>
            {!online
              ? t('已离线', 'Offline')
              : failed
                ? t('连接中断，未重放按键', 'Disconnected. Input was not replayed.')
                : exit !== undefined
                  ? 'Exit ' + exit
                  : t('早期输出已截断', 'Earlier output truncated')}
          </Txt>
          {online && failed && (
            <Button
              variant="plain"
              label={t('恢复输出', 'Resume output')}
              onPress={() => setFailed(false)}
            />
          )}
        </View>
      )}
      <WebView<object>
        ref={web}
        source={source}
        style={{ flex: 1, backgroundColor: '#151618' }}
        originWhitelist={['*']}
        incognito
        setBuiltInZoomControls={false}
        keyboardDisplayRequiresUserAction={false}
        onContentProcessDidTerminate={() => {
          cursor.current = 0
          setReady(false)
          web.current?.reload()
        }}
        onRenderProcessGone={() => {
          cursor.current = 0
          setReady(false)
          web.current?.reload()
        }}
        onShouldStartLoadWithRequest={(r) => r.url === 'about:blank' || r.url === source.baseUrl}
        allowFileAccess={false}
        domStorageEnabled={false}
        setSupportMultipleWindows={false}
        onMessage={(event) => {
          let data
          try {
            data = JSON.parse(event.nativeEvent.data)
          } catch {
            return
          }
          if (!data || typeof data !== 'object') return
          if (data.ready) setReady(true)
          if (typeof data.cursor === 'number') acknowledged.current?.(data.cursor)
          if (Number.isInteger(data.cols) && Number.isInteger(data.rows)) {
            size.current = { cols: Math.max(10, data.cols), rows: Math.max(3, data.rows) }
            control(size.current)
          }
          if (data.epoch === epoch.current && typeof data.input === 'string' && data.input)
            control({ data: data.input })
          if (typeof data.copy === 'string') {
            if (data.copy) void Clipboard.setStringAsync(data.copy)
            else notice(t('请先选择要复制的内容', 'Select text first'))
          }
        }}
      />
      {!!sessionId && (
        <View>
          <ScrollView
            horizontal
            keyboardShouldPersistTaps="always"
            directionalLockEnabled
            decelerationRate={reduceMotion ? 'normal' : 'fast'}
            snapToOffsets={
              !reduceMotion && stops.length === keys.length && stops.every(Number.isFinite)
                ? stops.slice().sort((a, b) => a - b)
                : undefined
            }
            contentContainerStyle={{ paddingHorizontal: 8, gap: 4 }}
          >
            {keys.map(([label, data], index) => (
              <View
                key={label}
                onLayout={(e) => {
                  const left = Math.max(0, e.nativeEvent.layout.x - 8)
                  updateStops((old) => {
                    if (old[index] === left) return old
                    const next = Array.from({ length: keys.length }, (_, i) => old[i])
                    next[index] = left
                    return next
                  })
                }}
              >
                <Button
                  variant="secondary"
                  label={label}
                  disabled={!running}
                  onPress={() => control({ data })}
                />
              </View>
            ))}
          </ScrollView>
        </View>
      )}
    </View>
  )
}
