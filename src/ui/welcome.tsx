import { transport } from '../../modules/kivio-transport'
import { useEffect, useRef, useState } from 'react'
import { View, useWindowDimensions } from 'react-native'
import { Laptop, QrCode, RefreshCw, ShieldCheck } from 'lucide-react-native'
import { mobile } from '../core'
import { Demo } from './demo'
import { DevicesArt } from './devicesArt'
import { useConnectionRefresh, useDiscovering } from './firstConnection'
import { deviceStatus, useAction, useDirectory, useFlow } from './flow'
import { Button, DelayedSpinner, Row, Sheet, styles, Txt, useKit } from './kit'

function ComputerGuide({
  close,
  next,
  signedIn,
}: {
  close: () => void
  next: () => void
  signedIn: boolean
}) {
  const { c, t } = useKit()
  const restore = useRef(true)
  const steps = [
    [
      t('开启电脑端访问', 'Enable remote access'),
      t(
        '打开电脑端「设置 → 远程访问 → Kivio Link」，登录账号并开启「允许远程访问本机」。',
        'On the computer, open Settings → Remote Access → Kivio Link. Sign in and turn on “Allow remote access to this device”.',
      ),
    ],
    [
      t('在手机上找到电脑', 'Find your computer'),
      signedIn
        ? t(
            '确认两边登录的是同一账号，然后在手机上刷新设备。',
            'Check that both devices use the same account, then refresh the list on your phone.',
          )
        : t(
            '在手机上登录同一账号，已开启访问的电脑会自动出现。',
            'Sign in with the same account on your phone. Your computers will appear automatically.',
          ),
    ],
    [
      t('核对并批准', 'Verify the phone'),
      t(
        '如果手机显示验证码，请在电脑上核对。两边一致时，再点「批准设备」。',
        'If your phone shows a code, check it on your computer. Choose Approve only if both codes match.',
      ),
    ],
  ]
  return (
    <Sheet title={t('设置远程访问', 'Set up remote access')} close={close} restoreFocus={restore}>
      <View style={{ padding: 20, gap: 20 }}>
        {steps.map(([title, detail], i) => (
          <View key={i} accessible style={[styles.row, { alignItems: 'flex-start', gap: 12 }]}>
            <View
              style={[
                styles.centered,
                { minWidth: 26, minHeight: 26, borderRadius: 15, backgroundColor: c.soft },
              ]}
            >
              <Txt kind="label" style={{ color: c.accent, fontWeight: '700' }}>
                {i + 1}
              </Txt>
            </View>
            <View style={{ flex: 1, gap: 5 }}>
              <Txt kind="title">{title}</Txt>
              <Txt style={{ color: c.secondary }}>{detail}</Txt>
            </View>
          </View>
        ))}
        <Txt kind="label" style={{ color: c.muted }}>
          {t(
            '出门前完成首次授权。远程使用时，电脑要保持唤醒、联网，应用也要保持运行。',
            'Approve your phone before leaving. Keep the computer awake and online with the app running.',
          )}
        </Txt>
        <Button
          label={signedIn ? t('刷新设备', 'Refresh devices') : t('登录并连接', 'Sign in to connect')}
          onPress={() => {
            restore.current = false
            next()
          }}
        />
      </View>
    </Sheet>
  )
}

export function ApprovalSteps({ route }: { route: string }) {
  const [value, set] = useState<{route: string; code: string}>()
  const code = value?.route === route ? value.code : undefined
  useEffect(() => {
    let active = true
    void transport.verificationCode?.(route).then(code => {
      if (active) set({route,code})
    }).catch(() => {})
    return () => { active = false }
  }, [route])
  const { c, t } = useKit()
  const { fontScale, width } = useWindowDimensions()
  return (
    <View style={{ gap: 12 }}>
      {!!code && (
        <Txt
          kind="headline"
          selectable
          style={{
            color: c.accent,
            textAlign: 'center',
            fontVariant: ['tabular-nums'],
            letterSpacing: 2,
            writingDirection: 'ltr',
            fontSize: Math.min(30, (width - 88) / (7 * fontScale)),
          }}
        >
          {code}
        </Txt>
      )}
      <Txt style={{ color: c.secondary }}>
        {code
          ? t(
              '在电脑上打开「设置 → 远程访问 → Kivio Link」。核对两边的验证码，一致时点击「批准设备」。',
              'On your computer, open Settings → Remote Access → Kivio Link. Choose Approve only if the codes match.',
            )
          : t(
              '在电脑上打开「设置 → 远程访问 → Kivio Link」，核对这部手机的连接请求。',
              'Check the request for this phone in Settings → Remote Access → Kivio Link on your computer.',
            )}
      </Txt>
      <Txt kind="meta">
        {t('批准后手机会自动连接。', 'Your phone will connect automatically after approval.')}
      </Txt>
    </View>
  )
}

