/**
 * Base64 with the standard alphabet and padding (RFC 4648 §4), through the platform's `btoa`/`atob`: input that is
 * not Base64 throws, as the Kotlin bridge's `kotlin.io.encoding.Base64` does, instead of turning into wrong bytes that
 * only fail later, in the cryptography.
 */
// Bytes per String.fromCharCode call: whole arrays as arguments would overflow the call stack on a large value.
const CHUNK = 0x8000

const Base64 = {
  encode(binData: Uint8Array): string {
    let binary = ''
    for (let i = 0; i < binData.length; i += CHUNK) binary += String.fromCharCode(...binData.subarray(i, i + CHUNK))
    return btoa(binary)
  },

  /** @throws Error ("Not Base64", the platform's error as its cause) when the text is not Base64 */
  decode(base64String: string): Uint8Array {
    let binary: string
    try {
      binary = atob(base64String)
    } catch (cause) {
      throw new Error('Not Base64', { cause })
    }
    const binData = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) binData[i] = binary.charCodeAt(i)
    return binData
  },
}

export default Base64
