import { corners } from './corners'
import { useTypingViewport } from './keyboardView'
import {
  terminalFont,
  terminalPoll,
  terminalLayout,
  terminalPaste,
  lineModeOutput,
} from '../development/controls'
import { TerminalSurface, type TerminalHandle } from '../development/terminalSurface'
import { fromByteArray } from 'base64-js'
import { TerminalKeys, useTerminalInput } from '../development/terminalKeys'
import { usePrompt } from './prompts'
import { useEffect, useRef, useState, type ComponentRef } from 'react'
import { AppState, Keyboard, ScrollView, Text, TextInput, View } from 'react-native'
import { WebView } from 'react-native-webview'
import * as Clipboard from 'expo-clipboard'
import { ArrowDown, ArrowLeft, ArrowUp, Copy, FileText, Monitor, RotateCcw, Search } from 'lucide-react-native'
import { phone, type Document } from '../../modules/kivio-agent'
import { mobile } from '../core'
import { routesOf } from '../core/devices'
import { useDirectory, type Target } from './flow'
import { draftText, flushLiveDraft } from './draft'
import { Group, Icon, Item, row, useColors } from './phoneKit'
import { Button, Field, useKit, useWindowMetrics } from './kit'

export function Console() {
  const c = useColors()
  const { t: tr } = useKit()
  const ask = usePrompt()
  const [value, set] = useState('')
  const [mode, setMode] = useState('opening')
  const [counter, restart] = useState(0)
  const [pageKey, reload] = useState(0)
  const [tail, setTail] = useState(true)
  const [loadFailed, setLoadFailed] = useState(false)
  const wake = useRef<() => void>(undefined)
  const refreshPage = () => {
    setReady(false)
    setLoadFailed(false)
    setTail(true)
    reload((n) => n + 1)
  }
  const [ready, setReady] = useState(false)
  const grid = useRef<TerminalHandle>(null)
  const editor = useRef<ComponentRef<typeof TextInput>>(null)
  const epoch = useRef(0)
  const { fontScale } = useWindowMetrics()
  const { usable } = useTypingViewport()
  const layout = terminalLayout(usable, fontScale)
  const [editing, edit] = useState(false)
  const gridFont = terminalFont(13, fontScale)
  const failed = () => {
    setReady(false)
    setLoadFailed(true)
  }
  const transcript = useRef('')
  const size = useRef('48x24')
  const bridge = phone!
  const pty = mode === 'pty'
  const live = pty || mode === 'line'
  useEffect(() => {
    if (ready || loadFailed) return
    const timer = setTimeout(() => setLoadFailed(true), 12000)
    return () => clearTimeout(timer)
  }, [ready, loadFailed, pageKey])
  useEffect(() => {
    if (!ready) return
    let disposed = false
    let timer: ReturnType<typeof setTimeout>
    let current = ''
    let lineMode = false
    let lastWasCR = false
    const version = ++epoch.current
    let reading = false,
      idle = 0,
      opened = false
    const poll = async () => {
      if (disposed || !opened || reading || current === 'closed' || AppState.currentState !== 'active') return
      reading = true
      clearTimeout(timer)
      try {
        const { chunk, mode: next } = JSON.parse(await bridge.console('read', ''))
        if (disposed) return
        if (current !== next) {
          current = next
          setMode(next)
          if (next === 'pty') {
            grid.current?.arm(version)
            void bridge.console('resize', size.current).catch(() => {})
          } else {
            if (next === 'line') lineMode = true
            grid.current?.arm(0)
          }
        }
        if (chunk) {
          transcript.current = (transcript.current + chunk).slice(-64000)
          const text = lineMode ? lineModeOutput(chunk, lastWasCR) : chunk
          lastWasCR = chunk.endsWith('\r')
          grid.current?.output(fromByteArray(new TextEncoder().encode(text)), false, 0)
        }
        idle = chunk ? 0 : idle + 1
        if (next !== 'closed' && AppState.currentState === 'active')
          timer = setTimeout(poll, chunk ? 36 : terminalPoll(idle))
      } catch {
        opened = false
        if (!disposed) setMode('closed')
      } finally {
        reading = false
      }
    }
    wake.current = () => {
      idle = 0
      void poll()
    }
    const sub = AppState.addEventListener('change', (next) => {
      if (next === 'active') wake.current?.()
      else clearTimeout(timer)
    })
    setMode('opening')
    transcript.current = ''
    grid.current?.arm(0)
    grid.current?.command('reset')
    setTail(true)
    bridge
      .console('open', '')
      .then(() => {
        if (disposed) return
        opened = true
        return poll()
      })
      .catch(() => {
        if (!disposed) setMode('closed')
      })
    return () => {
      disposed = true
      ++epoch.current
      grid.current?.arm(0)
      sub.remove()
      wake.current = undefined
      clearTimeout(timer)
      void bridge.console('close', '').catch(() => {})
    }
  }, [counter, ready])
  async function send(data: string) {
    if (!live || !data || AppState.currentState !== 'active') return false
    try {
      await bridge.console('write', data)
      wake.current?.()
      return true
    } catch {
      ask(tr('终端已断开，请点右上角重启。', 'Disconnected. Tap Restart to reconnect.'))
    }
  }
  const input = useTerminalInput(pty, (data) => void send(data))
  async function paste(proposed?: string) {
    const ticket = epoch.current
    const active = () => pty && ticket === epoch.current && AppState.currentState === 'active'
    const text = proposed ?? (await Clipboard.getStringAsync().catch(() => ''))
    if (!active()) return
    const item = terminalPaste(text)
    if (item.kind === 'blocked' || text.length > 4000)
      return ask(tr('内容太长或包含控制字符', 'Too much text or unsupported control characters'))
    if (item.kind === 'empty') return ask(tr('剪贴板为空', 'Clipboard is empty'))
    const apply = (data: string) => {
      if (!active() || !data) return
      input.reset()
      grid.current?.command('paste', data, ticket)
    }
    if (item.kind === 'single') return apply(item.text)
    ask(
      tr('粘贴到本机终端？', 'Paste into this phone’s terminal?'),
      tr('回车或制表符可能直接执行命令。', 'Newlines and tabs can run commands.'),
      [
        { text: tr('取消', 'Cancel'), style: 'cancel' },
        ...(item.withoutReturn !== item.text && item.withoutReturn
          ? [{ text: tr('去掉末尾回车', 'Trim trailing Enter'), onPress: () => apply(item.withoutReturn) }]
          : []),
        { text: tr('原样粘贴', 'Paste as is'), style: 'destructive', onPress: () => apply(item.text) },
      ],
      item.text,
    )
  }
  const submit = () => {
    if (!live) return
    input.reset()
    void send(value + '\r').then((sent) => {
      if (sent) set((previous) => (previous === value ? '' : previous))
    })
  }
  return (
    <View
      style={{
        flex: 1,
        backgroundColor: '#151618',
        borderRadius: layout.focus ? 0 : corners.card,
        margin: layout.focus ? 0 : 9,
        padding: layout.focus ? 0 : 10,
      }}
    >
      {(!layout.hideTools || !live) && (
        <View style={[row, { paddingLeft: 7 }]}>
          <View
            style={{
              width: 8,
              height: 8,
              borderRadius: corners.pill,
              backgroundColor: live ? '#48cd98' : '#efb35f',
              marginRight: 8,
            }}
          />
          <Text style={{ flex: 1, fontSize: 14, color: '#eee' }}>
            {loadFailed
              ? tr('终端显示暂不可用', 'Terminal display unavailable')
              : pty
                ? 'Android / PTY'
                : mode === 'line'
                  ? 'Android / sh'
                  : mode === 'closed'
                    ? tr('会话已结束', 'Session ended')
                    : tr('正在连接…', 'Connecting…')}
          </Text>
          {!tail && (
            <Icon
              icon={ArrowDown}
              label={tr('回到最新', 'Jump to latest')}
              color="#eee"
              onPress={() => grid.current?.command('latest')}
            />
          )}
          <Icon
            icon={Copy}
            label={tr('复制输出', 'Copy output')}
            color="#bbb"
            onPress={() => grid.current?.command('copy')}
          />
          <Icon
            icon={RotateCcw}
            label={tr('重启', 'Restart')}
            color="#bbb"
            onPress={() => {
              if (!ready || loadFailed) return refreshPage()
              const reset = () => {
                input.reset()
                restart((v) => v + 1)
              }
              if (!live) return reset()
              ask(
                tr('重启本机终端？', 'Restart terminal?'),
                tr(
                  '当前进程将结束，输入框中的草稿会保留。',
                  'This ends the running process and keeps your draft.',
                ),
                [
                  { text: tr('取消', 'Cancel'), style: 'cancel' },
                  { text: tr('重启', 'Restart'), style: 'destructive', onPress: reset },
                ],
              )
            }}
          />
        </View>
      )}
      {!layout.focus && (
        <Text style={{ paddingHorizontal: 7, color: '#a2a5ad', fontSize: 12, paddingBottom: 8 }}>
          {tr('隔离会话 · 仅接受手动输入 · 离开时关闭', 'Manual input only · Closes when you leave')}
        </Text>
      )}
      <View style={{ flex: 1, minHeight: 0, flexDirection: layout.sideKeys ? 'row' : 'column' }}>
        <TerminalSurface
          key={pageKey}
          ref={grid}
          gridFont={gridFont}
          guardWrapped={false}
          onReload={refreshPage}
          onError={failed}
          onEvent={(data) => {
            if (data.failed) return failed()
            if (data.ready) {
              setLoadFailed(false)
              setReady(true)
            }
            if (typeof data.tail === 'boolean') setTail(data.tail)
            if (Number.isInteger(data.cols) && Number.isInteger(data.rows)) {
              size.current = data.cols + 'x' + data.rows
              if (pty) void bridge.console('resize', size.current).catch(() => {})
            }
            if (
              typeof data.copy === 'string' &&
              AppState.currentState === 'active' &&
              data.epoch === (pty ? epoch.current : 0)
            ) {
              const copy = data.screen
                ? transcript.current.replace(/\x1b\[[0-9;?]*[ -/]*[@-~]/g, '')
                : data.copy
              if (copy) void Clipboard.setStringAsync(copy).catch(() => ask(tr('复制失败', 'Could not copy')))
            }
            if (!pty || data.epoch !== epoch.current) return
            if (typeof data.review === 'string') return void paste(data.review)
            if (data.paste) return void paste()
            if (typeof data.input === 'string') input.type(data.input)
          }}
        />
        {!(layout.hideTools && (editing || !pty)) && (
          <TerminalKeys
            input={input}
            side={layout.sideKeys}
            snippets={layout.hideTools ? undefined : ['uname -a', 'pwd', 'ls', 'id', 'date']}
            fill={(command) => {
              set(command)
              editor.current?.focus()
            }}
          />
        )}
      </View>
      <View
        style={[
          row,
          { gap: 10 },
          layout.focus && { paddingHorizontal: 8 },
          layout.hideTools && !editing && pty && { display: 'none' },
        ]}
      >
        <Text style={{ fontSize: 20, color: '#75d7a4' }}>$</Text>
        <TextInput
          ref={editor}
          disableFullscreenUI
          onFocus={() => edit(true)}
          onBlur={() => edit(false)}
          value={value}
          onChangeText={set}
          autoCapitalize="none"
          autoCorrect={false}
          maxLength={4095}
          placeholder={tr('输入命令', 'Enter command')}
          placeholderTextColor="#828a95"
          style={{ flex: 1, fontFamily: 'monospace', color: 'white', fontSize: 15 }}
          onSubmitEditing={submit}
          submitBehavior="submit"
        />
        <Icon
          icon={ArrowUp}
          label={tr('执行', 'Run')}
          disabled={!live}
          fill={c.blue}
          color="white"
          onPress={submit}
        />
      </View>
    </View>
  )
}

export function Browser({ usePage }: { usePage: (doc: Document) => void }) {
  const c = useColors()
  const { t: tr } = useKit()
  const ask = usePrompt()
  const web = useRef<WebView<object>>(null)
  const [query, set] = useState('')
  const [url, visit] = useState('')
  const [prior, setPrior] = useState(false)
  const [reading, read] = useState(false)
  const ticket = useRef('')
  const launch = () => {
    Keyboard.dismiss()
    const v = query.trim()
    if (!v) return
    const next = /^https:\/\//i.test(v)
      ? v
      : /^[\w.-]+\.[a-z]{2,}(\/.*)?$/i.test(v)
        ? 'https://' + v
        : 'https://www.bing.com/search?q=' + encodeURIComponent(v)
    visit(next)
    if (url === next) web.current?.reload()
  }
  return (
    <View style={{ flex: 1 }}>
      <View style={[row, { backgroundColor: c.paper, margin: 12, borderRadius: corners.pill, paddingLeft: 14 }]}>
        <Search size={17} color={c.sub} />
        <TextInput
          style={{ flex: 1, padding: 12, color: c.text }}
          value={query}
          onChangeText={set}
          onSubmitEditing={launch}
          placeholderTextColor={c.sub}
          placeholder={tr("搜索或输入 HTTPS 地址","Search or enter an HTTPS URL")}
          autoCapitalize="none"
          returnKeyType="go"
          autoFocus
        />
        <Icon icon={ArrowUp} onPress={launch} label={tr("打开网页","Open page")} color={c.blue} />
      </View>
      {!!url && (
        <>
          <WebView<object>
            ref={web}
            source={{ uri: url }}
            onNavigationStateChange={(v) => {
              set(v.url)
              setPrior(v.canGoBack)
            }}
            originWhitelist={['*']}
            allowFileAccess={false}
            allowUniversalAccessFromFileURLs={false}
            mixedContentMode="never"
            thirdPartyCookiesEnabled={false}
            incognito
            geolocationEnabled={false}
            setSupportMultipleWindows
            onShouldStartLoadWithRequest={(r) => r.url.startsWith('https://')}
            onMessage={(e) => {
              if (!ticket.current) return
              try {
                const data = JSON.parse(e.nativeEvent.data)
                if (data.id !== ticket.current) return
                ticket.current = ''
                read(false)
                if (typeof data.text === 'string' && data.text.trim())
                  usePage({ name: tr("网页正文","Page text"), text: data.text.slice(0, 2600) })
                else ask(tr("这个页面没有可读的正文。","No readable text on this page."))
              } catch {
                /* Ignore unrelated page messages. */
              }
            }}
          />
          <View style={[row, { gap: 10, padding: 12 }]}>
            <Icon
              icon={ArrowLeft}
              label={tr("网页后退","Back")}
              circle
              disabled={!prior}
              onPress={() => web.current?.goBack()}
            />
            <View style={{ flex: 1 }}>
              <Button
                label={tr("提取正文并核对","Extract and review text")}
                busy={reading}
                icon={FileText}
                onPress={() => {
                  const id = String(Date.now())
                  ticket.current = id
                  read(true)
                  web.current?.injectJavaScript(
                    `window.ReactNativeWebView.postMessage(JSON.stringify({id:'${id}',text:(document.querySelector('article,main')||document.body).innerText.slice(0,2600)})); true;`,
                  )
                  setTimeout(() => {
                    if (ticket.current === id) {
                      read(false)
                      ticket.current = ''
                      ask(tr("无法读取网页，请复制要使用的文字。","Can’t read this page. Copy the text you need."))
                    }
                  }, 5000)
                }}
              />
            </View>
          </View>
        </>
      )}
    </View>
  )
}

export function Handoff({ initial, go }: { initial: string; go: (t?: Target) => void }) {
  const [value, set] = useState(initial.slice(0, 8000))
  const { notice } = useKit()
  const c = useColors()
  const { t: tr } = useKit()
  const ask = usePrompt()
  const hosts = useDirectory().hosts.filter((h) => h.status === 'online' && h.writable)
  return (
    <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: 16 }}>
      <Text style={{ color: c.sub, marginBottom: 14, lineHeight: 21 }}>
        {tr("只会把下面这段文字追加到所选对话的草稿里。在电脑会话中核对后再发送。","This text will be added to your computer draft. Review it there before sending.")}
      </Text>
      <Field
        accessibilityLabel={tr('电脑草稿','Computer draft')}
        multiline
        value={value}
        onChangeText={set}
        maxLength={8000}
        textAlignVertical="top"
        style={{
          lineHeight:22,minHeight:135,maxHeight:260,
        }}
      />
      {hosts.map((h) => (
        <Group title={h.label || h.machine} key={h.key}>
          {h.threads
            .filter((t) => !t.archived)
            .map((t) => (
              <Item
                icon={Monitor}
                key={t.id}
                title={t.title || tr("无标题对话","Untitled chat")}
                sub={t.preview}
                onPress={() => {
                  if (!value.trim()) return
                  ask(tr("追加到电脑草稿？","Add to computer draft?"), (h.label || h.machine) + '  /  ' + t.title, [
                    { text: tr("取消","Cancel") },
                    {
                      text: tr("继续","Continue"),
                      onPress: async () => {
                        try {
                          await flushLiveDraft(h, t.id)
                          const now = routesOf(mobile.snapshot()).find(
                            (host) => host.key === h.key && host.environmentId === h.environmentId,
                          )
                          if (
                            !now?.writable ||
                            now.status !== 'online' ||
                            !now.threads.some((v) => v.id === t.id)
                          )
                            throw Error()
                          await mobile.draft(
                            h.key,
                            t.id,
                            [draftText(now, t.id), value.trim()].filter(Boolean).join('\n\n'),
                          )
                          go({ hostId: h.key, conversationId: t.id })
                        } catch {
                          notice(tr("无法写入草稿，请检查连接。","Check your connection and try again."))
                        }
                      },
                    },
                  ])
                }}
              />
            ))}
        </Group>
      ))}
      {!hosts.some((h) => h.threads.some((t) => !t.archived)) && (
        <Group title={tr("还没有可用的电脑会话","No computer chats available")}>
          <Item title={tr("连接电脑或新建对话","Connect a computer or start a chat")} icon={Monitor} onPress={() => go()} />
        </Group>
      )}
    </ScrollView>
  )
}
