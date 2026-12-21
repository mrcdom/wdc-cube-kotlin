package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.domain.transaction.TransactionService
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Does an action for a caller — the one path every call takes, from this process or over REST:
 *
 * 1. an action that is not [ActionContract.public] without a caller is [Api.Error.SESSION_EXPIRED]; a public one runs
 *    for nobody, whoever calls it;
 * 2. a write ([br.com.wdc.framework.api.HttpMethod.writes]) runs in a transaction (`required`) of the service
 *    [transactions] gives — all of it or nothing —; a read runs without one of its own, and so does a write whose
 *    implementation opens its own (`ownTransactions`, [ApiRegistry.on]). Without a service (a test with no
 *    persistence), it runs directly;
 * 3. a failure leaves as an [ApiException]: the implementation's own as it is, when the action declares it or it is
 *    one of [Api.Error] — one it does not declare is the server's mistake, logged and [Api.Error.INTERNAL] —; the
 *    domain's turned into the item of [Api.Error] it means — the database out of reach is [Api.Error.UNAVAILABLE], an
 *    access the domain refuses [Api.Error.FORBIDDEN], a request it refuses [Api.Error.INVALID_INPUT] —; anything else
 *    is [Api.Error.INTERNAL], with the detail only in the log.
 *
 * Served over REST, a write runs in the request's transaction, and [transactions] must give the same service as the
 * API's, so the invoker's joins it.
 */
class ApiInvoker<P : Any>(
    private val registry: ApiRegistry<P>,
    private val transactions: () -> TransactionService? = { null },
) {
    /** The contracts it does. */
    val contracts: List<ActionContract<*, *, *>> get() = registry.contracts

    /** [ApiRegistry.requireExactly] of the registry: what is served is what is done. */
    fun requireExactly(declared: Collection<ActionContract<*, *, *>>) = registry.requireExactly(declared)

    /** What an action answered: its body, the headers its implementation added, and the time it took. */
    class Answer(val body: Any?, val headers: Map<String, String>, val time: Duration)

    suspend fun invoke(contract: ActionContract<*, *, *>, action: Any?, caller: P?, clientAddress: String?): Answer {
        val entry = registry.entry(contract)
        val start = TimeSource.Monotonic.markNow()
        if (!contract.public && caller == null) {
            throw ApiException(Api.Error.SESSION_EXPIRED, "$contract needs a signed-in user")
        }
        val context = ApiContext(if (contract.public) null else caller, clientAddress)
        val service = if (contract.method.writes && !entry.ownTransactions) transactions() else null
        val body = try {
            if (service == null) entry.impl(context, action) else service.required { entry.impl(context, action) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw failureOf(contract, e)
        }
        return Answer(body, context.answerHeaders, start.elapsedNow())
    }

    internal fun failureOf(contract: ActionContract<*, *, *>, e: Throwable): ApiException = when (e) {
        is ApiException -> if (e.error is Api.Error || e.error in contract.errors) e else {
            // a failure the action does not declare is the server's mistake: the client is told it as one
            LOG.error("$contract answered ${e.code}, which it does not declare", e)
            ApiException(Api.Error.INTERNAL, cause = e)
        }
        is OfflineException -> ApiException(Api.Error.UNAVAILABLE, cause = e)
        is AccessDeniedException -> ApiException(Api.Error.FORBIDDEN, e.message, cause = e)
        is UnauthenticatedException -> ApiException(Api.Error.SESSION_EXPIRED, e.message, cause = e)
        is TooManyRequestsException -> ApiException(
            Api.Error.TOO_MANY_REQUESTS, e.message,
            e.retryAfterSeconds?.let { mapOf("seconds" to it.toString()) } ?: emptyMap(), e,
        )
        is NotFoundException -> ApiException(Api.Error.NOT_FOUND, e.message, cause = e)
        is InvalidRequestException -> ApiException(Api.Error.INVALID_INPUT, e.message, cause = e)
        else -> {
            LOG.error("$contract failed", e)
            ApiException(Api.Error.INTERNAL, cause = e)
        }
    }

    private companion object {
        val LOG = Log.getLogger("ApiInvoker")
    }
}
