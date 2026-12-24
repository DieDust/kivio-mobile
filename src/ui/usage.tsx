import { corners } from './corners'
import { useState } from 'react'
import { ScrollView, StyleSheet, View, useWindowDimensions } from 'react-native'
import { ChartNoAxesColumn, RefreshCw } from 'lucide-react-native'
import { useIsFocused } from '@react-navigation/native'
import { useSafeAreaInsets } from 'react-native-safe-area-context'
import { mobile, type Host } from '../core'
import { Empty, Header, IconButton, Row, Segments, SurfaceCard, Txt, styles, useKit, useReadingExtraPad } from './kit'
import { Loading, deviceStatus, freshness, join, machine, stamp, useDirectory, useFlow, useLoad } from './flow'

const ranges = ['today', '7d', '30d'] as const

export function Usage() {
  const { hosts } = useDirectory()
  const { t } = useKit()
  const { back } = useFlow()
  const [index, select] = useState(0)
  const insets = useSafeAreaInsets()
  const extraPad = useReadingExtraPad()
  return (
    <>
      <Header title={t('模型用量', 'Model usage')} onBack={back} />
      <View style={{ paddingHorizontal: extraPad }}>
        <Segments
          items={[t('今天', 'Today'), t('近 7 天', '7 days'), t('近 30 天', '30 days')]}
          index={index}
          onChange={select}
        />
      </View>
      <ScrollView contentContainerStyle={{ paddingBottom: 28 + insets.bottom, paddingHorizontal: extraPad, flexGrow: 1 }}>
        {hosts.length > 0 && (
          <Txt kind="meta" style={{ paddingHorizontal: 20, paddingTop: 12, paddingBottom: 2 }}>
            {t(
              '各台电脑按当地时间统计，仅展示汇总消耗。',
              'Each computer reports aggregated totals in its own time zone.',
            )}
          </Txt>
        )}
        {hosts.map((host) => (
          <Summary key={host.key} host={host} range={ranges[index]} />
        ))}
        {!hosts.length && (
          <Empty
            icon={ChartNoAxesColumn}
            title={t('连接电脑后查看用量', 'Connect a computer to view usage')}
          />
        )}
      </ScrollView>
    </>
  )
}

function Summary({ host: h, range }: { host: Host; range: (typeof ranges)[number] }) {
  const { c, t, zh } = useKit()
  const { open } = useFlow()
  const { width, fontScale } = useWindowDimensions()
  const stacked = width / fontScale < 300
  const focused = useIsFocused()
  const available = h.status === 'online' && h.full
  const state = useLoad(() => mobile.usage(h.key, range), [h.key, range], focused && available)
  const u = state.data
  const format = (n: number) => n.toLocaleString(zh ? 'zh-CN' : 'en-US')
  const totalIO = u ? Math.max(1, u.inputTokens + u.outputTokens) : 1
  const inputShare = u ? Math.round((u.inputTokens / totalIO) * 100) : 0

  return (
    <SurfaceCard style={{ marginHorizontal: 20, marginTop: 12 }}>
      <Row
        inset={false}
        hideBorder={!available && !state.busy && !state.failure}
        icon={machine(h)}
        title={h.label}
        subtitle={join(freshness(h, t) || deviceStatus(h, t), available && u && stamp(u.sampledAt, true))}
        onPress={() => open({ name: 'device', hostId: h.key })}
      />
      {(!u || !!state.failure) && (
        <Loading state={state} variant="cards" label={t('正在统计用量…', 'Loading usage…')} />
      )}
      {available && u ? (
        <View style={{ padding: 16, gap: 14 }}>
          <View style={styles.row}>
            <View accessible style={{ flex: 1, gap: 3 }}>
              <Txt kind="meta">{t('Token 总量', 'Total tokens')}</Txt>
              <Txt
                kind="headline"
                selectable
                style={{ fontSize: 26, lineHeight: 32, letterSpacing: -0.5, fontVariant: ['tabular-nums'] }}
              >
                {format(u.totalTokens)}
              </Txt>
            </View>
            <IconButton
              icon={RefreshCw}
              size={18}
              label={join(t('刷新用量', 'Refresh usage'), h.label)}
              busy={state.busy}
              onPress={state.reload}
            />
          </View>

          {/* Input vs Output token proportion bar */}
          {u.inputTokens + u.outputTokens > 0 && (
            <View style={{ gap: 6 }}>
              <View
                style={{
                  height: 6,
                  borderRadius: corners.pill,
                  backgroundColor: c.surface,
                  flexDirection: 'row',
                  overflow: 'hidden',
                }}
              >
                <View style={{ flex: Math.max(2, inputShare), backgroundColor: c.sky }} />
                <View style={{ flex: Math.max(2, 100 - inputShare), backgroundColor: c.indigo }} />
              </View>
              <View style={[styles.row, { justifyContent: 'space-between' }]}>
                <View style={[styles.row, { gap: 5 }]}>
                  <View style={{ width: 6, height: 6, borderRadius: corners.pill, backgroundColor: c.sky }} />
                  <Txt kind="meta">{t(`输入 ${inputShare}%`, `Input ${inputShare}%`)}</Txt>
                </View>
                <View style={[styles.row, { gap: 5 }]}>
                  <View style={{ width: 6, height: 6, borderRadius: corners.pill, backgroundColor: c.indigo }} />
                  <Txt kind="meta">{t(`输出 ${100 - inputShare}%`, `Output ${100 - inputShare}%`)}</Txt>
                </View>
              </View>
            </View>
          )}

          <View
            style={[
              styles.wrap,
              {
                rowGap: 12,
                paddingTop: 12,
                borderTopWidth: StyleSheet.hairlineWidth,
                borderColor: c.border,
              },
            ]}
          >
            {(
              [
                [t('输入 Token', 'Input tokens'), u.inputTokens],
                [t('输出 Token', 'Output tokens'), u.outputTokens],
                [t('请求次数', 'Requests'), u.totalRequests],
                [t('失败次数', 'Failed'), u.failedRequests],
              ] as const
            ).map(([label, value]) => (
              <View key={label} accessible style={{ width: stacked ? '100%' : '47%', gap: 2 }}>
                <Txt kind="meta">{label}</Txt>
                <Txt style={{ fontSize: 15, fontWeight: '600', fontVariant: ['tabular-nums'] }}>
                  {format(value)}
                </Txt>
              </View>
            ))}
          </View>
        </View>
      ) : (
        !available && (
          <Txt kind="meta" style={{ paddingHorizontal: 16, paddingBottom: 14 }}>
            {h.status === 'online'
              ? t('此授权不提供用量统计。', 'Usage unavailable with this access.')
              : t('重新连接后可查看。', 'Reconnect to view usage.')}
          </Txt>
        )
      )}
    </SurfaceCard>
  )
}
