package br.com.wdc.store.test.util

import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.framework.domain.security.SecurityContext
import br.com.wdc.store.api.impl.StoreApiImpls
import java.util.concurrent.ConcurrentHashMap

/**
 * The callers a test names by hand — a user's id and roles — for the actions in the server's process, without signing
 * in. Each goes with a token of its own that names it, and the invoker's authenticator tells the caller from the
 * token, as the server's tells a signed-in user from a session's (the `AuthenticationService`'s, which tells any other
 * token here too): the actions run for whom a token names, as they always do.
 */
object TestCallers {

    /** The user a test named: an id and roles, as a session holds them. */
    private data class NamedUser(override val userId: Long, override val roles: Set<String>) : SecurityContext {
        override val userName: String? get() = null

        override fun writeExternal(out: ExtensibleObjectOutput) {
            out.beginObject()
            out.name("userId").value(userId)
            out.endObject()
        }

        override fun readExternal(input: ExtensibleObjectInput) {
            throw UnsupportedOperationException("A test's user is named by the test, not read")
        }
    }

    private val named = ConcurrentHashMap<String, SecurityContext>()

    /** The invoker of the Store's actions whose tokens name the tests' callers, or the server's users. */
    val invoker: ApiInvoker by lazy {
        StoreApiImpls.registry { token -> named[token] ?: AuthenticationService.BEAN.getOrNull()?.resolveToken(token) }
            .invoker()
    }

    /** The token that names the user [userId] with [roles]. */
    fun tokenOf(userId: Long, roles: Set<String>): String {
        val token = "test-caller:$userId:${roles.sorted().joinToString(",")}"
        named.putIfAbsent(token, NamedUser(userId, roles))
        return token
    }

    /**
     * The actions in the process for the user [userId] gives at each call — the database's ids are made again before
     * each test —, with [roles]; `null` for no session. Through their codecs, as over the network, unless said
     * otherwise.
     */
    fun runnerOf(
        roles: Set<String> = setOf("CUSTOMER"),
        throughCodecs: Boolean = true,
        userId: () -> Long?,
    ): LocalActionRunner = LocalActionRunner(
        invoker,
        session = { ApiSession.bearer(userId()?.let { tokenOf(it, roles) }) },
        throughCodecs = throughCodecs,
    )
}
