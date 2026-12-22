package br.com.wdc.store.domain.security

import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.domain.security.ChallengeResult

/** The client's side of the exchange for [challenge] ([Scram.respond]). */
fun Scram.respond(userName: String, password: String, challenge: ChallengeResult): Scram.ClientResponse =
    respond(userName, password, challenge.nonce, challenge.salt, challenge.iterations)
