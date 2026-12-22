import { useState } from 'react'
import { View } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import { Activity, Check, Link2, ListFilter, Mail, MessageCircleQuestion, Pin } from 'lucide-react-native'
import type { Host } from '../core/types'
import { deviceIdentityKey, matchesDeviceFilter } from '../core/devices'
import { statuses, workspaceUrl, type WorkspaceFilter } from './filters'
import { needsAuth } from './feed'
import { Button, Row, Sheet, Txt, styles, useKit, type Translate } from './kit'
import { deviceStatus, machine } from './flow'

export type Facets = Pick<WorkspaceFilter, 'status'> & { hostId?: string }

const icons = {
  all: ListFilter,
  unread: Mail,
  pending: MessageCircleQuestion,
  running: Activity,
  pinned: Pin,
}

export const statusNames = (t: Translate) => ({
  all: t('全部', 'All'),
  unread: t('未读', 'Unread'),
  pending: t('待处理', 'Needs you'),
  running: t('运行中', 'Working'),
  pinned: t('已置顶', 'Pinned'),
})

export function WorkspaceFilters({
  hosts,
  filter,
  close,
  apply,
}: {
  hosts: Host[]
  filter: WorkspaceFilter & Facets
  close: () => void
  apply: (next: Facets) => void
}) {
  const { t, c, feedback } = useKit()
  const [status, choose] = useState(filter.status)
  const [hostId, select] = useState(filter.hostId)
  const [copied, result] = useState<boolean>()
  const names = statusNames(t)
  const devices = hosts.filter((h) => !needsAuth(h))
  const available = !hostId || devices.some((h) => matchesDeviceFilter(h, hostId))
  const long = filter.query.length > 128
  const copy = async () => {
    try {
      const url = workspaceUrl({ ...filter, status })
      const saved = await Clipboard.setStringAsync(url)
      result(saved)
      if (saved) feedback('confirm')
    } catch {
      result(false)
    }
  }
  return (
    <Sheet title={t('筛选工作台', 'Filter workspace')} close={close}>
      <View style={styles.pad}>
        <Txt kind="label">{t('对话状态', 'Conversation status')}</Txt>
        <View style={styles.wrap}>
          {statuses.map((value) => (
            <Button
              key={value}
              label={names[value]}
              selected={status === value}
              icon={status === value ? Check : icons[value]}
              variant={status === value ? 'primary' : 'secondary'}
              onPress={() => {
                if (status !== value) feedback('select')
                choose(value)
                result(undefined)
              }}
            />
          ))}
        </View>
      </View>
      {(devices.length > 1 || !!hostId) && (
        <>
          <Row
            title={t('全部电脑', 'All computers')}
            selected={!hostId}
            chevron={false}
            right={!hostId && <Check size={18} color={c.accent} />}
            onPress={() => {
              if (hostId) feedback('select')
              select(undefined)
            }}
          />
          {devices.map((h) => {
            const selected = matchesDeviceFilter(h, hostId ?? null)
            return (
              <Row
                key={h.key}
                title={h.label}
                subtitle={deviceStatus(h, t)}
                icon={machine(h)}
                selected={selected}
                chevron={false}
                right={selected && <Check size={18} color={c.accent} />}
                onPress={() => {
                  if (!selected) feedback('select')
                  select(deviceIdentityKey(h))
                }}
              />
            )
          })}
        </>
      )}
      <View style={styles.pad}>
        {!available && (
          <Txt kind="meta">{t('原电脑已不可用，请重新选择。', 'Computer unavailable. Choose again.')}</Txt>
        )}
        <View style={styles.wrap}>
          <View style={{ flexGrow: 1, flexBasis: 140 }}>
            <Button
              label={t('应用筛选', 'Apply filters')}
              disabled={!available}
              onPress={() => apply({ status, hostId })}
            />
          </View>
          <Button
            variant="plain"
            label={t('重置筛选', 'Reset filters')}
            onPress={() => apply({ status: 'all' })}
          />
        </View>
        <Txt kind="meta">
          {long
            ? t(
                '搜索内容超过 128 个字符，无法复制链接。',
                'Shorten the query to 128 characters to copy a link.',
              )
            : t(
                '链接包含当前分类、状态和搜索词，不包含电脑选择或对话内容。',
                'Links include the view, status and search text. Computers and messages stay private.',
              )}
        </Txt>
        <Button
          label={t('复制筛选链接', 'Copy filter link')}
          variant="secondary"
          icon={Link2}
          onPress={copy}
          disabled={long}
        />
        {copied !== undefined && (
          <Txt
            accessibilityLiveRegion="polite"
            kind="meta"
            style={{ color: copied ? c.success : c.danger }}
          >
            {copied
              ? t('链接已复制', 'Link copied')
              : t('无法复制链接，请重试。', 'Could not copy link. Try again.')}
          </Txt>
        )}
      </View>
    </Sheet>
  )
}
