/** The channel key of the newest handshake. */
import { describe, expect, test, vi } from 'vitest'

import type { ChannelCrypto, ChannelKey, KeyAgreement } from '../src/ChannelCrypto'
import { DataSecurity, KEY_TIMEOUT_MS } from '../src/DataSecurity'

/** Key agreements whose derivation waits to be released, each giving a key named after it. */
function slowCrypto() {
  const pending: { name: string; release: () => void }[] = []
  let count = 0
  const crypto: ChannelCrypto = {
    async newKeyAgreement(): Promise<KeyAgreement> {
      const name = `key${++count}`
      return {
        publicKey: name,
        deriveKey: () =>
          new Promise<ChannelKey>((resolve) =>
            pending.push({
              name,
              release: () => resolve({ cipher: async (text) => `${name}:${text}`, decipher: async (value) => value }),
            }),
          ),
      }
    },
  }
  return { crypto, pending }
}

describe('data security', () => {
  test("a handshake that ends after a newer one began installs no key; the newer one's is used", async () => {
    const { crypto, pending } = slowCrypto()
    const security = new DataSecurity(crypto)

    await security.startHandshake()
    const late = security.completeHandshake('server1', 'app')
    await security.startHandshake()
    const current = security.completeHandshake('server2', 'app')

    pending[1].release()
    expect(await current).toBe(true)
    pending[0].release()
    // the late one installs nothing: its socket is gone
    expect(await late).toBe(false)

    expect(await security.b64Cipher('x')).toBe('key2:x')
  })

  test('a value waits for the key up to its limit, then fails', async () => {
    vi.useFakeTimers()
    try {
      const { crypto } = slowCrypto()
      const security = new DataSecurity(crypto)
      await security.startHandshake()

      const ciphered = security.b64Cipher('x')
      const failed = expect(ciphered).rejects.toThrow('the key handshake did not complete')
      await vi.advanceTimersByTimeAsync(KEY_TIMEOUT_MS)
      await failed
    } finally {
      vi.useRealTimers()
    }
  })
})
