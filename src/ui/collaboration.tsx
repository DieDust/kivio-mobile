import { corners } from './corners'
import { useMemo, useState } from 'react'
import { RefreshControl, ScrollView, StyleSheet, View } from 'react-native'
import { ArrowLeftRight, ArrowUpRight, Check, MessageCircle, Plus, RotateCcw, Send, Users } from 'lucide-react-native'
import { mobile, type Bot, type BotGroup, type Collaboration, type Host } from '../core'
import {
  formatCollaborationPurpose,
  isRawCollaborationPurpose,
  resolveHostByEnvironmentId,
} from './delegationUi'
import { stage } from '../stage'
import { pluralEn } from './motion'
import {
  Button,
  Empty,
  Field,
  Header,
  IconButton,
  Row,
  Section,
  Segments,
  SurfaceCard,
  Txt,
  styles,
  useKit,
  useReadingExtraPad,
} from './kit'
import {
  Loading,
  RunStatus,
  deviceStatus,
  join,
  problem,
  stamp,
  useAction,
  useDirectory,
  useFlow,
  useLoad,
} from './flow'
import { useIsFocused } from '@react-navigation/native'
import { BotFace } from './home'
import { useDraft } from './draft'

function cleanFallbackName(raw: string | undefined, fallback: string) {
  if (!raw) return fallback
  // Hide raw UUIDs / opaque IDs while keeping human-readable names.
  if (/^[0-9a-f]{8}-[0-9a-f-]{12,}$/i.test(raw) || raw.length > 28) return fallback
  return raw
}

