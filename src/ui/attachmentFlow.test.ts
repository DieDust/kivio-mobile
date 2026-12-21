import assert from 'node:assert/strict'
import test from 'node:test'
import {
  ATTACHMENT_ENCODED_CAP,
  clipboardImageToUpload,
  createDismissWaiter,
  encodePickedFiles,
  encodedUploadsBytes,
  extensionForImageMime,
  extractBase64FromImageDataUrl,
  formatAttachmentError,
  inferImageMimeFromUri,
  isCacheUri,
  normalizePickedDocument,
  normalizePickedImage,
  withTimeout,
  type FileReaderIO,
} from './attachmentFlow'

const zhT = (zh: string, _en: string) => zh
const enT = (_zh: string, en: string) => en
const stubProblem = (e: unknown, t: (zh: string, en: string) => string) =>
  `PROBLEM:${e instanceof Error ? e.message : String(e)}:${t('zh', 'en')}`

test('iOS modal dismissal waiter waits for native onDismiss plus settle window before resolving', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const waiter = createDismissWaiter()
  const events: string[] = []
  let resolved = false

  const promise = waiter
    .wait({
      isOpen: true,
      platform: 'ios',
      beginHide: () => events.push('hide'),
      onSettled: () => events.push('unmount'),
      fallbackMs: 450,
      settleMs: 32,
    })
    .then(() => {
      resolved = true
      events.push('present-picker')
    })

  assert.deepEqual(events, ['hide'])
  // Must stay pending while UIKit is still dismissing `<Modal>`.
  t.mock.timers.tick(100)
  await Promise.resolve()
  assert.equal(resolved, false)
  assert.deepEqual(events, ['hide'])

  // Native UIKit dismissal completion triggers `onDismiss`.
  waiter.notifyDismissed()
  assert.deepEqual(events, ['hide', 'unmount'])
  // Still holds for the brief UIKit runloop settle window.
  t.mock.timers.tick(20)
  await Promise.resolve()
  assert.equal(resolved, false)

  t.mock.timers.tick(20)
  await promise
  assert.equal(resolved, true)
  assert.deepEqual(events, ['hide', 'unmount', 'present-picker'])
})

test('iOS modal dismissal waiter falls back safely if onDismiss never fires', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const waiter = createDismissWaiter()
  let settledCount = 0
  let resolved = false

  const promise = waiter
    .wait({
      isOpen: true,
      platform: 'ios',
      beginHide: () => {},
      onSettled: () => {
        settledCount++
      },
      fallbackMs: 450,
      settleMs: 32,
    })
    .then(() => {
      resolved = true
    })

  t.mock.timers.tick(449)
  await Promise.resolve()
  assert.equal(resolved, false)
  assert.equal(settledCount, 0)

  t.mock.timers.tick(1)
  assert.equal(settledCount, 1)
  t.mock.timers.tick(32)
  await promise
  assert.equal(resolved, true)

  // Late duplicate onDismiss must be a no-op.
  waiter.notifyDismissed()
  assert.equal(settledCount, 1)
})

test('Android modal dismissal waiter resolves via short fallback without waiting for iOS onDismiss', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const waiter = createDismissWaiter()
  let settled = false
  let resolved = false

  const promise = waiter
    .wait({
      isOpen: true,
      platform: 'android',
      beginHide: () => {},
      onSettled: () => {
        settled = true
      },
    })
    .then(() => {
      resolved = true
    })

  t.mock.timers.tick(60)
  await promise
  assert.equal(settled, true)
  assert.equal(resolved, true)
})

test('modal dismissal waiter resolves immediately when sheet is closed or canceled mid-settle', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const waiter = createDismissWaiter()
  let hid = false
  await waiter.wait({
    isOpen: false,
    platform: 'ios',
    beginHide: () => {
      hid = true
    },
  })
  assert.equal(hid, false)

  // Cancel during settle timer must immediately wake the pending awaiter.
  let resolved = false
  const pending = waiter
    .wait({
      isOpen: true,
      platform: 'ios',
      beginHide: () => {},
      fallbackMs: 450,
      settleMs: 32,
    })
    .then(() => {
      resolved = true
    })
  waiter.notifyDismissed()
  assert.equal(resolved, false)
  waiter.cancel()
  await pending
  assert.equal(resolved, true)
})

