package br.com.wdc.store.domain.security

import kotlin.time.Instant

data class AuthResult(
    val userId: Long,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Instant,
    val publicKey: String,
    val intentSignKey: String,
    /** The server's SCRAM signature (Base64): the client checks it to know the server holds its verifier. */
    val serverSignature: String,
    /**
     * What the user was when the sign-in was proved — login, roles and password, as one value —, for who signs a user
     * in inside the server's own process and keeps no session to be told about (a remote view). It never leaves the
     * server: the API's answer does not carry it.
     */
    val userStamp: String? = null,
    /** On a sign-in, the name the user goes by (what the screens show); `null` on a renewal. */
    val displayName: String? = null,
)
