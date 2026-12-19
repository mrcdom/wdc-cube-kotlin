package br.com.wdc.framework.rest.transaction

import br.com.wdc.framework.domain.transaction.TransactionService
import br.com.wdc.framework.rest.RequestContext

/**
 * The bridge between the request and the transaction: what runs on a `transactional` route commits together, or
 * nothing commits — one transaction per request, from [service] (`required`); without a service, it runs directly.
 *
 * **A write is carried out once per call**: the client names each call ([requestHeader]), and a copy of one already
 * carried out — an HTTP client sends a call again on its own when the connection drops before the response — gets the
 * first one's answer ([once], [IdempotentWrites]).
 */
class RestTransactions {

    /** Where the local transactions come from, queried on each request. */
    var serviceSource: () -> TransactionService? = { null }

    /** The local transactions. `null` = a `transactional` route runs without a transaction. */
    var service: TransactionService?
        get() = serviceSource()
        set(value) {
            serviceSource = { value }
        }

    /** Identifies the client instance when there is no authenticated user. */
    var clientHeader: String = "X-Client-Id"

    /**
     * The id the client gives each call; a `transactional` route carries a write out once per owner, id, method and
     * address.
     */
    var requestHeader: String = "X-Request-Id"

    /**
     * The answers of the writes carried out, for the copies of the same call ([IdempotentWrites]). `null` = every
     * call is carried out as it comes.
     */
    var idempotentWrites: IdempotentWrites? = IdempotentWrites()

    /**
     * The opaque key of the caller whose copies [once] recognizes, in separate namespaces so an anonymous caller can't
     * pass for a user: with a principal, `user:<id>/client:<clientHeader>` (or `user:<id>`, if the header didn't
     * come); without, `anon:<clientHeader>`, or `null` if the header didn't come.
     */
    var ownerKey: (RequestContext) -> String? = { request ->
        val client = request.header(clientHeader)?.takeIf { it.isNotBlank() }
        request.principal?.let { principal -> "user:${principal.id}" + (client?.let { "/client:$it" } ?: "") }
            ?: client?.let { "anon:$it" }
    }

    /**
     * Runs [write] once for the request: a copy of the same call — same owner ([ownerKey]), same [requestHeader],
     * same method and same address — gets the answer of the first, without being carried out. It is what a
     * `transactional` route goes through, around [run]; a call without the header, or without an owner key, runs as
     * it comes.
     *
     * The address is the one the client sent — the path of the request, not the pattern of the route, and the query
     * string with it: `/orders/1` and `/orders/2` are two writes, and so are `/orders/1?force=true` and `/orders/1`.
     * A copy an HTTP client sends by itself is the same request to the letter; anything else with the same id is
     * another call, and is carried out.
     */
    suspend fun <T> once(request: RequestContext, write: suspend () -> T): T {
        val writes = idempotentWrites ?: return write()
        val query = request.http.queryString()?.takeIf { it.isNotEmpty() }
        return writes.once(
            ownerKey = ownerKey(request),
            requestId = request.header(requestHeader),
            call = request.method + " " + request.path + (query?.let { "?$it" } ?: ""),
            write = write,
        )
    }

    /** Runs [block] in one transaction of [service], or directly without one. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun <T> run(request: RequestContext, block: suspend () -> T): T {
        val service = service ?: return block()
        return service.required { block() }
    }
}