export function Exchange({
  host: h,
  job,
  botId,
  onRetried,
}: {
  host: Host
  job: Collaboration
  botId?: string
  onRetried?: () => void
}) {
  const { open } = useFlow()
  const { hosts } = useDirectory()
  const { c, t, zh, feedback, notice } = useKit()
  const { busy: retrying, run: runRetry } = useAction()
  const remote = job.targetEnvironmentId
    ? resolveHostByEnvironmentId(hosts, job.targetEnvironmentId, h)
    : h
  const senderBot = h.bots.find((b) => b.id === job.sender)
  const sender =
    senderBot?.name || job.senderName || cleanFallbackName(job.sender, t('来源 Bot', 'Source Bot'))
  const remoteBot = remote?.bots.find((b) => b.id === job.recipient)
  const recipient =
    remoteBot?.name || job.recipientName || cleanFallbackName(job.recipient, t('协作 Bot', 'Peer Bot'))
  const remoteLabel =
    remote?.label || (job.targetEnvironmentId ? t('其他电脑', 'Another computer') : undefined)
  const source = job.sourceConversationId || job.conversationId
  const rawPurpose = job.purpose || (isRawCollaborationPurpose(job.subject) ? job.subject : undefined)
  const purposeLabel = formatCollaborationPurpose(rawPurpose, zh)
  const displaySubject = !isRawCollaborationPurpose(job.subject) ? job.subject.trim() : ''
  const displayBody =
    job.body.trim() ||
    (job.targetEnvironmentId && !displaySubject
      ? t(
          `跨设备${purposeLabel || '协作'}：${sender} → ${recipient}`,
          `Cross-device ${purposeLabel || 'collaboration'}: ${sender} → ${recipient}`,
        )
      : '')
  const remoteTargetCid =
    job.targetEnvironmentId && remote
      ? job.targetConversationId || remoteBot?.homeConversationId
      : !job.targetEnvironmentId && job.conversationId && job.conversationId !== source
        ? job.conversationId
        : undefined
  const canOpenRemoteChat = Boolean(remote && remoteTargetCid)
  const canOpenRemoteBot = Boolean(job.targetEnvironmentId && remote && remoteBot && !remoteTargetCid)
  const isLocalFailed =
    !job.targetEnvironmentId &&
    ['failed', 'error', 'undelivered'].includes(job.status.trim().toLowerCase())
  const canRetry = Boolean(
    isLocalFailed && h.status === 'online' && h.writable && mobile.retryDirectMessage,
  )

  return (
    <View
      style={{
        paddingHorizontal: 20,
        paddingVertical: 14,
        borderBottomWidth: StyleSheet.hairlineWidth,
        borderColor: c.border,
        gap: 6,
      }}
    >
      <View style={[styles.row, { justifyContent: 'space-between', gap: 8 }]}>
        <View style={[styles.row, { flex: 1, minWidth: 0, gap: 5 }]}>
          {senderBot && <BotFace bot={senderBot} size={18} />}
          <Txt kind="label" numberOfLines={1} ellipsizeMode="tail" style={{ flexShrink: 1, minWidth: 0 }}>
            {sender}
          </Txt>
          <ArrowLeftRight size={12} strokeWidth={1.9} color={c.muted} style={{ flexShrink: 0 }} />
          {remoteBot && <BotFace bot={remoteBot} size={18} />}
          <Txt kind="label" numberOfLines={1} ellipsizeMode="tail" style={{ flexShrink: 1, minWidth: 0 }}>
            {recipient}
          </Txt>
        </View>
        <RunStatus value={job.status} />
      </View>
      <Txt kind="meta" numberOfLines={1} ellipsizeMode="tail">
        {join(purposeLabel, stamp(job.createdAt, true), remoteLabel)}
      </Txt>
      {(!!displaySubject || !!displayBody) && (
        <View
          style={{
            backgroundColor: c.surface,
            borderRadius: corners.inset,
            borderCurve: 'continuous',
            borderWidth: StyleSheet.hairlineWidth,
            borderColor: c.border,
            paddingHorizontal: 12,
            paddingVertical: 10,
            gap: 4,
          }}
        >
          {!!displaySubject && <Txt style={{ fontWeight: '600', color: c.text }}>{displaySubject}</Txt>}
          {!!displayBody && (
            <Txt selectable style={{ color: c.secondary, lineHeight: 20 }}>
              {displayBody}
            </Txt>
          )}
        </View>
      )}
      {!!job.error && <Txt style={{ color: c.danger }}>{job.error}</Txt>}
      {(source || canOpenRemoteChat || canOpenRemoteBot || canRetry) && (
        <View style={[styles.row, { flexWrap: 'wrap', gap: 8, paddingTop: 2 }]}>
          {source && (
            <Button
              variant="secondary"
              icon={MessageCircle}
              label={job.replyMessageId ? t('查看回传结果', 'View reply') : t('回到来源话题', 'Source topic')}
              onPress={() =>
                open({ name: 'chat', hostId: h.key, conversationId: source, messageId: job.replyMessageId })
              }
            />
          )}
          {canOpenRemoteChat && remote && remoteTargetCid && (
            <Button
              variant="secondary"
              icon={ArrowUpRight}
              label={
                job.targetEnvironmentId
                  ? t('打开对端会话', 'Open remote chat')
                  : t('打开目标会话', 'Open target chat')
              }
              onPress={() =>
                open({ name: 'chat', hostId: remote.key, conversationId: remoteTargetCid })
              }
            />
          )}
          {canOpenRemoteBot && remote && remoteBot && (
            <Button
              variant="secondary"
              icon={ArrowUpRight}
              label={t('打开对端 Bot', 'Open remote Bot')}
              onPress={() => open({ name: 'bot', hostId: remote.key, id: remoteBot.id })}
            />
          )}
          {canRetry && (
            <Button
              variant="secondary"
              icon={RotateCcw}
              busy={retrying}
              label={t('重试', 'Retry')}
              onPress={() =>
                runRetry(
                  async () => {
                    feedback('confirm')
                    await mobile.retryDirectMessage?.(h.key, botId || job.sender, job.id)
                    notice(t('已重新发送私聊', 'Retry dispatched'))
                    onRetried?.()
                  },
                  (msg) => notice(msg || problem(new Error('NETWORK'), t)),
                )
              }
            />
          )}
        </View>
      )}
    </View>
  )
}

type Peer = { hostId: string; botId: string; conversationId: string }
function eligible(h: Host, b: Bot) {
  return h.full && h.status === 'online' && h.writable && !b.paused && !!b.homeConversationId
}
function sameMember(a: Peer, b: Peer) {
  return a.hostId === b.hostId && a.botId === b.botId && a.conversationId === b.conversationId
}

