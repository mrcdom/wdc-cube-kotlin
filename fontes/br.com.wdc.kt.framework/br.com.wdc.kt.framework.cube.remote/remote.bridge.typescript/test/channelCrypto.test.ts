import { describe, expect, it } from 'vitest'
import {
  type ChannelCrypto,
  NobleChannelCrypto,
  WebChannelCrypto,
  decodeSpki,
  defaultChannelCrypto,
} from '../src/ChannelCrypto.js'
import Base64 from '../src/utils/Base64.js'

const web = new WebChannelCrypto(globalThis.crypto.subtle)
const noble = new NobleChannelCrypto()

/** Two ends that agree on a key, as a client and the host do; each one ciphers what the other deciphers. */
async function agree(client: ChannelCrypto, host: ChannelCrypto, sessionId = 'session-1') {
  const a = await client.newKeyAgreement()
  const b = await host.newKeyAgreement()
  return [await a.deriveKey(b.publicKey, sessionId), await b.deriveKey(a.publicKey, sessionId)] as const
}

describe('the channel cryptography', () => {
  for (const [name, client, host] of [
    ['pure JavaScript with Web Crypto', noble, web],
    ['Web Crypto with pure JavaScript', web, noble],
    ['pure JavaScript with itself', noble, noble],
  ] as const) {
    it(`agrees on the same key: ${name}`, async () => {
      const [mine, theirs] = await agree(client, host)
      expect(await theirs.decipher(await mine.cipher('pässwörd 🔑'))).toBe('pässwörd 🔑')
      expect(await mine.decipher(await theirs.cipher(''))).toBe('')
    })
  }

  it('makes the same SubjectPublicKeyInfo as Web Crypto, which reads it', async () => {
    const spki = Base64.decode((await noble.newKeyAgreement()).publicKey)
    const key = await globalThis.crypto.subtle.importKey(
      'spki',
      spki as Uint8Array<ArrayBuffer>,
      { name: 'ECDH', namedCurve: 'P-256' },
      true,
      [],
    )
    expect(new Uint8Array(await globalThis.crypto.subtle.exportKey('spki', key))).toEqual(spki)
  })

  it('takes the session id as the salt: another id, another key', async () => {
    const a = await noble.newKeyAgreement()
    const b = await web.newKeyAgreement()
    const mine = await a.deriveKey(b.publicKey, 'session-1')
    const other = await b.deriveKey(a.publicKey, 'session-2')
    await expect(other.decipher(await mine.cipher('x'))).rejects.toThrow()
  })

  it('refuses a value that does not authenticate', async () => {
    const [mine, theirs] = await agree(noble, web)
    const bytes = Base64.decode(await theirs.cipher('secret'))
    bytes[bytes.length - 1]! ^= 1
    await expect(mine.decipher(Base64.encode(bytes))).rejects.toThrow()
    await expect(mine.decipher(Base64.encode(new Uint8Array(27)))).rejects.toThrow('too short')
  })

  it('refuses a key that is not a P-256 point', async () => {
    const spki = Base64.decode((await web.newKeyAgreement()).publicKey)
    const offCurve = spki.slice()
    offCurve[offCurve.length - 1]! ^= 1
    expect(() => decodeSpki(offCurve)).toThrow('Not a P-256 public key')
    expect(() => decodeSpki(spki.slice(1))).toThrow('Not a P-256 public key')
  })

  it('is Web Crypto when the page has it, and pure JavaScript when not (a page on plain HTTP)', () => {
    expect(defaultChannelCrypto()).toBeInstanceOf(WebChannelCrypto)
    const subtle = globalThis.crypto.subtle
    Object.defineProperty(globalThis.crypto, 'subtle', { value: undefined, configurable: true })
    try {
      expect(defaultChannelCrypto()).toBeInstanceOf(NobleChannelCrypto)
    } finally {
      Object.defineProperty(globalThis.crypto, 'subtle', { value: subtle, configurable: true })
    }
  })
})
