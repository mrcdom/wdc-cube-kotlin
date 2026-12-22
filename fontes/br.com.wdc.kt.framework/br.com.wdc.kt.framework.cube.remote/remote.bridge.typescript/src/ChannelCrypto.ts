import { p256 } from '@noble/curves/nist'
import { hkdf } from '@noble/hashes/hkdf'
import { sha256 } from '@noble/hashes/sha2'
import { gcm } from '@noble/ciphers/aes'

import UTF8 from './utils/UTF8.js'
import Base64 from './utils/Base64.js'

/**
 * The cryptography of the remote channel, the same as the host's `RemoteDataSecurity`:
 *
 * - **Key agreement**, per connection: an ephemeral ECDH P-256 pair; public keys travel as Base64 of the X.509
 *   SubjectPublicKeyInfo.
 * - **Connection key**: HKDF-SHA256 over the 32-byte ECDH x-coordinate, the session id (UTF-8) as salt and
 *   {@link KEY_INFO} as info, 32 bytes: an AES-256 key.
 * - **A ciphered value**: AES-256-GCM, 128-bit tag, a random 12-byte IV of its own: `Base64(IV ‖ ciphertext ‖ tag)`.
 *
 * Two implementations with the same parameters, as in the Java version: Web Crypto ({@link WebChannelCrypto}), which
 * browsers give only to secure contexts (HTTPS or localhost), and a pure JavaScript one ({@link NobleChannelCrypto},
 * `@noble/*`) for a page on plain HTTP. Over plain HTTP the cipher keeps the values from whoever only listens on the
 * network; it does not keep them from whoever can change the traffic, who can change the page's script itself, nor
 * does it authenticate the host's key (TLS does that).
 */

/** The HKDF info: what the derived key is for, and the version of this scheme (the same as the host's). */
export const KEY_INFO = 'wdc-cube-remote/aes-256-gcm/v1'

const IV_LENGTH = 12
const TAG_LENGTH = 16
const KEY_LENGTH = 32

/** The key one connection agreed on: ciphers and deciphers values. */
export interface ChannelKey {
  /** `Base64(IV ‖ ciphertext ‖ tag)`, with a random IV. */
  cipher(text: string): Promise<string>
  /** Rejects a value that does not authenticate (tampered, or ciphered with another key). */
  decipher(value: string): Promise<string>
}

/** One end of an ephemeral ECDH P-256 agreement. */
export interface KeyAgreement {
  /** Base64 of the SubjectPublicKeyInfo of this end's public key. */
  readonly publicKey: string
  /** The connection key, from the peer's public key (Base64 SubjectPublicKeyInfo) and the session id. */
  deriveKey(peerPublicKey: string, sessionId: string): Promise<ChannelKey>
}

export interface ChannelCrypto {
  newKeyAgreement(): Promise<KeyAgreement>
}

function randomIv() {
  return crypto.getRandomValues(new Uint8Array(IV_LENGTH))
}

function join(iv: Uint8Array, sealed: Uint8Array) {
  const out = new Uint8Array(iv.length + sealed.length)
  out.set(iv, 0)
  out.set(sealed, iv.length)
  return Base64.encode(out)
}

function split(value: string) {
  const bytes = Base64.decode(value)
  if (bytes.length < IV_LENGTH + TAG_LENGTH) {
    throw new Error('A ciphered value is too short')
  }
  return { iv: bytes.slice(0, IV_LENGTH), sealed: bytes.slice(IV_LENGTH) }
}

function buf(bytes: Uint8Array): Uint8Array<ArrayBuffer> {
  return bytes as Uint8Array<ArrayBuffer>
}

// :: Web Crypto

const ECDH_P256 = { name: 'ECDH', namedCurve: 'P-256' } as const

export class WebChannelCrypto implements ChannelCrypto {
  constructor(private readonly subtle: SubtleCrypto) {}

