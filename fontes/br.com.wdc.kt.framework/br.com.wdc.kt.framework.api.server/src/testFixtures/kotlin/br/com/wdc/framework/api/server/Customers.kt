package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.security.SecurityContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** A signed-in customer of the tests' shop: known by name, as its orders name it, with an id of its own. */
class Customer(
    override val userName: String,
    override val userId: Long?,
    override val roles: Set<String> = emptySet(),
) : SecurityContext {

    override fun writeExternal(out: ExtensibleObjectOutput) {
        out.beginObject()
        userId?.let { out.name("userId").value(it) }
        out.name("userName").value(userName)
        out.endObject()
    }

    override fun readExternal(input: ExtensibleObjectInput) {
        throw UnsupportedOperationException("A customer is told by the authenticator, not read")
    }
}

/**
 * The sessions of the tests' shop: the token `user-<name>` names the customer of that name, the same id each time;
 * any other token names no one. A runner of the tests goes with the token of the customer it calls for
 * ([sessionOf]), and the invoker finds the customer out from it, as it does for every call.
 */
object Customers : ApiAuthenticator {

    private val ids = ConcurrentHashMap<String, Long>()
    private val lastId = AtomicLong()

    /** The token of [name]'s session. */
    fun tokenOf(name: String): String = PREFIX + name

    /** The session of [name], signed in; with no name, no session. */
    fun sessionOf(name: String?): ApiSession = ApiSession.bearer(name?.let(::tokenOf))

    /** The id of the customer [name]: the same each time. */
    fun idOf(name: String): Long = ids.computeIfAbsent(name) { lastId.incrementAndGet() }

    override fun resolve(accessToken: String): SecurityContext? {
        val name = accessToken.removePrefix(PREFIX).takeIf { accessToken.startsWith(PREFIX) && it.isNotEmpty() }
        return name?.let { Customer(it, idOf(it)) }
    }

    private const val PREFIX = "user-"
}

/** The actions of [invoker] in the process, for [customer]'s session (`null` for none). */
fun runnerFor(invoker: ApiInvoker, customer: String?, throughCodecs: Boolean = false): LocalActionRunner =
    LocalActionRunner(invoker, session = { Customers.sessionOf(customer) }, throughCodecs = throughCodecs)
