import type { Upload } from '../core/types'

export type AttachmentSource = 'camera' | 'photos' | 'files' | 'clipboard'

export const ATTACHMENT_ENCODED_CAP = 16 * 1024 * 1024 - 8192
export const ATTACHMENT_FILE_READ_TIMEOUT_MS = 30_000
export const IOS_MODAL_DISMISS_FALLBACK_MS = 450
export const IOS_POST_DISMISS_SETTLE_MS = 32
export const NON_IOS_MODAL_DISMISS_MS = 60

export type PickedAsset = {
  name: string
  uri: string
  mimeType?: string
  size?: number | null
}

export type FileReaderIO = {
  inspect: (uri: string) => { exists: boolean; size: number }
  readBase64: (uri: string) => Promise<string>
  cleanupCacheFile: (uri: string) => void
}

export function encodedUploadsBytes(uploads: readonly Pick<Upload, 'name' | 'base64'>[]): number {
  return uploads.reduce((sum, item) => sum + item.base64.length + item.name.length * 4, 0)
}

export function normalizeFileUri(uri: string): string {
  return uri.replace(/^file:\/\/\/private\//, 'file:///')
}

export function isCacheUri(uri: string, cacheDirUri: string): boolean {
  const normalizedCache = normalizeFileUri(cacheDirUri).replace(/\/+$/, '') + '/'
  return normalizeFileUri(uri).startsWith(normalizedCache)
}

export function inferImageMimeFromUri(uri: string): string | undefined {
  const clean = uri.split('?')[0]?.split('#')[0]?.toLowerCase() ?? ''
  if (clean.endsWith('.png')) return 'image/png'
  if (clean.endsWith('.jpg') || clean.endsWith('.jpeg')) return 'image/jpeg'
  if (clean.endsWith('.gif')) return 'image/gif'
  if (clean.endsWith('.webp')) return 'image/webp'
  if (clean.endsWith('.heic')) return 'image/heic'
  if (clean.endsWith('.heif')) return 'image/heif'
  if (clean.endsWith('.bmp')) return 'image/bmp'
  if (clean.endsWith('.tif') || clean.endsWith('.tiff')) return 'image/tiff'
  if (clean.endsWith('.avif')) return 'image/avif'
  return undefined
}

export function extensionForImageMime(mimeType?: string): string {
  switch (mimeType?.trim().toLowerCase()) {
    case 'image/png':
      return 'png'
    case 'image/gif':
      return 'gif'
    case 'image/webp':
      return 'webp'
    case 'image/heic':
      return 'heic'
    case 'image/heif':
      return 'heif'
    case 'image/bmp':
      return 'bmp'
    case 'image/tiff':
      return 'tiff'
    case 'image/avif':
      return 'avif'
    default:
      return 'jpg'
  }
}

export function normalizePickedImage(
  asset: { fileName?: string | null; uri: string; mimeType?: string | null; fileSize?: number | null },
  index: number,
): PickedAsset {
  const mimeType = asset.mimeType?.trim() || inferImageMimeFromUri(asset.uri) || 'image/jpeg'
  const ext = extensionForImageMime(mimeType)
  const name = asset.fileName?.trim() || `image-${index + 1}.${ext}`
  return {
    name,
    uri: asset.uri,
    mimeType,
    size: asset.fileSize ?? undefined,
  }
}

export function extractBase64FromImageDataUrl(uri: string): string | null {
  const match = /^data:image\/[^;]+;base64,([\s\S]+)$/i.exec(uri.trim())
  if (!match) return null
  const clean = match[1]!.replace(/\s+/g, '')
  return clean.length > 0 ? clean : null
}

export function clipboardImageToUpload(
  dataUrl: string,
  options?: {
    existingEncodedBytes?: number
    capBytes?: number
    index?: number
  },
): Upload {
  const match = /^data:(image\/[a-z0-9.+-]+);base64,([\s\S]+)$/i.exec(dataUrl.trim())
  if (!match) throw new Error('NO_CLIPBOARD_IMAGE')
  const mimeType = match[1]!.toLowerCase()
  const base64 = match[2]!.replace(/\s+/g, '')
  if (!base64) throw new Error('NO_CLIPBOARD_IMAGE')
  const ext = extensionForImageMime(mimeType)
  const index = options?.index ?? 0
  const name = index > 0 ? `pasted-image-${index + 1}.${ext}` : `pasted-image.${ext}`
  const cap = options?.capBytes ?? ATTACHMENT_ENCODED_CAP
  const total = (options?.existingEncodedBytes ?? 0) + base64.length + name.length * 4
  if (total > cap) throw new Error('SIZE')
  return { name, mimeType, base64 }
}

export function normalizePickedDocument(
  asset: { name?: string | null; uri: string; mimeType?: string | null; size?: number | null },
  index: number,
): PickedAsset {
  return {
    name: asset.name?.trim() || `file-${index + 1}`,
    uri: asset.uri,
    mimeType: asset.mimeType?.trim() || 'application/octet-stream',
    size: asset.size ?? undefined,
  }
}

export async function withTimeout<T>(
  promise: Promise<T>,
  timeoutMs: number,
  code = 'TIMEOUT',
): Promise<T> {
  if (timeoutMs <= 0) return promise
  let timer: ReturnType<typeof setTimeout> | undefined
  try {
    return await Promise.race([
      promise,
      new Promise<never>((_, reject) => {
        timer = setTimeout(() => reject(new Error(code)), timeoutMs)
      }),
    ])
  } finally {
    if (timer !== undefined) clearTimeout(timer)
  }
}

export async function encodePickedFiles(
  picked: readonly PickedAsset[],
  io: FileReaderIO,
  options?: {
    existingEncodedBytes?: number
    capBytes?: number
    readTimeoutMs?: number
  },
): Promise<Upload[]> {
  const cap = options?.capBytes ?? ATTACHMENT_ENCODED_CAP
  const readTimeoutMs = options?.readTimeoutMs ?? ATTACHMENT_FILE_READ_TIMEOUT_MS
  const uploads: Upload[] = []
  let total = options?.existingEncodedBytes ?? 0
  try {
    for (const p of picked) {
      const info = io.inspect(p.uri)
      if (!info.exists) throw new Error('UNREADABLE')
      const byteSize = info.size > 0 ? info.size : p.size && p.size > 0 ? p.size : 0
      if (!byteSize) throw new Error('EMPTY')
      const estimatedEncoded = 4 * Math.ceil(byteSize / 3) + p.name.length * 4
      if (total + estimatedEncoded > cap) throw new Error('SIZE')
      const base64 = await withTimeout(io.readBase64(p.uri), readTimeoutMs, 'TIMEOUT')
      if (!base64) throw new Error('EMPTY')
      total += base64.length + p.name.length * 4
      if (total > cap) throw new Error('SIZE')
      uploads.push({
        name: p.name,
        mimeType: p.mimeType || 'application/octet-stream',
        base64,
      })
    }
    return uploads
  } finally {
    for (const p of picked) {
      try {
        io.cleanupCacheFile(p.uri)
      } catch {}
    }
  }
}

export type DismissWaitOptions = {
  isOpen: boolean
  platform: string
  beginHide: () => void
  onSettled?: () => void
  fallbackMs?: number
  settleMs?: number
}

export type DismissWaiter = {
  wait: (opts: DismissWaitOptions) => Promise<void>
  notifyDismissed: () => void
  cancel: () => void
}

/**
 * Coordinates React Native `<Modal>` dismissal before presenting a native iOS
 * `UIViewController` (PHPickerViewController / UIImagePickerController /
 * UIDocumentPickerViewController). On iOS UIKit, presenting a native picker while
 * `<Modal>` is still visible or mid-dismissal silently drops the presentation and
 * leaves Expo's picker Promise unresolved forever.
 */
export function createDismissWaiter(): DismissWaiter {
  let pending: {
    finish: (immediate?: boolean) => void
    abort: () => void
  } | null = null

  return {
    wait(opts) {
      pending?.abort()
      if (!opts.isOpen) return Promise.resolve()

      const isIos = opts.platform === 'ios'
      const fallbackMs = opts.fallbackMs ?? (isIos ? IOS_MODAL_DISMISS_FALLBACK_MS : NON_IOS_MODAL_DISMISS_MS)
      const settleMs = opts.settleMs ?? (isIos ? IOS_POST_DISMISS_SETTLE_MS : 0)

      return new Promise<void>((resolve) => {
        let dismissed = false
        let resolved = false
        let fallbackTimer: ReturnType<typeof setTimeout> | undefined
        let settleTimer: ReturnType<typeof setTimeout> | undefined

        const clear = () => {
          if (fallbackTimer !== undefined) {
            clearTimeout(fallbackTimer)
            fallbackTimer = undefined
          }
          if (settleTimer !== undefined) {
            clearTimeout(settleTimer)
            settleTimer = undefined
          }
        }

        const complete = () => {
          if (resolved) return
          resolved = true
          clear()
          if (pending?.abort === abort) pending = null
          resolve()
        }

        const finish = (immediate = false) => {
          if (dismissed) {
            if (immediate) complete()
            return
          }
          dismissed = true
          if (fallbackTimer !== undefined) {
            clearTimeout(fallbackTimer)
            fallbackTimer = undefined
          }
          opts.onSettled?.()
          if (immediate || settleMs <= 0) {
            complete()
            return
          }
          settleTimer = setTimeout(() => {
            settleTimer = undefined
            complete()
          }, settleMs)
        }

        const abort = () => finish(true)

        pending = { finish, abort }
        fallbackTimer = setTimeout(() => finish(false), fallbackMs)
        opts.beginHide()
      })
    },
    notifyDismissed() {
      pending?.finish(false)
    },
    cancel() {
      pending?.abort()
    },
  }
}

export function formatAttachmentError(
  error: unknown,
  source: AttachmentSource,
  t: (zh: string, en: string) => string,
  formatProblem: (e: unknown, t: (zh: string, en: string) => string) => string,
): string {
  const message = error instanceof Error ? error.message : typeof error === 'string' ? error : ''
  const code =
    typeof error === 'object' && error !== null && 'code' in error && typeof (error as { code?: unknown }).code === 'string'
      ? (error as { code: string }).code
      : ''

  if (message === 'SIZE') {
    return t(
      '附件编码后超过 16 MiB，请压缩或分批发送。',
      'Attachments exceed 16 MiB when encoded. Compress or send separately.',
    )
  }
  if (message === 'PERMISSION') {
    return source === 'camera'
      ? t('请允许 Kivio 访问相机权限后重试。', 'Allow Kivio to access the camera in Settings and try again.')
      : t('请允许 Kivio 访问相册权限后重试。', 'Allow Kivio to access your photos in Settings and try again.')
  }
  if (message === 'NO_CLIPBOARD_IMAGE') {
    return t('剪贴板中没有图片。', 'No image in clipboard.')
  }
  if (message === 'EMPTY') {
    return t('所选文件为空，无法添加。', 'Selected file is empty and cannot be attached.')
  }
  if (message === 'UNREADABLE') {
    return source === 'clipboard'
      ? t('无法读取剪贴板图片，请重新复制后重试。', 'Could not read the clipboard image. Copy it again and retry.')
      : t('无法读取所选文件，请重新选择。', 'Could not read the selected file. Please choose it again.')
  }
  if (message === 'TIMEOUT') {
    return t(
      '读取附件超时，如文件位于 iCloud 请等待下载完成后重试。',
      'Timed out reading the attachment. If it is in iCloud, wait for download and retry.',
    )
  }
  if (message === 'STALE') {
    return formatProblem(error, t)
  }
  if (
    code === 'ERR_DOCUMENT_PICKER_IN_PROGRESS' ||
    /different document picking in progress/i.test(message)
  ) {
    return t('文件选择器正忙，请稍后重试。', 'File picker is busy. Please try again in a moment.')
  }
  return t('无法添加附件，请检查权限或重试。', 'Unable to attach files. Check permissions and try again.')
}