export function Team({
  host: h,
  botId,
  mode,
  id,
}: {
  host: Host
  botId: string
  mode: 'groups' | 'new' | 'transfer' | 'room'
  id?: string
}) {
  const flow = useFlow()
  const { c, t } = useKit()
  const extraPad = useReadingExtraPad()
  const bot = h.bots.find((b) => b.id === botId)
  const allowed =
    h.full &&
    h.status === 'online' &&
    (mode === 'transfer' ? stage >= 2 : stage >= 3 && h.capabilities.botGroups === true)
  const focused = useIsFocused()
  const rooms = useLoad(
    () => mobile.groups(h.key, botId),
    [h.key, botId, h.collaborationSeq ?? 0],
    focused && allowed && (mode === 'groups' || mode === 'room'),
  )
  const room = rooms.data?.find((r) => r.id === id)
  const title =
    mode === 'groups'
      ? t('群组', 'Groups')
      : mode === 'transfer'
        ? t('跨设备委派', 'Cross-device delegation')
        : mode === 'room'
          ? room?.title || t('群组', 'Group')
          : t('新建群组', 'New group')
  return (
    <>
      <Header
        title={title}
        subtitle={join(bot?.name, h.label)}
        onBack={flow.back}
        right={
          mode === 'groups' &&
          allowed &&
          h.writable && (
            <IconButton
              icon={Plus}
              label={t('新建群组', 'New group')}
              onPress={() => flow.open({ name: 'team', mode: 'new', hostId: h.key, botId })}
            />
          )
        }
      />
      {!allowed || !bot ? (
        <Empty
          icon={Users}
          title={t('电脑当前不可用或缺少此权限。', 'Computer offline or access unavailable.')}
        />
      ) : (
        <ScrollView
          keyboardShouldPersistTaps="handled"
          contentContainerStyle={{ paddingBottom: 28, paddingHorizontal: extraPad }}
          refreshControl={
            mode === 'groups' || mode === 'room' ? (
              <RefreshControl
                colors={[c.accent]}
                tintColor={c.accent}
                refreshing={rooms.busy}
                onRefresh={rooms.reload}
              />
            ) : undefined
          }
        >
          <Loading state={rooms} />
          {mode === 'groups' ? (
            <>
              {rooms.data?.map((r) => (
                <Row
                  icon={Users}
                  key={r.id}
                  title={r.title}
                  subtitle={join(
                    t(r.members.length + ' 名接收者', pluralEn(r.members.length, 'recipient')),
                    stamp(r.posts.at(-1)?.createdAt),
                  )}
                  onPress={() => flow.open({ name: 'team', mode: 'room', id: r.id, hostId: h.key, botId })}
                />
              ))}
              {rooms.data?.length === 0 && (
                <Empty
                  icon={Users}
                  title={t('暂无群组', 'No groups yet')}
                  body={t(
                    '在此电脑选择多位 Bot，答复回到来源话题。',
                    'Select Bots on this computer. Replies return to the source topic.',
                  )}
                />
              )}
            </>
          ) : mode === 'room' && !room ? (
            !rooms.busy && !rooms.failure ? (
              <Empty title={t('群组已不存在', 'Group no longer available')} />
            ) : null
          ) : (
            <>
              {!!room && (
                <>
                  <Row
                    title={t('来源话题', 'Source topic')}
                    subtitle={bot.name}
                    onPress={() =>
                      flow.open({ name: 'chat', hostId: h.key, conversationId: room.conversationId })
                    }
                  />
                  {room.posts.map((post) => (
                    <View key={post.id}>
                      <Section
                        title={post.purpose === 'handoff' ? t('移交', 'Handoff') : t('提问', 'Question')}
                      />
                      <SurfaceCard style={{ marginHorizontal: 20, padding: 14, gap: 6 }}>
                        <Txt selectable>{post.body}</Txt>
                        <Txt kind="meta">{stamp(post.createdAt, true)}</Txt>
                      </SurfaceCard>
                      {post.deliveries.map((d) => (
                        <Exchange host={h} key={d.id} job={d} botId={botId} onRetried={rooms.reload} />
                      ))}
                    </View>
                  ))}
                </>
              )}
              {eligible(h, bot) ? (
                <Dispatch h={h} bot={bot} room={room} transfer={mode === 'transfer'} reload={rooms.reload} />
              ) : (
                <Empty
                  title={t('需要已启用的 Bot 和主话题', 'An active Bot and main conversation are required')}
                />
              )}
            </>
          )}
        </ScrollView>
      )}
    </>
  )
}

