package br.com.wdc.framework.cube.remote.bridge

import org.khronos.webgl.Uint8Array

// The parts of `@noble/curves`, `@noble/hashes` and `@noble/ciphers` the pure JavaScript cryptography takes
// ([NobleChannelCrypto]): the same packages, and versions, as the TypeScript bridge's.

@JsModule("@noble/curves/nist")
@JsNonModule
internal external object NobleNist {
    /** The P-256 curve: `utils.randomSecretKey()`, `getPublicKey`, `getSharedSecret`, `Point`. */
    val p256: dynamic
}

@JsModule("@noble/hashes/hkdf")
@JsNonModule
internal external object NobleHkdf {
    fun hkdf(hash: dynamic, ikm: Uint8Array, salt: Uint8Array, info: Uint8Array, length: Int): Uint8Array
}

@JsModule("@noble/hashes/sha2")
@JsNonModule
internal external object NobleSha2 {
    val sha256: dynamic
}

@JsModule("@noble/ciphers/aes")
@JsNonModule
internal external object NobleAes {
    /** AES-GCM with a 128-bit tag: `encrypt(plain)` gives ciphertext ‖ tag, `decrypt` throws when it does not authenticate. */
    fun gcm(key: Uint8Array, nonce: Uint8Array): dynamic
}
