import { useState } from 'react'
import { ScrollView, View, useWindowDimensions } from 'react-native'
import { RefreshCw } from 'lucide-react-native'
import { useIsFocused } from '@react-navigation/native'
import { mobile, type Host } from '../core'
import { Empty, Header, IconButton, Row, Segments, Txt, styles, useKit } from './kit'
import { Device, Loading, deviceStatus, freshness, join, stamp, useDirectory, useFlow, useLoad } from './flow'

const ranges = ['today', '7d', '30d'] as const
export function Usage() {
  const { hosts } = useDirectory(),
    { t } = useKit(),
    { back } = useFlow()
  const [index, select] = useState(0)
  return (
    <>
      <Header title={t('模型用量', 'Model usage')} onBack={back} />
      <Segments
        items={[t('今天', 'Today'), t('近 7 天', '7 days'), t('近 30 天', '30 days')]}
        index={index}
        onChange={select}
      />
      <ScrollView contentContainerStyle={{ paddingBottom: 24 }}>
        <Txt kind="meta" style={{ padding: 16 }}>
          {t(
            '各台电脑按当地时间统计。仅显示汇总数据。',
            'Each computer reports totals in its own time zone.',
          )}
        </Txt>
        {hosts.map((host) => (
          <Summary key={host.key} host={host} range={ranges[index]} multi={hosts.length > 1} />
        ))}
        {!hosts.length && <Empty title={t('连接电脑后查看用量', 'Connect a computer to view usage')} />}
      </ScrollView>
    </>
  )
}

function Summary({ host: h, range, multi }: { host: Host; range: (typeof ranges)[number]; multi: boolean }) {
  const { c, t, zh } = useKit(),
    { open } = useFlow()
  const { width, fontScale } = useWindowDimensions()
  const stacked = width / fontScale < 300
  const focused = useIsFocused(),
    available = h.status === 'online' && h.full
  const state = useLoad(() => mobile.usage(h.key, range), [h.key, range], focused && available)
  const u = state.data
  const format = (n: number) => n.toLocaleString(zh ? 'zh-CN' : 'en-US')
  return (
    <View style={{ borderTopWidth: 1, borderColor: c.border }}>
      <Row
        title={h.label}
        subtitle={join(freshness(h, t) || deviceStatus(h, t), available && u && stamp(u.sampledAt, true))}
        secondary={multi && <Device host={h} />}
        onPress={() => open({ name: 'device', hostId: h.key })}
      />
      {(!u || !!state.failure) && <Loading state={state} />}
      {available && u ? (
        <View style={{ paddingHorizontal: 16, paddingBottom: 24, gap: 12 }}>
          <View style={styles.row}>
            <View accessible style={{ flex: 1, gap: 4 }}>
              <Txt kind="meta">{t('Token 总量', 'Total tokens')}</Txt>
              <Txt kind="headline" selectable style={{ fontVariant: ['tabular-nums'] }}>
                {format(u.totalTokens)}
              </Txt>
            </View>
            <IconButton
              icon={RefreshCw}
              label={join(t('刷新用量', 'Refresh usage'), h.label)}
              busy={state.busy}
              onPress={state.reload}
            />
          </View>
          <View style={[styles.wrap, { rowGap: 12 }]}>
            {(
              [
                [t('输入', 'Input'), u.inputTokens],
                [t('输出', 'Output'), u.outputTokens],
                [t('请求次数', 'Requests'), u.totalRequests],
                [t('失败次数', 'Failed'), u.failedRequests],
              ] as const
            ).map(([label, value]) => (
              <View key={label} accessible style={{ width: stacked ? '100%' : '48%', gap: 4 }}>
                <Txt kind="meta">{label}</Txt>
                <Txt style={{ fontWeight: '600', fontVariant: ['tabular-nums'] }}>{format(value)}</Txt>
              </View>
            ))}
          </View>
        </View>
      ) : (
        !available && (
          <Txt kind="meta" style={{ padding: 16 }}>
            {h.status === 'online'
              ? t('此授权不提供用量统计。', 'Usage unavailable with this access.')
              : t('重新连接后可查看。', 'Reconnect to view usage.')}
          </Txt>
        )
      )}
    </View>
  )
}
