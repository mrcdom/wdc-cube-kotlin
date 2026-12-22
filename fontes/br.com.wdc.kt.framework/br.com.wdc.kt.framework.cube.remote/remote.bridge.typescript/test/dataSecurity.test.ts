/** The channel key of the newest handshake. Follows the Java framework's test of the same name. */
import { describe, expect, test } from 'vitest'

import type { ChannelCrypto, ChannelKey, KeyAgreement } from '../src/ChannelCrypto'
import { DataSecurity } from '../src/DataSecurity'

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
    await current
    pending[0].release()
    // the late one just returns: its socket is gone
    await late

    expect(await security.b64Cipher('x')).toBe('key2:x')
  })
})
