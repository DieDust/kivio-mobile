import { useRef, useState, useSyncExternalStore } from 'react'
import { View } from 'react-native'
import { Check, CloudDownload, GitCompare, RefreshCw } from 'lucide-react-native'
import { library, type Host } from '../core'
import { libraryDevice, projectFileKey, type ProjectFile } from '../core/libraryRemote'
import { recordOf } from '../core/librarySync'
import { Button, IconButton, useKit } from './kit'
import { useLibrary } from './libraryBrowser'

// Project tools and the attachment preview share one offline-file action.
// The identity is relative to the same verified computer and workspace.
export function OfflineProjectFile({ host, project }: { host: Host; project: ProjectFile }) {
  const { notice, t, feedback } = useKit()
  const device = libraryDevice(host)
  const key = projectFileKey(project)
  const shelf = useSyncExternalStore(library.subscribe, () => library.find(device))
  const transferring = useSyncExternalStore(library.subscribe, () => !!library.snapshot().working[device])
  const saved = shelf && recordOf(shelf, key)
  const [busy, save] = useState(false)
  const lock = useRef(false)
  const resources = useLibrary()
  async function keep() {
    if (lock.current) return
    if (transferring) return notice(t('这台电脑正在同步', 'Sync in progress'))
    lock.current = true
    save(true)
    try {
      const result = await library.sync(host, { project })
      if (result.cancelled || result.issues.length) throw Error()
      const book = library.find(device)
      if (!book || !recordOf(book, key)) throw Error()
      feedback('confirm')
      if (recordOf(book, key)?.pending) resources.showItem(device, key)
      else
        notice(
          result.added || result.changed
            ? t('已保存到本机资料', 'Saved on this device')
            : t('已是最新', 'Up to date'),
        )
    } catch {
      notice(t('未保存，请检查连接和文件权限。', 'Check the connection and file access.'))
    } finally {
      lock.current = false
      save(false)
    }
  }
  return (
    <>
      <View style={{ flexDirection: 'row', gap: 4, alignItems: 'center' }}>
        <Button
          variant="plain"
          icon={saved?.pending ? GitCompare : saved ? Check : CloudDownload}
          label={
            saved?.pending
              ? t('对比新版', 'Review changes')
              : saved
                ? t('查看本机副本', 'Open local copy')
                : t('保存到本机资料', 'Save offline')
          }
          busy={busy}
          disabled={busy}
          onPress={() => (saved ? resources.showItem(device, key) : void keep())}
        />
        {saved && !busy && (
          <IconButton
            icon={RefreshCw}
            label={t('检查文件更新', 'Check for updates')}
            onPress={() => void keep()}
          />
        )}
      </View>
      {resources.panel}
    </>
  )
}