test('encodePickedFiles validates existence, empty files, cumulative size cap, timeout, and always cleans cache', async (t) => {
  const cleaned: string[] = []
  const readCalls: string[] = []
  const makeIo = (overrides: Partial<FileReaderIO> = {}): FileReaderIO => ({
    inspect: () => ({ exists: true, size: 12 }),
    readBase64: async (uri) => {
      readCalls.push(uri)
      return 'YWJjZGVmZ2hpamts'
    },
    cleanupCacheFile: (uri) => {
      cleaned.push(uri)
    },
    ...overrides,
  })

  // Happy path
  const uploads = await encodePickedFiles(
    [
      { name: 'photo.jpg', uri: 'file:///cache/ImagePicker/1.jpg', mimeType: 'image/jpeg' },
      { name: 'notes.pdf', uri: 'file:///cache/DocumentPicker/2.pdf', mimeType: 'application/pdf' },
    ],
    makeIo(),
  )
  assert.equal(uploads.length, 2)
  assert.deepEqual(cleaned, ['file:///cache/ImagePicker/1.jpg', 'file:///cache/DocumentPicker/2.pdf'])
  assert.equal(encodedUploadsBytes(uploads), uploads[0].base64.length + 9 * 4 + uploads[1].base64.length + 9 * 4)

  // Cumulative cap check fails fast BEFORE reading base64
  cleaned.length = 0
  readCalls.length = 0
  await assert.rejects(
    encodePickedFiles(
      [{ name: 'big.jpg', uri: 'file:///cache/big.jpg', mimeType: 'image/jpeg' }],
      makeIo({ inspect: () => ({ exists: true, size: 1000 }) }),
      { existingEncodedBytes: ATTACHMENT_ENCODED_CAP - 500 },
    ),
    /SIZE/,
  )
  assert.equal(readCalls.length, 0)
  assert.deepEqual(cleaned, ['file:///cache/big.jpg'])

  // Missing file throws UNREADABLE and still runs cleanup
  cleaned.length = 0
  await assert.rejects(
    encodePickedFiles(
      [{ name: 'gone.jpg', uri: 'file:///cache/gone.jpg', mimeType: 'image/jpeg' }],
      makeIo({ inspect: () => ({ exists: false, size: 0 }) }),
    ),
    /UNREADABLE/,
  )
  assert.deepEqual(cleaned, ['file:///cache/gone.jpg'])

  // Zero-byte file throws EMPTY
  cleaned.length = 0
  await assert.rejects(
    encodePickedFiles(
      [{ name: 'empty.txt', uri: 'file:///cache/empty.txt', mimeType: 'text/plain' }],
      makeIo({ inspect: () => ({ exists: true, size: 0 }) }),
    ),
    /EMPTY/,
  )
  assert.deepEqual(cleaned, ['file:///cache/empty.txt'])

  // Stalled base64 read rejects with TIMEOUT and cleans up cache
  t.mock.timers.enable({ apis: ['setTimeout'] })
  cleaned.length = 0
  const stalled = encodePickedFiles(
    [{ name: 'icloud.heic', uri: 'file:///cache/icloud.heic', mimeType: 'image/heic' }],
    makeIo({ readBase64: () => new Promise<string>(() => {}) }),
    { readTimeoutMs: 500 },
  )
  t.mock.timers.tick(500)
  await assert.rejects(stalled, /TIMEOUT/)
  assert.deepEqual(cleaned, ['file:///cache/icloud.heic'])
})

test('withTimeout resolves normally when work finishes before deadline', async () => {
  const result = await withTimeout(Promise.resolve('ok'), 1000)
  assert.equal(result, 'ok')
})

