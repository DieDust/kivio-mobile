import { corners } from './corners'
import { usePrompt } from './prompts'
import { useEffect, useState } from 'react'
import { StyleSheet, View } from 'react-native'
import { RefreshCw } from 'lucide-react-native'
import { mobile, type Bot, type Host } from '../core'
import { Button, Field, Sheet, Txt, styles, useKit } from './kit'
import { Loading, join, useAction, useLoad } from './flow'
import { compareMemory, type MemoryDraft } from './memoryDraft'

export function MemoryEditor({ host, bot, close }: { host: Host; bot: Bot; close: () => void }) {
  const { t, c, feedback, notice } = useKit()
  const ask = usePrompt()
  const online = host.status === 'online' && host.full
  const { run, busy } = useAction()
  const source = useLoad(() => mobile.memory(host.key, bot.id), [host.key, bot.id], online)
  const latest = source.data
  const [draft, edit] = useState<MemoryDraft>()
  const [error, fail] = useState('')
  const [wasWritable, permit] = useState(host.writable)
  useEffect(() => {
    if (latest) edit((current) => (current?.text === latest.content ? undefined : current))
  }, [latest])
  useEffect(() => {
    if (online) permit(host.writable)
  }, [online, host.writable])
  const comparison = latest && compareMemory(latest, draft)
  const dirty = comparison && comparison.state !== 'clean'
  const canEdit = !busy && (online ? host.writable : wasWritable)
  const verified = online && !source.busy && !source.failure
  const label = join(host.label, bot.name)

  function discard(done: () => void) {
    ask(t('放弃未保存的记忆修改？', 'Discard unsaved memory edits?'), label, [
      { text: t('继续编辑', 'Keep editing'), style: 'cancel' },
      { text: t('放弃修改', 'Discard edits'), style: 'destructive', onPress: done },
    ])
  }
  function requestClose() {
    if (busy) return
    if (dirty) discard(close)
    else close()
  }
  function save() {
    if (!verified || !canEdit || comparison?.state !== 'edited') return
    run(
      async () => {
        fail('')
        await mobile.saveMemory(host.key, bot.id, comparison.write)
        feedback('confirm')
        close()
        notice(t('记忆已保存', 'Memory saved'))
      },
      (message) => {
        fail(message)
        source.reload()
      },
    )
  }

  return (
    <Sheet title={t('记忆', 'Memory')} close={requestClose}>
      <View style={styles.pad}>
        <Txt kind="meta">{label}</Txt>
        {!online && (
          <Txt accessibilityLiveRegion="polite" kind="meta" style={{ color: c.warning }}>
            {t(
              '连接中断。草稿仅保留在当前窗口，重连后会核对电脑版本，请手动保存。',
              'Offline. Edits stay in this window. Review the computer version after reconnecting, then save.',
            )}
          </Txt>
        )}
        <Loading state={source} variant="code" inset={false} label={t('正在读取记忆…', 'Reading memory…')} />
        {latest && (
          <>
            {comparison?.state === 'conflict' && (
              <View
                style={{
                  gap: 8,
                  padding: 14,
                  backgroundColor: c.warningSoft,
                  borderRadius: corners.field,
                  borderCurve: 'continuous',
                  borderWidth: StyleSheet.hairlineWidth,
                  borderColor: c.warning,
                }}
              >
                <Txt accessibilityLiveRegion="polite" kind="label" style={{ color: c.warning }}>
                  {t('电脑上的记忆已更新', 'Memory changed on the computer')}
                </Txt>
                <Txt kind="meta">
                  {t(
                    '对照下面的版本编辑草稿，确认合并后再保存。',
                    'Compare the versions, edit your draft, then confirm and save.',
                  )}
                </Txt>
                <View style={{ backgroundColor: c.card, borderRadius: corners.inset, padding: 10 }}>
                  <Txt kind="mono" selectable>
                    {latest.content || t('空', 'Empty')}
                  </Txt>
                </View>
              </View>
            )}
            <Field
              label={dirty ? t('我的草稿 · MEMORY.md', 'My draft · MEMORY.md') : 'MEMORY.md'}
              multiline
              autoCorrect={false}
              autoCapitalize="none"
              style={[styles.mono, { minHeight: 160, maxHeight: 340, textAlignVertical: 'top' }]}
              value={draft?.text ?? latest.content}
              editable={canEdit}
              onChangeText={(text) => {
                fail('')
                edit(text === latest.content ? undefined : { base: draft?.base ?? latest, text })
              }}
            />
            {comparison?.state === 'conflict' ? (
              <>
                <Button
                  label={t('已核对，保留当前草稿', 'Reviewed, keep my draft')}
                  disabled={!canEdit || !verified}
                  onPress={() => {
                    if (draft) edit({ base: latest, text: draft.text })
                    fail('')
                  }}
                />
                <Button
                  variant="secondary"
                  label={t('采用电脑版本', 'Use computer version')}
                  onPress={() =>
                    discard(() => {
                      edit(undefined)
                      fail('')
                    })
                  }
                />
              </>
            ) : (
              <>
                {error && dirty ? <Txt style={{ color: c.danger }}>{error}</Txt> : null}
                {error && !dirty && verified ? (
                  <Txt kind="meta">{t('电脑内容已与草稿一致。', 'Computer and draft now match.')}</Txt>
                ) : null}
                {(canEdit || dirty || busy) && (
                  <Button
                    label={t('保存记忆', 'Save memory')}
                    disabled={!canEdit || !verified || !dirty}
                    onPress={save}
                    busy={busy}
                  />
                )}
              </>
            )}
            {online && !source.failure && (
              <Button
                variant="plain"
                icon={RefreshCw}
                label={t('重读电脑版本', 'Reload computer version')}
                disabled={busy || source.busy}
                onPress={source.reload}
              />
            )}
          </>
        )}
      </View>
    </Sheet>
  )
}
