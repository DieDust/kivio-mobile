import React, { useMemo, useState } from 'react'
import { Image, ScrollView, StyleSheet, Text, View } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import {
  ArrowUpRight, BookOpen, Boxes, ChevronDown, ChevronRight, Copy, Cpu, Download,
  FileText, Settings2, ShieldCheck, type LucideIcon,
} from 'lucide-react-native'
import { corners } from './corners'
import { animateLayout } from './gestures'
import { Logo, useKit } from './kit'
import { Group, settingsColumn } from './phoneKit'
import { MotionPress } from './pressMotion'
import { useOpenReplyLink } from './phoneSources'
import { bundledEfforts, installedBuild, mobileLicense, mobileReleases, modelLibrary } from './phoneAboutInfo'

function AboutRow({ title, detail, icon: Icon, end: End = ChevronRight, onPress, expanded, external }: {
  title: string
  detail?: string
  icon: LucideIcon
  end?: LucideIcon
  onPress: () => void
  expanded?: boolean
  external?: boolean
}) {
  const { c } = useKit()
  return (
    <MotionPress
      accessibilityRole={external ? 'link' : 'button'}
      accessibilityLabel={[title, detail].filter(Boolean).join(' · ')}
      accessibilityState={expanded === undefined ? undefined : { expanded }}
      onPress={onPress}
      style={({ pressed }) => [s.row, { backgroundColor: pressed ? c.hover : 'transparent', borderTopColor: c.border }]}
    >
      <Icon color={c.secondary} size={18} strokeWidth={1.8} />
      <View style={s.body}>
        <Text style={[s.label, { color: c.text }]}>{title}</Text>
        {!!detail && <Text style={[s.detail, { color: c.secondary }]}>{detail}</Text>}
      </View>
      <End color={c.secondary} size={16} />
    </MotionPress>
  )
}

function Highlights() {
  const { t, c } = useKit()
  const items = [
    [t('网页来源', 'Web sources'),
      t('点回答里的脚注查看出处。展开来源，可区分网页原文、搜索摘要和仅标题的结果。',
        'Tap a footnote to open its source. Expand the source list to distinguish page text, search snippets and titles.')],
    [t('继续处理任务', 'Follow up on a task'),
      t('需要你补充线索时，已查到的网页结果会留在问题上方。',
        'When Kivio asks for more details, the web results it already found stay above the question.')],
    [t('电脑对话', 'Computer conversations'),
      t('在「电脑」里切换设备，再按最近、项目或集浏览对话。',
        'Switch devices in Computers, then browse conversations by recent activity, project or set.')],
  ]
  return (
    <View style={[s.highlights, { backgroundColor: c.surface, borderColor: c.border }]}>
      {items.map(([name, text]) => (
        <View key={name} style={s.highlight}>
          <Text style={[s.title, { color: c.text }]}>{name}</Text>
          <Text style={[s.detail, { color: c.secondary }]}>{text}</Text>
        </View>
      ))}
    </View>
  )
}

