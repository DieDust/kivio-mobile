import { Directory, File, FileMode, Paths } from 'expo-file-system'
import { toByteArray } from 'base64-js'
import { library } from '../core'
import type { Snapshot } from '../core/librarySync'

function filename(item: Snapshot) {
  const value =
    item.name
      .replace(/[\\/<>:?"*|\u0000-\u001f]/g, '_')
      .replace(/^[. ]+|[. ]+$/g, '')
      .slice(0, 98) || 'Kivio'
  return item.kind === 'media' || item.kind === 'source' ? value : value + '.txt'
}
async function writeTo(file: File, item: Snapshot) {
  const handle = file.open(FileMode.WriteOnly)
  try {
    for await (const part of library.pages(item)) {
      await handle.writeBytes(
        item.kind === 'media' || item.kind === 'source' ? toByteArray(part) : new TextEncoder().encode(part),
      )
    }
  } finally {
    handle.close()
  }
}
export async function exportLocalFile(item: Snapshot) {
  const directory = await Directory.pickDirectoryAsync()
  // Never replace an existing file chosen by the user. An SAF provider may rename it too.
  const name = filename(item)
  const dot = name.lastIndexOf('.')
  const suffix = '-' + Date.now().toString(36)
  const target = dot < 1 ? name + suffix : name.slice(0, dot) + suffix + name.slice(dot)
  const mime =
    item.kind === 'media' || item.kind === 'source' ? (item.mime ?? 'application/octet-stream') : 'text/plain'
  const file = directory.createFile(target, mime)
  try {
    await writeTo(file, item)
  } catch (e) {
    try {
      file.delete()
    } catch {}
    throw e
  }
}
export async function previewLocalFile(item: Snapshot) {
  // Never dispatch executable files or arbitrary intents from synchronized content.
  const name = filename(item)
  if (!/\.(pdf|png|jpe?g|webp|mp4|mov|m4a|mp3|gif|wav|txt|md|docx|pptx|xlsx)$/i.test(name))
    throw Error('PREVIEW')
  const dir = new Directory(Paths.cache, 'library-preview')
  if (!dir.exists) dir.create({ idempotent: true })
  const file = new File(dir, item.blob + '-' + name)
  if (!file.exists || file.size !== item.size) {
    if (file.exists) file.delete()
    file.create()
    try {
      await writeTo(file, item)
      if (file.size !== item.size) throw Error('SIZE')
      if (
        item.kind === 'source' &&
        item.hash &&
        /^[0-9a-f]{64}$/i.test(item.hash) &&
        (await file.digest('SHA-256')).toLowerCase() !== item.hash.toLowerCase()
      )
        throw Error('STALE')
    } catch (e) {
      if (file.exists) file.delete()
      throw e
    }
  }
  await file.preview()
}