function Dispatch({
  h,
  bot,
  room,
  transfer,
  reload,
}: {
  h: Host
  bot: Bot
  room?: BotGroup
  transfer: boolean
  reload: () => void
}) {
  const { t, c, notice } = useKit()
  const flow = useFlow()
  const { hosts } = useDirectory()
  const [name, setName] = useState('')
  const [purpose, select] = useState<0 | 1>(0)
  const [members, choose] = useState<Peer[]>(() => room?.members.map((m) => ({ ...m, hostId: h.key })) || [])
  const { busy, run } = useAction()
  const [error, fail] = useState('')
  const peers = useMemo(
    () =>
      (transfer ? hosts.filter((remote) => remote.environmentId !== h.environmentId) : [h]).flatMap(
        (remote) =>
          remote.bots
            .filter((b) => eligible(remote, b) && (transfer || b.id !== bot.id))
            .map((b) => ({
              host: remote,
              bot: b,
              member: { hostId: remote.key, botId: b.id, conversationId: b.homeConversationId! },
            })),
      ),
    [h, hosts, bot.id, transfer],
  )
  const unavailable = members.some((m) => !peers.some((p) => sameMember(m, p.member)))
  const target = transfer && !unavailable ? members[0] : undefined
  const link = useLoad(
    () => mobile.transferable(h.key, bot.id, target!.hostId, target!.botId),
    [h.key, bot.id, target?.hostId, target?.botId, target?.conversationId],
    !!target,
  )
  const draftId = 'dispatch:' + JSON.stringify([bot.id, room?.id, transfer, ...members])
  const { text, edit } = useDraft(h, draftId)
  const title = room?.title || name.trim()
  const pending = h.deliveries.find(
    (d) =>
      d.command === (transfer ? 'bots_transfer_host' : 'bot_group_post') &&
      d.conversationId === (room?.conversationId || bot.homeConversationId) &&
      (d.state === 'unknown' || d.state === 'sending'),
  )
  const blocked =
    !!pending ||
    unavailable ||
    title.length > 80 ||
    text.length > 4000 ||
    !members.length ||
    !text.trim() ||
    (transfer ? !target || !link.data || link.busy || !!link.failure : !title)
  function send() {
    if (blocked) return
    run(async () => {
      fail('')
      const intent = purpose === 0 ? 'question' : 'handoff'
      if (transfer && target) {
        if (!(await mobile.transferable(h.key, bot.id, target.hostId, target.botId))) throw Error('DENIED')
        await mobile.transfer(h.key, bot.id, target.hostId, target.botId, text, intent)
      } else if (!transfer) {
        await mobile.postGroup(h.key, bot.id, {
          id: room?.id,
          title,
          body: text,
          conversationId: room?.conversationId || bot.homeConversationId!,
          members: members.map(({ botId, conversationId }) => ({ botId, conversationId })),
          purpose: intent,
        })
      } else return
      edit('')
      notice(
        transfer
          ? t(
              '两台电脑已接手，可以离开。答复将回到来源 Bot 主话题。',
              'Both computers accepted the delegation. Replies return to the source Bot’s main chat.',
            )
          : t(
              '电脑已接收，可以离开。请在来源话题查看回传。',
              'Accepted by computer. Replies return to the source topic.',
            ),
      )
      if (room) reload()
      else if (flow.isVisible()) flow.back()
    }, fail)
  }
  return (
    <>
      {!transfer && !room && (
        <View style={styles.pad}>
          <Field label={t('群组名称', 'Group name')} maxLength={80} value={name} onChangeText={setName} />
        </View>
      )}
      <Section title={t('接收者', 'Recipients')} count={members.length} />
      {!room &&
        peers.map(({ host, bot: peerBot, member }) => {
          const checked = members.some((m) => sameMember(m, member))
          return (
            <Row
              key={JSON.stringify(member)}
              title={peerBot.name}
              leadingWidth={36}
              leading={<BotFace bot={peerBot} size={36} />}
              subtitle={join(host.label, deviceStatus(host, t))}
              selected={checked}
              disabled={busy || (!transfer && members.length === 8 && !checked)}
              right={checked ? <Check color={c.accent} size={19} /> : undefined}
              onPress={() => {
                const next = checked
                  ? members.filter((m) => !sameMember(m, member))
                  : transfer
                    ? [member]
                    : [...members, member]
                choose(next)
                fail('')
              }}
            />
          )
        })}
      {!room && !peers.length && (
        <Empty
          title={t('没有符合条件的接收者', 'No available recipients')}
          body={
            transfer
              ? t(
                  '请在另一台已授权的电脑上启用 Bot 并打开它的主对话。',
                  'Enable a Bot and open its main chat on another authorized computer.',
                )
              : t(
                  '需要同一台电脑上的其他 Bot 及主对话。',
                  'Enable other Bots and open their main chats on this computer.',
                )
          }
        />
      )}
      {!!room && (
        <Txt style={{ paddingHorizontal: 20, paddingVertical: 6, color: c.secondary }}>
          {room.members
            .map((m) => h.bots.find((b) => b.id === m.botId)?.name || cleanFallbackName(m.botId, 'Bot'))
            .join(' · ')}
        </Txt>
      )}
      {!!target && <Loading state={link} />}
      {!!target && !link.busy && link.data === false && (
        <Txt style={{ color: c.danger, paddingHorizontal: 20, paddingVertical: 8 }}>
          {t('请先在两台电脑上完成 Bot 协作授权。', 'Authorize Bot collaboration on both computers first.')}
        </Txt>
      )}
      {unavailable && (
        <View style={styles.pad}>
          <Txt style={{ color: c.danger }}>
            {t('接收者或授权已变化，不能发送。', 'Recipient or authorization changed. Sending is disabled.')}
          </Txt>
          {!room && (
            <Button label={t('重新选择', 'Choose again')} variant="secondary" onPress={() => choose([])} />
          )}
        </View>
      )}
      {!!members.length && (
        <>
          <Section title={t('操作', 'Action')} />
          <Segments
            items={[t('提问', 'Question'), t('移交', 'Handoff')]}
            index={purpose}
            onChange={(i) => select(i === 1 ? 1 : 0)}
          />
          <View style={styles.pad}>
            <Txt kind="meta">
              {transfer
                ? t(
                    '以 ' +
                      bot.name +
                      ' 的身份交给另一台电脑。使用已有联接或建立单次授权，等待双方确认后即可离开，答复会回到来源 Bot 主话题。',
                    'Delegate as ' +
                      bot.name +
                      ' over an existing or single-use link. Wait for both computers to confirm. Replies return to the source Bot’s main chat.',
                  )
                : t(
                    '以 ' + bot.name + ' 的身份发送。每位接收者会收到独立私聊，答复回到原话题。',
                    'Sent as ' +
                      bot.name +
                      '. Each recipient receives a separate private message. Replies return to the original topic.',
                  )}
            </Txt>
            <Field
              multiline
              label={t('消息', 'Message')}
              maxLength={4000}
              value={text}
              onChangeText={edit}
              editable={!busy}
              style={{ minHeight: 104, textAlignVertical: 'top' }}
            />
            {pending?.state === 'unknown' ? (
              <Button
                variant="secondary"
                label={t('送达待确认，查看原回执', 'Delivery pending. Check receipt')}
                onPress={() => flow.open({ name: 'receipts' })}
              />
            ) : (
              !!error && <Txt style={{ color: c.danger }}>{error}</Txt>
            )}
            <Button label={t('发送', 'Send')} icon={Send} busy={busy} disabled={blocked} onPress={send} />
          </View>
        </>
      )}
    </>
  )
}
