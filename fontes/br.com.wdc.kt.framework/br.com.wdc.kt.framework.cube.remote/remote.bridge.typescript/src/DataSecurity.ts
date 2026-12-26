import { type ChannelCrypto, type ChannelKey, type KeyAgreement, defaultChannelCrypto } from './ChannelCrypto.js'

/** How long a value waits for a handshake to complete before ciphering fails. */
export const KEY_TIMEOUT_MS = 15_000

type Deferred = {
  promise: Promise<ChannelKey>
  resolve: (key: ChannelKey) => void
}

const newDeferred = (): Deferred => {
  let resolve!: (key: ChannelKey) => void
  const promise = new Promise<ChannelKey>((r) => (resolve = r))
  return { promise, resolve }
}

/**
 * The session's cipher for sensitive values. Each WebSocket agrees on its own key: the client sends an ephemeral
 * ECDH P-256 public key (`clientKey`), the host answers with its own (`serverKey`), and both derive an AES-256-GCM key
 * from the shared secret with HKDF-SHA256 (salt = the session id). No long-lived key exists, so a recorded session
 * cannot be deciphered later (forward secrecy). Every value gets a random IV of its own, sent in front of it.
 *
 * The cryptography is the browser's Web Crypto when the page has it, or a pure JavaScript one on a page served on
 * plain HTTP ({@link ChannelCrypto}, which says what that keeps and what it does not).
 */
export class DataSecurity {
  private __agreement: KeyAgreement | null = null
  private __key: ChannelKey | null = null
  private __pending = newDeferred()

  constructor(private readonly crypto: ChannelCrypto = defaultChannelCrypto()) {}

  /** Starts a new handshake (a new key pair) and returns the public key to send, as Base64 SPKI. */
  async startHandshake(): Promise<string> {
    // The old key dies with its socket; values ciphered from now on wait for the new one.
    if (this.__key) {
      this.__key = null
      this.__pending = newDeferred()
    }
    const agreement = await this.crypto.newKeyAgreement()
    this.__agreement = agreement
    return agreement.publicKey
  }

  /**
   * Completes the current handshake with the host's public key (Base64 SPKI) and the session id. When a newer
   * handshake began while the key was being derived, the key is for no connection: it is dropped.
   *
   * @returns whether the key was installed
   */
  async completeHandshake(serverKeyB64: string, sessionId: string): Promise<boolean> {
    const agreement = this.__agreement
    if (!agreement) {
      throw new Error('No handshake in progress')
    }
    const key = await agreement.deriveKey(serverKeyB64, sessionId)

    // A newer handshake started meanwhile: this key belongs to a socket that is gone.
    if (this.__agreement !== agreement) {
      return false
    }
    this.__agreement = null
    this.__key = key
    this.__pending.resolve(key)
    return true
  }

  /** The current key, waiting for the handshake in progress (or the next one) up to {@link KEY_TIMEOUT_MS}. */
  private async currentKey(): Promise<ChannelKey> {
    if (this.__key) {
      return this.__key
    }
    let timer: ReturnType<typeof globalThis.setTimeout> | undefined
    const timeout = new Promise<never>((_, reject) => {
      timer = globalThis.setTimeout(
        () => reject(new Error('No secure session with the server: the key handshake did not complete')),
        KEY_TIMEOUT_MS,
      )
    })
    try {
      return await Promise.race([this.__pending.promise, timeout])
    } finally {
      globalThis.clearTimeout(timer)
    }
  }

  async b64Cipher(text: string) {
    return (await this.currentKey()).cipher(text)
  }

  async b64Decipher(b64CipheredText: string) {
    return (await this.currentKey()).decipher(b64CipheredText)
  }
}
