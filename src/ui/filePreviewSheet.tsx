import { useEffect, useMemo, useState } from 'react'
import { ScrollView, StyleSheet, View } from 'react-native'
import * as Clipboard from 'expo-clipboard'
import { Check, Code, Copy, Eye, FileCode, FileText, Folder, FolderOpen } from 'lucide-react-native'
import { OfflineProjectFile } from './OfflineProjectFile'
import { mobile, type Host } from '../core'
import { continueFile, filePage, workspaceAccess, type Page } from '../development/diff'
import { relativePathInRoot, type FileLink } from './markdown'
import { Reply, ReplyFileHandlerContext } from './reply'
import { decodeDataUrlText, isTextDataUrl } from './richMediaUtils'
import { Button, Empty, IconButton, Sheet, SurfaceCard, Txt, styles, useKit } from './kit'
import { Loading, join, useAction, useLoad } from './flow'

function isMarkdownFile(path: string) {
  return /\.(?:md|markdown|mdx)$/i.test(path)
}

function formatBytes(bytes: number) {
  if (!Number.isFinite(bytes) || bytes < 1024) return `${Math.max(0, Math.round(bytes || 0))} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(bytes < 10 * 1024 ? 1 : 0)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

export function FilePreviewSheet({
  host,
  conversationId,
  initialLink,
  onClose,
  onOpenInTools,
}: {
  host: Host
  conversationId: string
  initialLink: FileLink
  onClose: () => void
  onOpenInTools?: (target: { filePath?: string; folderPath?: string }) => void
}) {
  const { c, t, feedback, notice } = useKit()
  const [link, setLink] = useState<FileLink>(initialLink)
  const [rawMode, setRawMode] = useState(false)
  const [copiedPath, setCopiedPath] = useState(false)
  const [copiedBody, setCopiedBody] = useState(false)
  const [paged, setPaged] = useState<{ source: Page; pages: Page[] }>()
  const { busy: loadingMore, run: runMore } = useAction()

  useEffect(() => {
    setLink(initialLink)
    setRawMode(false)
    setPaged(undefined)
  }, [initialLink])

  useEffect(() => {
    if (!copiedPath) return
    const timer = setTimeout(() => setCopiedPath(false), 1500)
    return () => clearTimeout(timer)
  }, [copiedPath])

  useEffect(() => {
    if (!copiedBody) return
    const timer = setTimeout(() => setCopiedBody(false), 1500)
    return () => clearTimeout(timer)
  }, [copiedBody])

  const online = host.status === 'online'
  const ws = useLoad(
    () => workspaceAccess(mobile.development, host.key, conversationId),
    [host.key, conversationId],
    online,
  )
  const root = ws.data?.workdir
  const canPage = ws.data?.cap?.filePages === true
  const relPath = useMemo(() => (root ? relativePathInRoot(link.path, root) : undefined), [root, link.path])
  const readableWorkspaceFile = Boolean(online && root && relPath && !link.isDir)
  const fallbackAttachment = Boolean(
    online &&
      !ws.busy &&
      !readableWorkspaceFile &&
      !link.isDir &&
      !link.path.startsWith('memory://') &&
      !!mobile.readAttachment,
  )
  const readableFile = readableWorkspaceFile || fallbackAttachment

  const tryReadAttachment = async (): Promise<Page | undefined> => {
    if (!mobile.readAttachment || link.isDir || link.path.startsWith('memory://')) return undefined
    const isLocalPath = link.path.includes('/') || link.path.includes('\\')
    const res = await mobile.readAttachment(host.key, {
      conversationId: isLocalPath ? undefined : conversationId,
      path: link.path,
    })
    if (!isTextDataUrl(res.data, link.displayName)) {
      return { text: '', next: 0, size: 0, binary: true, version: undefined } satisfies Page
    }
    const decoded = decodeDataUrlText(res.data)
    if (decoded === undefined) return undefined
    return { text: decoded, next: decoded.length, size: decoded.length, binary: false, version: undefined } satisfies Page
  }

  const doc = useLoad(
    async () => {
      if (readableWorkspaceFile && root && relPath) {
        try {
          const raw = await mobile.development(
            host.key,
            canPage ? 'dock_fs_page' : 'dock_fs_read',
            canPage
              ? { workdir: root, path: relPath, offset: 0, conversationId }
              : { workdir: root, path: relPath, conversationId },
          )
          return filePage(raw, canPage, 0)
        } catch (workspaceErr) {
          // Bot homes live under `app_data_dir` (`com.zmair.kivio/bots/<slug>`), which `dock_fs_*`
          // blocks with 403 DENIED; fall back to `chat_read_attachment` for permitted bot/chat assets.
          try {
            const viaAttachment = await tryReadAttachment()
            if (viaAttachment) return viaAttachment
          } catch {
            // Preserve the workspace error when fallback also rejects.
          }
          throw workspaceErr
        }
      }
      if (fallbackAttachment) {
        try {
          return await tryReadAttachment()
        } catch {
          return undefined
        }
      }
      return undefined
    },
    [host.key, conversationId, root, relPath, canPage, readableWorkspaceFile, fallbackAttachment, link.path, link.displayName],
    readableFile,
  )

  const sections = useMemo(
    () => (doc.data ? (paged?.source === doc.data ? paged.pages : [doc.data]) : []),
    [doc.data, paged],
  )
  const first = sections[0]
  const last = sections.at(-1)
  const fullText = useMemo(() => sections.map((s) => s.text).join(''), [sections])
  const markdown = !link.isDir && isMarkdownFile(link.path)
  const showRenderedMd = markdown && !rawMode && !link.line
  const lineRange = link.line
    ? link.endLine && link.endLine !== link.line
      ? `L${link.line}-${link.endLine}`
      : `L${link.line}`
    : undefined

  const copyPath = () => {
    Clipboard.setStringAsync(link.path)
      .then(() => {
        setCopiedPath(true)
        feedback('confirm')
        notice(t('已复制路径', 'Path copied'))
      })
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }

  const copyBody = () => {
    if (!fullText) return
    Clipboard.setStringAsync(fullText)
      .then(() => {
        setCopiedBody(true)
        feedback('confirm')
        notice(t('已复制内容', 'Content copied'))
      })
      .catch(() => notice(t('复制失败', 'Could not copy')))
  }

  const loadMore = () => {
    if (!root || !relPath || !doc.data || !last) return
    runMore(async () => {
      const next = await continueFile(sections, async (offset) => {
        const raw = await mobile.development(host.key, 'dock_fs_page', {
          workdir: root,
          path: relPath,
          offset,
          conversationId,
        })
        return filePage(raw, true, offset)
      })
      setPaged({ source: doc.data!, pages: next })
    })
  }

  const lines = useMemo(() => (showRenderedMd ? [] : fullText.split('\n')), [fullText, showRenderedMd])
  const hiStart = link.line ?? 0
  const hiEnd = link.endLine ?? hiStart

  return (
    <Sheet title={join(link.displayName, lineRange)} close={onClose}>
      <View style={{ paddingHorizontal: 20, paddingTop: 12, paddingBottom: 16, gap: 12 }}>
        <SurfaceCard style={{ padding: 12, gap: 8 }}>
          <View style={[styles.row, { gap: 8, alignItems: 'flex-start' }]}>
            {link.isDir ? (
              <Folder size={17} color={c.accent} strokeWidth={1.75} style={{ marginTop: 2 }} />
            ) : markdown ? (
              <FileText size={17} color={c.accent} strokeWidth={1.75} style={{ marginTop: 2 }} />
            ) : (
              <FileCode size={17} color={c.accent} strokeWidth={1.75} style={{ marginTop: 2 }} />
            )}
            <View style={{ flex: 1, gap: 2 }}>
              <Txt kind="mono" selectable style={{ fontSize: 12, lineHeight: 17, color: c.secondary }}>
                {link.path}
              </Txt>
              <Txt kind="meta">
                {join(
                  host.label,
                  last
                    ? last.next < last.size
                      ? `${formatBytes(last.next)} / ${formatBytes(last.size)}`
                      : formatBytes(last.size)
                    : undefined,
                )}
              </Txt>
            </View>
            <IconButton
              icon={copiedPath ? Check : Copy}
              size={16}
              color={copiedPath ? c.success : c.muted}
              label={t('复制路径', 'Copy path')}
              onPress={copyPath}
            />
          </View>

          <View style={[styles.wrap, { gap: 8 }]}>
            {markdown && !!fullText && !last?.binary && (
              <Button
                variant="secondary"
                icon={rawMode ? Eye : Code}
                label={rawMode ? t('渲染预览', 'Preview') : t('查看源码', 'Raw')}
                onPress={() => {
                  feedback('select')
                  setRawMode((v) => !v)
                }}
              />
            )}
            {!!fullText && !last?.binary && (
              <Button
                variant="secondary"
                icon={copiedBody ? Check : Copy}
                label={copiedBody ? t('已复制', 'Copied') : t('复制内容', 'Copy text')}
                onPress={copyBody}
              />
            )}
            {online&&host.full&&root&&relPath&&canPage&&readableWorkspaceFile&&last&&!last.binary&&<OfflineProjectFile host={host} project={{workdir:root,path:relPath,conversationId}}/>}
            {onOpenInTools && online && root && (
              <Button
                variant="secondary"
                icon={FolderOpen}
                label={
                  relPath !== undefined
                    ? link.isDir
                      ? t('打开目录', 'Open folder')
                      : t('在项目文件中查看', 'Open in Files')
                    : t('浏览工作区', 'Browse workspace')
                }
                onPress={() => {
                  onClose()
                  if (relPath !== undefined) {
                    onOpenInTools(link.isDir ? { folderPath: relPath } : { filePath: relPath })
                  } else {
                    onOpenInTools({})
                  }
                }}
              />
            )}
          </View>
        </SurfaceCard>

        {!online && (
          <Empty
            icon={FileText}
            title={t('电脑离线', 'Computer offline')}
            body={t(
              '恢复连接后可直接读取文件内容，目前你可以先复制上方路径。',
              'Reconnect to read this file from your computer, or copy its path above.',
            )}
          />
        )}

        {online && ws.busy && !root && (
          <Loading state={ws} variant="inline" inset={false} label={t('正在核验工作区…', 'Verifying workspace…')} />
        )}

        {online && !ws.busy && !doc.busy && !first && (!root || relPath === undefined) && (
          <Empty
            icon={link.isDir ? Folder : FileText}
            title={
              link.isDir
                ? t('电脑上的文件夹', 'Folder on computer')
                : t('位于当前工作区外', 'Outside current workspace')
            }
            body={t(
              '为保护安全，远程仅直接读取当前对话工作区或对话产物内的文件。你可以复制路径在电脑上打开。',
              'Remote reading is scoped to the active conversation workspace and artifacts. Copy the path to open it on your computer.',
            )}
          />
        )}

        {online && root && relPath !== undefined && link.isDir && (
          <Empty
            icon={Folder}
            title={t('工作区目录', 'Workspace folder')}
            body={t('点击上方「打开目录」即可浏览其中的全部文件。', 'Tap Open folder above to browse its files.')}
          />
        )}

        {readableFile && doc.busy && !first && (
          <Loading state={doc} variant="code" inset={false} label={t('正在读取文件…', 'Reading file…')} />
        )}

        {readableFile && !!doc.failure && !first && (
          <Empty
            icon={FileCode}
            title={t('无法读取此文件', 'Could not read file')}
            body={doc.failure}
          >
            <Button variant="secondary" label={t('重试', 'Retry')} onPress={doc.reload} />
          </Empty>
        )}

        {readableFile && first && last && (
          <>
            {!first.size ? (
              <Empty icon={FileText} title={t('空文件', 'Empty file')} />
            ) : last.binary ? (
              <Empty
                icon={FileCode}
                title={t('二进制文件，暂不支持文本预览', 'Binary file cannot be previewed as text')}
                body={formatBytes(first.size)}
              />
            ) : showRenderedMd ? (
              <View style={{ paddingTop: 4 }}>
                <ReplyFileHandlerContext.Provider
                  value={(nextLink) => {
                    setLink(nextLink)
                    setRawMode(false)
                    setPaged(undefined)
                  }}
                >
                  <Reply body={fullText} />
                </ReplyFileHandlerContext.Provider>
              </View>
            ) : (
              <SurfaceCard style={{ overflow: 'hidden' }}>
                <ScrollView
                  horizontal
                  nestedScrollEnabled
                  directionalLockEnabled
                  contentContainerStyle={{ paddingVertical: 10, minWidth: '100%' }}
                >
                  <View style={{ flex: 1 }}>
                    {lines.map((lineText, idx) => {
                      const num = idx + 1
                      const highlighted = hiStart > 0 && num >= hiStart && num <= hiEnd
                      return (
                        <View
                          key={num}
                          style={[
                            styles.row,
                            {
                              alignItems: 'flex-start',
                              paddingHorizontal: 12,
                              paddingVertical: 1,
                              backgroundColor: highlighted ? c.soft : undefined,
                            },
                          ]}
                        >
                          <Txt
                            kind="mono"
                            style={{
                              width: 38,
                              fontSize: 11.5,
                              color: highlighted ? c.accent : c.muted,
                              textAlign: 'right',
                              marginEnd: 10,
                              fontVariant: ['tabular-nums'],
                            }}
                          >
                            {num}
                          </Txt>
                          <Txt kind="mono" selectable style={{ fontSize: 12.5, lineHeight: 19, color: c.text }}>
                            {lineText || ' '}
                          </Txt>
                        </View>
                      )
                    })}
                  </View>
                </ScrollView>
              </SurfaceCard>
            )}

            {canPage && !last.binary && last.next < last.size && (
              <Button
                variant="secondary"
                busy={loadingMore}
                label={t('继续读取更多内容', 'Read more')}
                onPress={loadMore}
              />
            )}
          </>
        )}
      </View>
    </Sheet>
  )
}
