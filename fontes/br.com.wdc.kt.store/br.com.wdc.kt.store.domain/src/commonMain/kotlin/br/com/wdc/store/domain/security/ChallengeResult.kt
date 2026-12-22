package br.com.wdc.store.domain.security

import br.com.wdc.framework.api.security.Scram
import kotlin.time.Instant

/**
 * The server's challenge for one user's sign-in: a single-use [nonce] and the parameters of the user's verifier — the
 * [salt] (Base64) and the [iterations] — so the client derives the same key. An unknown user gets made-up parameters,
 * the same every time, so the answer does not tell whether the user exists.
 */
data class ChallengeResult(
    val nonce: String,
    val salt: String,
    val iterations: Int,
    val expiresAt: Instant,
)

/** The client's side of the exchange for [challenge] ([Scram.respond]). */
fun Scram.respond(userName: String, password: String, challenge: ChallengeResult): Scram.ClientResponse =
    respond(userName, password, challenge.nonce, challenge.salt, challenge.iterations)
