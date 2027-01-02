/** A file the user chose, as an event tells the host about it: its content stays here until the host asks for it. */
export type ChosenFile = { id: string; name: string; size: number; type: string }

/** The host asks for a file: all of it, up to `limit` bytes, or with `head` only its first `limit` bytes. */
export type FileRequest = { request: number; id: string; limit: number; head?: boolean }

/** How far a file being sent has gone. */
export type FileProgress = { id: string; name: string; sent: number; total: number; done: boolean }

/** A file the host offers: its address is relative to the session's dispatcher address. */
export type DownloadValue = { name?: string; type?: string; url?: string; inline?: boolean }

/** The size of the pieces a file goes in, each in a binary frame of its own. */
export const FILE_PIECE = 32 * 1024

/** A file's piece: four bytes (big-endian) with the length of the header, the header (JSON), then the bytes. */
export function fileFrame(header: Record<string, unknown>, bytes: Uint8Array = new Uint8Array(0)): ArrayBuffer {
  const head = new TextEncoder().encode(JSON.stringify(header))
  const frame = new Uint8Array(4 + head.length + bytes.length)
  new DataView(frame.buffer).setUint32(0, head.length)
  frame.set(head, 4)
  frame.set(bytes, 4 + head.length)
  return frame.buffer
}

/**
 * The files the user chose, kept by id until the host reads them, and the answers to the host's requests: the bytes
 * it asks for, in pieces, or why they cannot go.
 */
export class ClientFiles {
  private readonly files = new Map<string, Blob & { name?: string }>()
  private readonly listeners = new Set<(progress: FileProgress) => void>()
  private ids = 0
  private sending: Promise<void> = Promise.resolve()

  /** Keeps the files the user chose, and tells what an event sends of them. */
  choose(chosen: Iterable<Blob & { name?: string }> | ArrayLike<Blob & { name?: string }>): ChosenFile[] {
    const out: ChosenFile[] = []
    for (const file of Array.from(chosen as ArrayLike<Blob & { name?: string }>)) {
      const id = 'c' + ++this.ids
      this.files.set(id, file)
      out.push({ id, name: file.name ?? '', size: file.size, type: file.type ?? '' })
    }
    return out
  }

  /** Tells `listener` how each file goes; returns what stops telling it. */
  onProgress(listener: (progress: FileProgress) => void): () => void {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  /**
   * Answers the host's requests, one file after the other, after the ones already going out. `send` puts a frame on
   * the connection the requests came on, and says false once that connection is gone: the rest is not sent (the host
   * fails those reads).
   */
  answer(requests: FileRequest[], send: (frame: ArrayBuffer) => boolean): Promise<void> {
    this.sending = this.sending.then(async () => {
      for (const request of requests) {
        if (!(await this.answerOne(request, send))) {
          return
        }
      }
    })
    return this.sending
  }

  /** Forgets every file the user chose: the page stopped, and no host will ask for them. */
  clear() {
    this.files.clear()
  }

  /** Forgets the files that form data which will not go names (an event refused, or fields dropped). */
  forgetIn(formMap: Record<string, unknown>) {
    for (const form of Object.values(formMap)) {
      if (!form || typeof form !== 'object') continue
      for (const value of Object.values(form as Record<string, unknown>)) {
        if (!Array.isArray(value)) continue
        for (const file of value as Partial<ChosenFile>[]) {
          if (file && typeof file.id === 'string' && typeof file.size === 'number') this.files.delete(file.id)
        }
      }
    }
  }

  private async answerOne(request: FileRequest, send: (frame: ArrayBuffer) => boolean): Promise<boolean> {
    const file = this.files.get(request.id)
    if (!file) {
      return send(fileFrame({ request: request.request, failed: 'gone' }))
    }
    if (!request.head && file.size > request.limit) {
      return send(fileFrame({ request: request.request, failed: 'tooLarge' }))
    }
    const total = request.head ? Math.min(file.size, request.limit) : file.size
    let sent = 0
    do {
      const end = Math.min(sent + FILE_PIECE, total)
      let bytes: Uint8Array
      try {
        bytes = new Uint8Array(await file.slice(sent, end).arrayBuffer())
      } catch {
        return send(fileFrame({ request: request.request, failed: 'unreadable' }))
      }
      const last = end >= total
      if (!send(fileFrame({ request: request.request, last }, bytes))) {
        return false
      }
      sent = end
      this.tell({ id: request.id, name: file.name ?? '', sent, total, done: last })
    } while (sent < total)
    if (!request.head) {
      this.files.delete(request.id) // read whole: the host has it
    }
    return true
  }

  private tell(progress: FileProgress) {
    for (const listener of this.listeners) {
      try {
        listener(progress)
      } catch (error) {
        console.warn('Remote bridge: a file progress listener failed', error)
      }
    }
  }
}
