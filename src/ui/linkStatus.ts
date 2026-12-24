import type { Host, State } from '../core/types'
import type { Translate } from './kit'

export function linkSetup(t: Translate) {
  return t(
    '若开关已开仍提示「请先将本机关联」，保持电脑端登录，将「允许远程访问本机」关掉再打开一次。等到显示「本机已在线」后刷新手机。无需填写本机地址。',
    'If the switch is on but says “Link this device”, stay signed in on the computer and turn remote access off and back on. Wait for “Online”, then refresh on your phone. No local address is needed.',
  )
}

function accessError(code: string | undefined, t: Translate) {
  switch (code) {
    case 'OFFLINE':
      return t('手机未联网，联网后再刷新。', 'Connect your phone to the internet and refresh.')
    case 'LOGIN':
    case 'REVOKED':
      return t('授权已过期，请重新登录 Kivio Link。', 'Sign in to Kivio Link again. Your session expired.')
    case 'CLOCK':
      return t('设备时间不一致，请开启自动校时后重试。', 'Enable automatic time and try again.')
    case 'TLS':
      return t('无法验证 Link 服务器证书，请核对服务器地址。', 'Could not verify the Link certificate. Check the server address.')
    case 'PROXY_AUTH':
      return t('代理认证失败，请检查手机端代理设置。', 'Proxy authentication failed. Check the proxy settings on your phone.')
    case 'RATE_LIMITED':
      return t('请求过于频繁，请稍后刷新。', 'Too many requests. Refresh again shortly.')
  }
  return ''
}

export function linkExpired({ account, error }: State) {
  return !!account && (error === 'LOGIN' || error === 'REVOKED')
}

// A local route may hide a Link route for the same verified device. Only a
// completed lookup of the account, across all routes, can report no computers.
export function linkNotice(state: State, t: Translate) {
  if (!state.account) return ''
  switch (state.linkDirectory) {
    case 'offline':
      return accessError('OFFLINE', t)
    case 'failed':
      return accessError(state.error, t) || t(
        '未能获取 Kivio Link 设备列表。请检查网络和服务器地址后刷新。',
        'Could not load the Kivio Link device list. Check the network and server address, then refresh.',
      )
    case 'ready':
      if (!(state.routes ?? state.hosts).some((h) => h.kind === 'link')) {
        return t('这个账号下还没有关联的电脑。', 'No computer is linked to this account. ') + linkSetup(t)
      }
  }
  return ''
}

export function deviceStatus(h: Host, t: Translate) {
  switch (h.status) {
    case 'mismatch':
      return t('需重新核验身份', 'Verify identity')
    case 'connecting':
      return t('正在连接', 'Connecting')
    case 'online':
      return h.writable ? t('已连接', 'Connected') : t('只读', 'Read only')
    case 'offline':
      if (h.connectionError === 'OFFLINE') return t('手机未联网', 'Phone offline')
      if (h.kind !== 'link') return t('离线', 'Offline')
      return h.relayStatus === 'offline' ? t('上次查询离线', 'Offline at last check') : t('未连接', 'Not connected')
    case 'upgrade':
      return t('版本不兼容', 'Update required')
    case 'approval':
      return t('等待电脑确认', 'Awaiting verification')
    case 'login':
    case 'revoked':
      return t('请重新授权', 'Reconnect required')
  }
}

export function linkDiagnostic(h: Host, t: Translate) {
  if (h.kind !== 'link' || h.status !== 'offline') return ''
  const local = accessError(h.connectionError, t)
  if (local) return local
  if (h.relayStatus === 'online') {
    return t(
      '上次查询时 Link 显示电脑在线，手机还没连上。请检查手机网络后重试。',
      'Link last reported the computer online. Check the phone’s connection and retry.',
    )
  }
  if (h.relayStatus === 'offline') {
    if (h.offlineReason === 'health_invalid_proof' || h.endpointFailure === 'invalid_health_proof')
      return t('Link 无法验证电脑身份，请在电脑端核对账号和设备。', 'Link could not verify this computer. Check the account and device on the computer.')
    if (h.offlineReason === 'health_timeout' || h.endpointFailure === 'timeout')
      return t('上次查询时电脑响应超时。请保持电脑唤醒、联网，稍后重试。', 'The computer timed out at the last check. Keep it awake and online, then retry.')
    if (h.offlineReason === 'tunnel_released' || h.endpointFailure === 'tunnel_down')
      return t('上次查询时电脑已断开 Link。请打开电脑端 Kivio，等到显示「本机已在线」后重试。', 'The computer was disconnected from Link at the last check. Open Kivio and retry when it shows “Online”.')
    if (h.endpointFailure === 'health_check_rejected')
      return t('电脑拒绝了 Link 的连接检查，请检查电脑端远程访问设置。', 'The computer rejected the Link check. Review its remote access settings.')
    if (h.endpointFailure === 'tunnel_protocol_error' || h.endpointFailure === 'invalid_health_response')
      return t('Link 无法识别电脑的响应，请检查电脑端版本后重试。', 'Link could not read the computer’s response. Check the desktop version and retry.')
  }
  return t('请在电脑端 Kivio Link 确认「本机已在线」后重试。', 'Check that Kivio Link shows “Online” on your computer and retry.')
}