test('cache URI check normalizes iOS /private/var symlinks and image/document normalization preserves extensions', () => {
  assert.equal(
    isCacheUri('file:///private/var/mobile/Caches/ImagePicker/a.jpg', 'file:///var/mobile/Caches'),
    true,
  )
  assert.equal(
    isCacheUri('file:///var/mobile/Documents/a.jpg', 'file:///var/mobile/Caches/'),
    false,
  )

  assert.equal(inferImageMimeFromUri('file:///cache/shot.PNG?v=1'), 'image/png')
  assert.equal(inferImageMimeFromUri('file:///cache/pic.heic'), 'image/heic')
  assert.equal(extensionForImageMime('image/png'), 'png')
  assert.equal(extensionForImageMime('image/heic'), 'heic')
  assert.equal(extensionForImageMime('image/jpeg'), 'jpg')

  assert.deepEqual(
    normalizePickedImage({ uri: 'file:///cache/img.png', mimeType: 'image/png', fileName: null }, 0),
    { name: 'image-1.png', uri: 'file:///cache/img.png', mimeType: 'image/png', size: undefined },
  )
  assert.deepEqual(
    normalizePickedImage({ uri: 'file:///cache/photo.heic', fileName: 'IMG_001.HEIC', fileSize: 42 }, 1),
    { name: 'IMG_001.HEIC', uri: 'file:///cache/photo.heic', mimeType: 'image/heic', size: 42 },
  )
  assert.deepEqual(
    normalizePickedDocument({ uri: 'file:///cache/doc', name: '', mimeType: null, size: 99 }, 2),
    { name: 'file-3', uri: 'file:///cache/doc', mimeType: 'application/octet-stream', size: 99 },
  )
})

test('formatAttachmentError provides actionable messages for every failure mode', () => {
  assert.match(formatAttachmentError(new Error('SIZE'), 'photos', zhT, stubProblem), /16 MiB/)
  assert.match(formatAttachmentError(new Error('PERMISSION'), 'camera', zhT, stubProblem), /相机/)
  assert.match(formatAttachmentError(new Error('PERMISSION'), 'photos', enT, stubProblem), /photos/i)
  assert.match(formatAttachmentError(new Error('EMPTY'), 'files', zhT, stubProblem), /空/)
  assert.match(formatAttachmentError(new Error('UNREADABLE'), 'files', enT, stubProblem), /Could not read/i)
  assert.match(formatAttachmentError(new Error('TIMEOUT'), 'photos', zhT, stubProblem), /iCloud|超时/)
  assert.equal(formatAttachmentError(new Error('STALE'), 'photos', zhT, stubProblem), 'PROBLEM:STALE:zh')
  assert.match(
    formatAttachmentError(
      Object.assign(new Error('Different document picking in progress'), {
        code: 'ERR_DOCUMENT_PICKER_IN_PROGRESS',
      }),
      'files',
      enT,
      stubProblem,
    ),
    /busy/i,
  )
  assert.match(formatAttachmentError(new Error('NO_CLIPBOARD_IMAGE'), 'clipboard', zhT, stubProblem), /剪贴板/)
  assert.match(formatAttachmentError(new Error('NO_CLIPBOARD_IMAGE'), 'clipboard', enT, stubProblem), /No image in clipboard/i)
  assert.match(formatAttachmentError(new Error('UNREADABLE'), 'clipboard', zhT, stubProblem), /剪贴板图片/)
})

test('clipboardImageToUpload and extractBase64FromImageDataUrl strip newlines and enforce size cap', () => {
  const raw = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+X2dIAAAAASUVORK5CYII='
  const withNewlines = `data:image/png;base64,${raw.slice(0, 20)}\n${raw.slice(20)}\r\n`
  assert.equal(extractBase64FromImageDataUrl(withNewlines), raw)
  assert.equal(extractBase64FromImageDataUrl('https://example.com/a.png'), null)

  const upload = clipboardImageToUpload(withNewlines)
  assert.deepEqual(upload, {
    name: 'pasted-image.png',
    mimeType: 'image/png',
    base64: raw,
  })
  assert.equal(clipboardImageToUpload('data:image/jpeg;base64,/9j/4AAQ', { index: 2 }).name, 'pasted-image-3.jpg')
  assert.throws(() => clipboardImageToUpload('not-a-data-url'), /NO_CLIPBOARD_IMAGE/)
  assert.throws(
    () => clipboardImageToUpload(withNewlines, { existingEncodedBytes: ATTACHMENT_ENCODED_CAP - 10 }),
    /SIZE/,
  )
})