function AwaitingAccess() {
  const { hosts } = useDirectory()
  const { t, c } = useKit()
  const { open } = useFlow()
  const { run, busy } = useAction()
  const single = hosts.length === 1 ? hosts[0] : undefined
  if (single?.status === 'approval')
    return (
      <View style={{ gap: 18 }}>
        <ShieldCheck size={40} strokeWidth={1.6} color={c.accent} style={{ alignSelf: 'center' }} />
        <Txt accessibilityRole="header" kind="headline" style={{ textAlign: 'center' }}>
          {t('在电脑上批准连接', 'Approve on your computer')}
        </Txt>
        <Txt kind="title" style={{ textAlign: 'center' }}>
          {single.label}
        </Txt>
        <ApprovalSteps route={single.key} />
        <Button
          label={t('检查连接', 'Check connection')}
          icon={RefreshCw}
          variant="secondary"
          busy={busy}
          onPress={() => run(() => mobile.retry(single.key))}
        />
        <Button
          label={t('电脑详情', 'Computer details')}
          variant="plain"
          onPress={() => open({ name: 'device', hostId: single.key })}
        />
      </View>
    )
  return (
    <View style={{ gap: 12 }}>
      <Txt accessibilityRole="header" kind="headline">
        {hosts.some((h) => h.status === 'approval')
          ? t('选择电脑核对验证码', 'Choose a computer to verify')
          : t('正在连接电脑', 'Connecting to your computer')}
      </Txt>
      {hosts.map((host) => (
        <Row
          key={host.key}
          icon={Laptop}
          title={host.label}
          subtitle={deviceStatus(host, t)}
          onPress={() => open({ name: 'device', hostId: host.key })}
          full
        />
      ))}
    </View>
  )
}

export function Welcome() {
  const { c, t } = useKit()
  const { open } = useFlow()
  const { hosts, account, error } = useDirectory()
  const { height, fontScale } = useWindowDimensions()
  const compact = height < 720 || fontScale > 1.15
  const [sheet, show] = useState<'guide' | 'demo'>()
  const { busy, run } = useAction()
  const refresh = useConnectionRefresh()
  const searching = useDiscovering()
  const close = () => show(undefined)
  const expired = error === 'LOGIN' || error === 'REVOKED'
  const signedIn = !!account && !expired
  const connect = () => {
    close()
    if (signedIn) void run(() => refresh())
    else open({ name: 'link' })
  }
  const help = signedIn
    ? t('检查电脑端设置', 'Check computer settings')
    : compact
      ? t('电脑端设置', 'Setup guide')
      : t('电脑端怎么开启？', 'Computer setup guide')
  return (
    <View
      style={{
        flexGrow: 1,
        justifyContent: 'center',
        width: '100%',
        maxWidth: 434,
        alignSelf: 'center',
        paddingHorizontal: compact ? 20 : 28,
        paddingTop: compact ? 8 : 18,
        paddingBottom: compact ? 6 : 36,
      }}
    >
      {hosts.length ? (
        <AwaitingAccess />
      ) : searching && !busy ? (
        <View style={[styles.centered, { gap: 16 }]}>
          <DelayedSpinner color={c.accent} />
          <Txt style={{ color: c.muted }} accessibilityLiveRegion="polite">
            {t('正在查找电脑…', 'Finding computers…')}
          </Txt>
        </View>
      ) : (
        <>
          {height >= 510 && fontScale < 1.6 && <DevicesArt compact={compact} />}
          <Txt
            kind="headline"
            accessibilityRole="header"
            style={[
              { textAlign: 'center', marginTop: compact ? 8 : 22 },
              fontScale > 1.5 && { fontSize: 22, lineHeight: 29 },
            ]}
          >
            {expired
              ? t('重新登录', 'Sign in again')
              : signedIn
                ? error
                  ? t('未能查找电脑', 'Couldn’t find computers')
                  : t('还没找到电脑', 'No computers yet')
                : t('连接你的电脑', 'Connect your computer')}
          </Txt>
          <Txt
            style={{ color: c.muted, textAlign: 'center', marginTop: 10, marginBottom: 4 }}
            textBreakStrategy="balanced"
          >
            {expired
              ? t(
                  '登录已过期，请重新登录电脑上使用的账号。',
                  'Your session expired. Sign in with the account you use on your computer.',
                )
              : signedIn
                ? error
                  ? t(
                      '检查网络和服务器地址，然后刷新设备。',
                      'Check your connection and server address, then refresh.',
                    )
                  : t(
                      '在电脑上登录同一账号，开启远程访问后刷新。',
                      'Sign in with the same account on the computer. Enable remote access, then refresh.',
                    )
                : error
                  ? t(
                      '读取设备失败，请检查网络后下拉刷新。',
                      'Couldn’t load devices. Check your network and pull to refresh.',
                    )
                  : t('用手机继续对话，查看任务进度。', 'Continue chats and check tasks on the go.')}
          </Txt>
          {signedIn && !!account.email && (
            <Txt kind="label" selectable style={{ textAlign: 'center', color: c.secondary }}>
              {account.email}
            </Txt>
          )}
          <View style={{ alignSelf: 'center', maxWidth: '100%' }}>
            <Button label={help} variant="plain" onPress={() => show('guide')} />
          </View>
          <View style={{ marginTop: compact ? 16 : 36, gap: compact ? 8 : 12 }}>
            <Button
              label={signedIn ? t('刷新设备', 'Refresh devices') : t('登录并连接', 'Sign in to connect')}
              icon={signedIn ? RefreshCw : undefined}
              busy={busy}
              onPress={connect}
            />
            <Button
              label={t('扫码配对', 'Pair with QR code')}
              icon={QrCode}
              variant="secondary"
              onPress={() => open({ name: 'pair' })}
            />
            <Button label={t('先体验一下', 'Try a demo')} variant="plain" onPress={() => show('demo')} />
          </View>
        </>
      )}
      {sheet === 'guide' && <ComputerGuide signedIn={signedIn} close={close} next={connect} />}
      {sheet === 'demo' && <Demo onClose={close} onConnect={connect} />}
    </View>
  )
}
