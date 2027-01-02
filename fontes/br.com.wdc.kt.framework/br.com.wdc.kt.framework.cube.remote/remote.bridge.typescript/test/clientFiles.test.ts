/** The files the user chose, sent in pieces when the host asks, and the addresses of the files the host offers. */
import { afterEach, expect, test } from 'vitest'

import { ClientFiles, FILE_PIECE, type FileProgress } from '../src/ClientFiles'
import { ScopeCoordinator } from '../src/ScopeCoordinator'
import { binaryFrame } from './remoteHost'

const bytes = (length: number) => new File([new Uint8Array(length).map((_, i) => i % 251)], 'big.bin')

test('a file larger than a piece goes in pieces, the last one says so, and the progress tells each', async () => {
  const files = new ClientFiles()
  const [chosen] = files.choose([bytes(2 * FILE_PIECE + 10)])
  const progress: FileProgress[] = []
  files.onProgress((p) => progress.push(p))
  const sent: ArrayBuffer[] = []

  await files.answer([{ request: 7, id: chosen.id, limit: 10 * FILE_PIECE }], (frame) => (sent.push(frame), true))

  const frames = sent.map(binaryFrame)
  expect(frames.map((f) => f.header)).toEqual([
    { request: 7, last: false },
    { request: 7, last: false },
    { request: 7, last: true },
  ])
  const total = frames.reduce((n, f) => n + Buffer.from(f.base64 ?? '', 'base64').length, 0)
  expect(total).toBe(2 * FILE_PIECE + 10)
  expect(progress.map((p) => [p.sent, p.done])).toEqual([
    [FILE_PIECE, false],
    [2 * FILE_PIECE, false],
    [2 * FILE_PIECE + 10, true],
  ])
})

test('once the connection is gone, the rest of a file and the files after it are not sent', async () => {
  const files = new ClientFiles()
  const [first, second] = files.choose([bytes(2 * FILE_PIECE), bytes(10)])
  let room = 1
  const sent: ArrayBuffer[] = []

  await files.answer(
    [
      { request: 1, id: first.id, limit: 10 * FILE_PIECE },
      { request: 2, id: second.id, limit: 100 },
    ],
    (frame) => (room-- > 0 ? (sent.push(frame), true) : false),
  )

  expect(sent.map((frame) => binaryFrame(frame).header)).toEqual([{ request: 1, last: false }])
  // not sent whole, so still kept: the host asks again on the next connection
  const again: ArrayBuffer[] = []
  await files.answer([{ request: 3, id: first.id, limit: 10 * FILE_PIECE }], (frame) => (again.push(frame), true))
  expect(again.map((frame) => binaryFrame(frame).header).at(-1)).toEqual({ request: 3, last: true })
})

test('an empty file goes as one last piece with no bytes', async () => {
  const files = new ClientFiles()
  const [empty] = files.choose([new File([], 'empty.txt')])
  const sent: ArrayBuffer[] = []
  await files.answer([{ request: 1, id: empty.id, limit: 8 }], (frame) => (sent.push(frame), true))
  expect(sent.map(binaryFrame)).toEqual([{ header: { request: 1, last: true } }])
})

const realDocument = globalThis.document
afterEach(() => {
  globalThis.document = realDocument
})

test("a download's address is the session's dispatcher address and its own, and it is saved once", () => {
  const page = new ScopeCoordinator('~cf:')
  page.baseWebSocketUrl = 'wss://shop.example/app'
  Object.defineProperty(page, 'id', { value: 'abc.sig1', configurable: true })
  const download = { name: 'receipt.pdf', type: 'application/pdf', url: 'download/3?exp=9&sig=x' }

  expect(page.downloadUrl(download)).toBe('https://shop.example/app/dispatcher/abc/download/3?exp=9&sig=x')
  expect(page.downloadUrl({ name: 'a', type: '' })).toBeNull()
  expect(page.downloadUrl(null)).toBeNull()

  const clicked: { href: string; download: string; target: string }[] = []
  globalThis.document = {
    ...realDocument,
    body: { appendChild() {} },
    createElement: () => {
      const link = {
        href: '',
        download: '',
        target: '',
        rel: '',
        style: {},
        remove() {},
        click: () => clicked.push(link),
      }
      return link
    },
  } as unknown as Document
  page.saveDownload(download)
  page.saveDownload(download)
  page.saveDownload({ ...download, url: 'download/4?exp=9&sig=y', inline: true })

  expect(clicked).toEqual([
    expect.objectContaining({
      href: 'https://shop.example/app/dispatcher/abc/download/3?exp=9&sig=x',
      download: 'receipt.pdf',
    }),
    expect.objectContaining({
      href: 'https://shop.example/app/dispatcher/abc/download/4?exp=9&sig=y',
      target: '_blank',
      download: '',
    }),
  ])
})
