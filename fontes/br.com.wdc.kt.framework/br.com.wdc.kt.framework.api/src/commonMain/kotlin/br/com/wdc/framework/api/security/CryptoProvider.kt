package br.com.wdc.framework.api.security

import br.com.wdc.framework.commons.util.AtomicRef

/** The hashing a platform gives the sign-in's SCRAM proof: MD5, SHA-256 and HMAC-SHA256. */
interface CryptoProvider {

    fun md5(input: ByteArray): ByteArray

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray

    fun sha256(input: ByteArray): ByteArray

    companion object {
        val BEAN = AtomicRef<CryptoProvider>()
    }
}
