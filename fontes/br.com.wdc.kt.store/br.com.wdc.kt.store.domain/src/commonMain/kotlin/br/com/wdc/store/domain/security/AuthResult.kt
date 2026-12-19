package br.com.wdc.store.domain.security

import kotlin.time.Instant

/** A session opened or renewed by [AuthenticationService]. */
data class AuthResult(
    val userId: Long,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Instant,
    val publicKey: String,
    val intentSignKey: String,
    /** The server's SCRAM signature (Base64), on a sign-in with the password: the client checks it to know the server holds its verifier. Empty otherwise. */
    val serverSignature: String,
    /** The persistent token, on a sign-in with the password that asked for one; `null` otherwise. */
    val persistentToken: String? = null,
)