export function PhoneAbout({ buildLabel, installed, models, resources, check }: {
  buildLabel?: string
  installed: boolean
  models: () => void
  resources: () => void
  check: () => void
}) {
  const { t, c, feedback, notice, reduceMotion } = useKit()
  const [expanded, show] = useState(false)
  const [fallback, useFallback] = useState(false)
  const open = useOpenReplyLink()
  const build = installedBuild(buildLabel)
  const library = useMemo(bundledEfforts, [])
  const version = [
    build?.version && 'v' + build.version,
    build && t('构建号 ', 'Build ') + build.build,
  ].filter(Boolean).join(' · ')
  const copy = () => Clipboard.setStringAsync('Kivio · Android · ' + version)
    .then(() => notice(t('已复制版本信息', 'Version copied')))
    .catch(() => notice(t('复制失败', 'Could not copy')))
  return (
    <ScrollView contentContainerStyle={[settingsColumn, s.content]}>
      <Group title={t('应用', 'Application')}>
        <View style={s.identity}>
          {fallback ? <Logo size={52} /> : (
            <Image source={require('../../assets/icon.png')} accessible={false} style={s.icon}
              onError={() => useFallback(true)} />
          )}
          <View style={s.body}>
            <Text accessibilityRole="header" style={[s.name, { color: c.text }]}>Kivio</Text>
            <Text style={[s.detail, { color: c.secondary }]}>{t('Android 手机 AI 助手', 'AI assistant for Android')}</Text>
          </View>
        </View>
        <MotionPress
          accessibilityRole={version ? 'button' : 'text'}
          accessibilityHint={version ? t('点按复制版本信息', 'Tap to copy version details') : undefined}
          disabled={!version}
          onPress={copy}
          style={({ pressed }) => [s.info, { borderTopColor: c.border, backgroundColor: pressed ? c.hover : 'transparent' }]}
        >
          <Text style={[s.label, { color: c.text }]}>{t('当前版本', 'Current version')}</Text>
          <View style={s.version}>
            <Text style={[s.badge, { color: c.text, backgroundColor: c.soft }]}>
              {version || t('未读取到版本信息', 'Version unavailable')}
            </Text>
            {!!version && <Copy color={c.secondary} size={14} />}
          </View>
        </MotionPress>
        <AboutRow icon={BookOpen} title={t('版本导览', 'Release highlights')}
          detail={t('查看本版新特性', 'Explore this release')} expanded={expanded}
          end={expanded ? ChevronDown : ChevronRight} onPress={() => {
            feedback('select')
            animateLayout(reduceMotion)
            show(!expanded)
          }} />
        {expanded && <Highlights />}
        <View style={[s.info, { borderTopColor: c.border }]}>
          <Text style={[s.label, { color: c.text }]}>{t('开发者', 'Developer')}</Text>
          <Text style={[s.label, { color: c.secondary }]}>ZM</Text>
        </View>
      </Group>
      <Group title={t('更新', 'Updates')}>
        <AboutRow icon={Download} external end={ArrowUpRight} title={t('查看移动版发布页', 'View mobile releases')}
          detail="GitHub · kivio-app/kivio-mobile" onPress={() => open(mobileReleases)} />
        <Text style={[s.note, { color: c.secondary }]}>
          {t('本地版需手动更新。请从原安装来源获取同一签名的新版 APK，直接覆盖安装。签名不一致时请勿卸载，以免丢失本机数据。',
            'Update this local build manually with an APK from the original distributor, signed with the same key. If the signatures differ, keep the installed app to protect your local data.')}
        </Text>
        <AboutRow icon={Boxes} external end={ArrowUpRight} title={t('模型库', 'Model library')}
          detail={library.version + ' · ' + t(`${library.models} 个模型的推理强度资料，随应用更新。`,
            `Reasoning levels for ${library.models} models. Updated with the app.`)}
          onPress={() => open(modelLibrary)} />
        <AboutRow icon={Settings2} title={t('模型管理', 'Manage models')} onPress={models} />
      </Group>
      <Group title={t('本机与许可', 'Device and licenses')}>
        <AboutRow icon={Cpu} title={t('离线模型', 'On-device model') + ' · ' +
          (installed ? t('已安装', 'Installed') : t('未安装', 'Not installed'))}
          detail="Qwen2.5-0.5B-Instruct Q4_K_M · llama.cpp" onPress={resources} />
        <AboutRow icon={ShieldCheck} title={t('本机工具自检', 'Check device tools')} onPress={check} />
        <AboutRow icon={FileText} external end={ArrowUpRight} title={t('开源许可', 'Open-source license')}
          detail="GNU GPL v3" onPress={() => open(mobileLicense)} />
      </Group>
      <Text selectable style={[s.detail, { color: c.secondary }]}>
        {t('本机对话和文件保存在应用私有目录。使用在线模型会将消息和授权内容发送给相应服务商。离线模型与运行库的许可见 APK 中的 assets/notices。',
          'Local chats and files stay in app storage. Online models receive messages and content you authorize. See assets/notices in the APK for model and runtime licenses.')}
      </Text>
    </ScrollView>
  )
}

const s = StyleSheet.create({
  content: { paddingBottom: 28 },
  identity: { flexDirection: 'row', alignItems: 'center', gap: 13, padding: 15 },
  icon: { width: 52, height: 52, borderRadius: corners.field, borderCurve: 'continuous' },
  name: { fontSize: 19, lineHeight: 26, fontWeight: '600' },
  body: { flex: 1, minWidth: 0, gap: 3 },
  row: { flexDirection: 'row', alignItems: 'center', minHeight: 48, gap: 11, paddingVertical: 11,
    paddingHorizontal: 15, borderTopWidth: StyleSheet.hairlineWidth },
  info: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap',
    minHeight: 48, gap: 8, paddingHorizontal: 15, paddingVertical: 10, borderTopWidth: StyleSheet.hairlineWidth },
  version: { flexDirection: 'row', alignItems: 'center', gap: 7, maxWidth: '100%' },
  badge: { flexShrink: 1, fontSize: 13, lineHeight: 19, paddingHorizontal: 8, paddingVertical: 3,
    borderRadius: corners.inset, fontVariant: ['tabular-nums'] },
  label: { fontSize: 15.5, lineHeight: 22, fontWeight: '500' },
  detail: { fontSize: 13, lineHeight: 19 },
  note: { fontSize: 13, lineHeight: 19, paddingHorizontal: 15, paddingBottom: 12 },
  highlights: { marginHorizontal: 12, marginBottom: 12, padding: 12, gap: 13,
    borderRadius: corners.field, borderWidth: StyleSheet.hairlineWidth },
  title: { fontSize: 14, lineHeight: 20, fontWeight: '600' },
  highlight: { gap: 3 },
})
