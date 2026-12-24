import { corners } from './corners'
import { useEffect, useState } from 'react'
import { AppState, Linking, Platform, StyleSheet, View } from 'react-native'
import { FocusablePressable as Pressable } from './gestures'
import { ExternalLink, RefreshCw } from 'lucide-react-native'
import { disablePush, enablePush, pushState } from '../../modules/kivio-transport'
import { stage } from '../stage'
import { Button, Toggle, Txt, styles, touch, useKit } from './kit'
import { Loading, deviceStatus, machine, stamp, useAction, useDirectory, useLoad } from './flow'

export function PushControls() {
  const { c, t, zh, notice } = useKit()
  const { routes, hosts } = useDirectory()
  const apple = Platform.OS === 'ios'
  const linked = (routes ?? hosts).filter((h) => h.kind === 'link')
  const supportsPush = (h: (typeof linked)[number]) =>
    (apple ? h.capabilities.apnsPush : h.capabilities.unifiedPush) === true
  const available = stage >= 2 && (Platform.OS === 'android' || apple) && linked.length > 0
  const { busy, run } = useAction()
  const view = useLoad(
    pushState,
    [JSON.stringify(linked.map((h) => [h.key, h.status, supportsPush(h)]))],
    available,
  )
  const [completed, toggle] = useState(false)
  const { data, reload } = view
  // Keep revocation available when a service vanishes or the host is offline.
  const devices = linked.filter(
    (h) => supportsPush(h) || data?.removalUnconfirmed?.[h.key] || (data?.hosts[h.key] ?? 'off') !== 'off',
  )
  useEffect(() => {
    if (!available) return
    const sub = AppState.addEventListener('change', (s) => {
      if (s === 'active') reload()
    })
    return () => sub.remove()
  }, [available, reload])
  useEffect(() => {
    if (!data || !available) return
    const now = Date.now()
    const delays = Object.values(data.leaseUntil ?? {})
      .filter((until) => until > now)
      .map((until) => until - now + 250)
    if (Object.values(data.hosts).includes('pending')) delays.push(3000)
    if (!delays.length) return
    const timer = setTimeout(reload, Math.min(2_000_000_000, ...delays))
    return () => clearTimeout(timer)
  }, [data, reload, available])
  if (available && !devices.length && (view.failure || view.busy)) return <Loading state={view} />
  if (!available || !devices.length)
    return (
      <Txt style={{ color: c.muted }}>
        {t(
          '当前连接不支持后台推送。打开 Kivio 即可同步各台电脑的提醒。',
          'Push is unavailable for this connection. Open Kivio to sync alerts from all computers.',
        )}
      </Txt>
    )
  const rejected = !!(data && !data.permitted && data.asked)
  const distributors = apple
    ? data?.distributors.filter((d) => d === 'APNs') || []
    : data?.distributors || []
  return (
    <>
      <Txt style={{ color: c.muted }}>
        {apple
          ? t(
              '需通过已配置推送的 Kivio Link 接收 Apple 通知。仅直连时打开 App 补读。',
              'Apple notifications require a push-enabled Kivio Link server. Direct connections sync when you open the app.',
            )
          : t(
              '需安装 UnifiedPush 分发器，并由 Kivio Link 或电脑提供可信推送服务。仅直连时打开 App 补读。',
              'Install a UnifiedPush distributor and configure a trusted push service on Kivio Link or the computer. Direct connections sync when you open the app.',
            )}
      </Txt>
      <Txt kind="meta">
        {t(
          '新版 Link 和电脑支持最长 24 小时的独立提醒。提醒不延长控制权限，打开后需重新验证连接。',
          'Updated Link and Host versions support alerts for up to 24 hours. Control access expires separately and is checked when you open an alert.',
        )}
      </Txt>
      <Loading state={view} />
      {!!data && !distributors.length && !(apple && rejected) && (
        <Txt>
          {apple
            ? t(
                '当前设备或安装版本暂不支持 Apple 推送。',
                'Apple push is unavailable on this device or app build.',
              )
            : t(
                '没有发现分发器，暂时收不到锁屏提醒。',
                'No distributor found. Lock screen alerts are unavailable.',
              )}
        </Txt>
      )}
      {!view.failure && (
        <Button
          icon={RefreshCw}
          variant="plain"
          label={t('重新检查', 'Check again')}
          disabled={busy || view.busy}
          onPress={reload}
        />
      )}
      {rejected && (
        <>
          <Txt>{t('系统通知权限尚未开启。', 'System notification permission is off.')}</Txt>
          <Button
            variant="secondary"
            icon={ExternalLink}
            label={t('打开系统设置', 'Open system settings')}
            onPress={() => run(() => Linking.openSettings())}
          />
        </>
      )}
      {!!distributors.length && (
        <Pressable
          accessibilityRole="switch"
          accessibilityState={{ checked: completed }}
          onPress={() => toggle((value) => !value)}
          style={({ pressed }) => [
            styles.row,
            {
              minHeight: touch,
              paddingHorizontal: 10,
              marginHorizontal: -10,
              borderRadius: corners.inset,
              borderCurve: 'continuous',
              backgroundColor: pressed ? c.hover : 'transparent',
            },
          ]}
        >
          <Txt style={{ flex: 1 }}>
            {t('注册时同时订阅完成提醒', 'Include completion alerts when registering')}
          </Txt>
          <View
            pointerEvents="none"
            importantForAccessibility="no-hide-descendants"
            accessibilityElementsHidden
          >
            <Toggle value={completed} />
          </View>
        </Pressable>
      )}
      {data &&
        devices.map((h) => {
          const lease = data.leaseUntil?.[h.key]
          const expired = !!lease && lease <= Date.now()
          const status =
            expired && data.hosts[h.key] === 'enabled' ? 'unavailable' : data.hosts[h.key] || 'off'
          const labels = {
            off: t('未开启', 'Off'),
            pending: t('注册中', 'Registering'),
            enabled: t('已注册', 'Registered'),
            failed: t('注册失败', 'Registration failed'),
            unavailable: t('服务不可用', 'Service unavailable'),
          }
          const Machine = machine(h)
          return (
            <View
              key={h.key}
              style={{
                gap: 8,
                paddingTop: 16,
                borderTopWidth: StyleSheet.hairlineWidth,
                borderColor: c.border,
              }}
            >
              <View style={[styles.row, { gap: 12 }]}>
                <Machine size={20} color={c.muted} />
                <View style={{ flex: 1, minWidth: 0, gap: 4 }}>
                  <Txt kind="label" numberOfLines={1} ellipsizeMode="tail">{h.label}</Txt>
                  <Txt
                    kind="meta"
                    numberOfLines={1}
                    ellipsizeMode="tail"
                    accessibilityLiveRegion="polite"
                    style={{
                      color: status === 'failed' ? c.danger : status === 'enabled' ? c.success : c.muted,
                    }}
                  >
                    {h.status === 'online' ? labels[status] : deviceStatus(h, t) + ' · ' + labels[status]}
                  </Txt>
                </View>
              </View>
              {data?.removalUnconfirmed?.[h.key] && status === 'off' && (
                <Txt kind="meta">
                  {t('本机已停用，远端撤销未确认。', 'Disabled locally. Remote revocation is unconfirmed.')}
                </Txt>
              )}
              {lease != null && lease > 0 && (status === 'enabled' || expired) && (
                <Txt kind="meta">
                  {expired
                    ? t(
                        '推送授权已过期。请重连电脑以重新注册。',
                        'Push authorization expired. Reconnect to register again.',
                      )
                    : t('推送授权有效至 ', 'Push authorized until ') +
                      stamp(lease, true) +
                      t('。到期后请重连电脑。', '. Reconnect when it expires.')}
                </Txt>
              )}
              {!supportsPush(h) && (
                <Txt kind="meta">
                  {t('当前连接未提供此推送服务。', 'Push is unavailable on this connection.')}
                </Txt>
              )}
              {supportsPush(h) && h.status === 'online' && !h.full && (
                <Txt kind="meta">
                  {t(
                    '注册推送需要电脑授予完整权限。',
                    'Registration requires full access to this computer.',
                  )}
                </Txt>
              )}
              {supportsPush(h) &&
                status !== 'enabled' &&
                status !== 'pending' &&
                distributors.map((d) => (
                  <Button
                    key={d}
                    disabled={busy || h.status !== 'online' || !h.full}
                    variant="secondary"
                    label={(status === 'failed' ? t('重试', 'Retry') : t('开启', 'Enable')) + ' · ' + d}
                    onPress={() =>
                      run(async () => {
                        try {
                          await enablePush(h.key, d, zh, completed)
                        } catch {
                          notice(
                            t(
                              '未能注册，请检查通知权限和推送服务。',
                              'Registration failed. Check permission and push service.',
                            ),
                          )
                        } finally {
                          reload()
                        }
                      })
                    }
                  />
                ))}
              {status !== 'off' && (
                <Button
                  variant="plain"
                  label={t('撤销推送', 'Disable push')}
                  disabled={busy}
                  onPress={() =>
                    run(async () => {
                      try {
                        const removed = await disablePush(h.key)
                        if (!removed)
                          notice(
                            t(
                              '本机已停用，远端撤销未确认。',
                              'Disabled locally. Remote revocation is unconfirmed.',
                            ),
                          )
                      } finally {
                        reload()
                      }
                    })
                  }
                />
              )}
            </View>
          )
        })}
    </>
  )
}