  async newKeyAgreement(): Promise<KeyAgreement> {
    const subtle = this.subtle
    const pair = (await subtle.generateKey(ECDH_P256, false, ['deriveBits'])) as CryptoKeyPair
    const publicKey = Base64.encode(new Uint8Array(await subtle.exportKey('spki', pair.publicKey)))
    return {
      publicKey,
      deriveKey: async (peerPublicKey, sessionId) => {
        const peer = await subtle.importKey('spki', buf(Base64.decode(peerPublicKey)), ECDH_P256, false, [])
        const shared = await subtle.deriveBits({ name: 'ECDH', public: peer }, pair.privateKey, 256)
        const hkdfKey = await subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey'])
        const key = await subtle.deriveKey(
          { name: 'HKDF', hash: 'SHA-256', salt: buf(UTF8.encode(sessionId)), info: buf(UTF8.encode(KEY_INFO)) },
          hkdfKey,
          { name: 'AES-GCM', length: 256 },
          false,
          ['encrypt', 'decrypt'],
        )
        return {
          async cipher(text) {
            const iv = randomIv()
            return join(iv, new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv }, key, buf(UTF8.encode(text)))))
          },
          async decipher(value) {
            const { iv, sealed } = split(value)
            return UTF8.decode(await subtle.decrypt({ name: 'AES-GCM', iv: buf(iv) }, key, buf(sealed)))
          },
        }
      },
    }
  }
}

// :: Pure JavaScript (@noble), for plain HTTP

/** DER of `SEQUENCE { OID id-ecPublicKey, OID prime256v1 }`, the AlgorithmIdentifier of a P-256 public key. */
const P256_ALGORITHM = Uint8Array.from([
  0x30, 0x13, 0x06, 0x07, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01, 0x06, 0x08, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x03,
  0x01, 0x07,
])

/** The SubjectPublicKeyInfo of a P-256 point (uncompressed, 65 bytes). */
export function encodeSpki(point: Uint8Array): Uint8Array {
  const bitString = [0x03, point.length + 1, 0x00]
  const bodyLength = P256_ALGORITHM.length + bitString.length + point.length
  const out = new Uint8Array(2 + bodyLength)
  out.set([0x30, bodyLength], 0)
  out.set(P256_ALGORITHM, 2)
  out.set(bitString, 2 + P256_ALGORITHM.length)
  out.set(point, 2 + P256_ALGORITHM.length + bitString.length)
  return out
}

/** The P-256 point of a SubjectPublicKeyInfo; throws if it is not a valid P-256 public key. */
export function decodeSpki(spki: Uint8Array): Uint8Array {
  const fail = () => new Error('Not a P-256 public key')
  if (spki[0] !== 0x30 || spki[1] !== spki.length - 2) {
    throw fail()
  }
  for (let i = 0; i < P256_ALGORITHM.length; i++) {
    if (spki[2 + i] !== P256_ALGORITHM[i]) {
      throw fail()
    }
  }
  let pos = 2 + P256_ALGORITHM.length
  if (spki[pos] !== 0x03 || spki[pos + 1] !== spki.length - pos - 2 || spki[pos + 2] !== 0x00) {
    throw fail()
  }
  pos += 3
  const point = spki.slice(pos)
  try {
    p256.Point.fromHex(point).assertValidity()
  } catch {
    throw fail()
  }
  return point
}

export class NobleChannelCrypto implements ChannelCrypto {
  async newKeyAgreement(): Promise<KeyAgreement> {
    const secretKey = p256.utils.randomSecretKey()
    const publicKey = Base64.encode(encodeSpki(p256.getPublicKey(secretKey, false)))
    return {
      publicKey,
      deriveKey: async (peerPublicKey, sessionId) => {
        const peer = decodeSpki(Base64.decode(peerPublicKey))
        // the compressed shared point is 0x02/0x03 ‖ x: the x-coordinate is what ECDH gives
        const point = p256.getSharedSecret(secretKey, peer, true)
        const shared = point.subarray(1)
        let key: Uint8Array
        try {
          key = hkdf(sha256, shared, UTF8.encode(sessionId), UTF8.encode(KEY_INFO), KEY_LENGTH)
        } finally {
          point.fill(0)
        }
        return {
          async cipher(text) {
            const iv = randomIv()
            return join(iv, gcm(key, iv).encrypt(UTF8.encode(text)))
          },
          async decipher(value) {
            const { iv, sealed } = split(value)
            return UTF8.decode(gcm(key, iv).decrypt(sealed))
          },
        }
      },
    }
  }
}

/** Web Crypto when the page has it (HTTPS or localhost), otherwise the pure JavaScript implementation. */
export function defaultChannelCrypto(): ChannelCrypto {
  const subtle = typeof crypto !== 'undefined' ? crypto.subtle : undefined
  return subtle ? new WebChannelCrypto(subtle) : new NobleChannelCrypto()
}
