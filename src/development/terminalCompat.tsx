import React, { forwardRef, useEffect, useRef, useState, useImperativeHandle } from 'react'
import { WebView } from 'react-native-webview'
import type { TerminalHandle, TerminalProps } from './terminalSurface'

const source = {
  html: require('../generated/terminal.json').html as string,
  baseUrl: 'https://terminal.invalid/',
}

export const TerminalCompat = forwardRef<TerminalHandle, TerminalProps>(function TerminalCompat(
  { gridFont, guardWrapped, onEvent, onReload, onError },
  ref,
) {
  const web = useRef<WebView<object>>(null)
  const [ready, setReady] = useState(false)
  const script = (js: string) => web.current?.injectJavaScript(js + ';true')
  useEffect(() => {
    if (ready) script('window.guardWrapped=' + JSON.stringify(guardWrapped))
  }, [ready, guardWrapped])
  useEffect(() => {
    if (ready) script('window.fontSize(' + gridFont + ')')
  }, [ready, gridFont])
  useImperativeHandle(
    ref,
    () => ({
      arm: (epoch) => script('window.inputEpoch=' + epoch),
      output: (data, reset, cursor) =>
        script('window.output(' + JSON.stringify(data) + ',' + reset + ',' + cursor + ')'),
      command: (name, value = '', ticket = 0) => {
        if (name === 'paste')
          return script(
            'if(window.inputEpoch===' + ticket + ')window.terminal.paste(' + JSON.stringify(value) + ')',
          )
        script(
          {
            reset: 'window.terminal.reset();window.latest()',
            copy: 'window.copySelection()',
            screen: 'window.lastScreen()',
            latest: 'window.latest()',
          }[name],
        )
      },
    }),
    [],
  )
  return (
    <WebView<object>
      ref={web}
      source={source}
      textZoom={100}
      style={{ flex: 1, backgroundColor: '#151618' }}
      originWhitelist={['*']}
      incognito
      setBuiltInZoomControls={false}
      keyboardDisplayRequiresUserAction={false}
      onContentProcessDidTerminate={onReload}
      onRenderProcessGone={onReload}
      onError={onError}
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
        onEvent(data)
      }}
    />
  )
})
