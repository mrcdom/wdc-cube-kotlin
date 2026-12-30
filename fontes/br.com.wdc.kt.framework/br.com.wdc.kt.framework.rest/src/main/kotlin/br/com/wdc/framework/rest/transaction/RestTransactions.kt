package br.com.wdc.framework.rest.transaction

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.rest.error.RequestParameterException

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

    /**
     * Identifies the client instance when there is no authenticated user. On a write [once] keeps the answer of,
     * one longer than [Api.CLIENT_ID_MAX_LENGTH] is refused (400).
     */
    var clientHeader: String = Api.CLIENT_ID_HEADER

    /**
     * The id the client gives each call; a `transactional` route, and [once], carry a write out once per owner, id,
     * method and address.
     */
    var requestHeader: String = Api.REQUEST_ID_HEADER

    /**
     * The answers of the writes carried out, for the copies of the same call ([IdempotentWrites]). `null` = every
     * call is carried out as it comes.
     */
    var idempotentWrites: IdempotentWrites? = IdempotentWrites()

    /**
     * The opaque key of the caller whose copies [once] recognizes, in separate namespaces so an anonymous caller can't
     * pass for a user: with a principal, `user:<id>/client:<clientHeader>` (or `user:<id>`, if the header didn't
     * come); without, `client:<clientHeader>`, or `null` if the header didn't come.
     */
    var ownerKey: (RequestContext) -> String? = { request ->
        val client = clientOf(request)
        request.principal?.let { principal -> "user:${principal.id}" + (client?.let { "/client:$it" } ?: "") }
            ?: client?.let { "client:$it" }
    }

    /**
     * Runs [write] once for the request: a copy of the same call — same owner ([ownerKey]), same [requestHeader],
     * same method and same address — gets the answer of the first, without being carried out. It is what a
     * `transactional` route goes through, around [run]; a call without the header, or without an owner key, runs as
     * it comes.
     *
     * The address is the one the client sent — the path of the request, not the pattern of the route, and the query
     * with it, its names in order: `/orders/1` and `/orders/2` are two writes, and so are `/orders/1?force=true` and
     * `/orders/1`; `?a=1&b=2` and `?b=2&a=1` are one.
     * A copy an HTTP client sends by itself is the same request to the letter; anything else with the same id is
     * another call, and is carried out.
     *
     * Without a principal, the body is part of the call too (by its digest): the owner is then only what the client
     * says it is, so the answer kept — a sign-in's, with its tokens — goes back only to a copy of the same request, never
     * to another client that chose the same ids.
     */
    suspend fun <T> once(request: RequestContext, write: suspend () -> T): T {
        val writes = idempotentWrites ?: return write()
        // a call that names no id runs as it comes, and its client id is not read
        val requestId = request.header(requestHeader)?.trim()
        if (requestId.isNullOrEmpty()) return write()
        // refused before the owner is read, whoever sends it, naming the header
        if (requestId.length > IdempotentWrites.MAX_ID_LENGTH) {
            throw RequestParameterException(requestHeader, "$requestHeader is longer than ${IdempotentWrites.MAX_ID_LENGTH}")
        }
        val query = queryText(request.http.queryParamMap())
        val body = if (request.principal == null) "\nbody:" + digest(request.http.bodyAsBytes()) else ""
        return writes.once(
            ownerKey = ownerKey(request),
            requestId = requestId,
            call = request.method + " " + request.path + query + body,
            write = write,
        )
    }

    /**
     * The query as one call names it: its names sorted, each name's values in the order they came, so that a client
     * that writes `?a=1&b=2` and one that writes `?b=2&a=1` make the same call. Each name and value is encoded again
     * from its decoded text, so `?a=%41` and `?a=A` are one call, and `?a=1%26b=2` (one name) is not `?a=1&b=2` (two).
     */
    private fun queryText(query: Map<String, List<String>>): String =
        query.entries.sortedBy { it.key }
            .flatMap { (name, values) -> values.map { encoded(name) + "=" + encoded(it) } }
            .joinToString("&", prefix = "?")
            .takeIf { it.length > 1 } ?: ""

    private fun encoded(text: String): String = java.net.URLEncoder.encode(text, Charsets.UTF_8)

    /** The client's id ([clientHeader]), or `null`; one longer than [Api.CLIENT_ID_MAX_LENGTH] is refused (400). */
    internal fun clientOf(request: RequestContext): String? {
        val client = request.header(clientHeader)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (client.length > Api.CLIENT_ID_MAX_LENGTH) {
            throw RequestParameterException(clientHeader, "$clientHeader is longer than ${Api.CLIENT_ID_MAX_LENGTH}")
        }
        return client
    }

    /** The SHA-256 of [bytes], in hexadecimal. */
    private fun digest(bytes: ByteArray): String =
        java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))

    /** Runs [block] in one transaction of [service], or directly without one. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun <T> run(request: RequestContext, block: suspend () -> T): T {
        val service = service ?: return block()
        return service.required { block() }
    }
}
