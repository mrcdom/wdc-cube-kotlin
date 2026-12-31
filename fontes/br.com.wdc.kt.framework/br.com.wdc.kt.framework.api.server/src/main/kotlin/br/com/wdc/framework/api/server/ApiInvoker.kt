package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.security.SecurityContext
import br.com.wdc.framework.domain.transaction.TransactionService
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Does an action for a caller — the one path every call takes, from this process or over REST:
 *
 * 0. the caller is the user its access token names, told by its registry's [ApiAuthenticator] ([callerOf]): the one
 *    place where a token becomes a caller, for the REST routes and the runner in the process alike. Any user it
 *    tells is a caller, one without an id included: what the user may do is the implementation's to decide;
 * 1. an action that is not [ActionContract.public] without a caller is [Api.Error.SESSION_EXPIRED]; a public one runs
 *    for nobody, whoever calls it;
 * 2. the call's implementation is made by its factory ([ApiRegistry.register]), with the call's context, before any
 *    transaction; a write ([br.com.wdc.framework.api.HttpMethod.isWrite]) then runs it ([ApiCall.run]) in a
 *    transaction (`required`) of the service [transactions] gives — all of it or nothing —; a read runs it without
 *    one of its own, and so does a write whose implementation opens its own ([ApiRegistry.registerOwnTransactions]). The service is
 *    required: a write never runs outside a transaction because one was not given;
 * 3. a failure leaves as an [ApiException]: the implementation's own as it is, when the action declares it or it is
 *    one of [Api.Error] the framework answers by itself (not [Api.Error.declaredByTheAction]) — any other is the
 *    server's mistake, logged and [Api.Error.INTERNAL] —; the
 *    domain's turned into the item of [Api.Error] it means, with the item's own text — an access the domain refuses
 *    is [Api.Error.FORBIDDEN], a request it refuses [Api.Error.INVALID_INPUT] (the one that keeps the domain's
 *    detail) —; the data out of reach ([DatabaseOutage]) is [Api.Error.UNAVAILABLE]; anything else is
 *    [Api.Error.INTERNAL], with the detail only in the log.
 *
 * The invoker is the only one that opens a transaction for an action, served over REST as well: the route opens
 * none, so an implementation that opens its own ([ApiRegistry.registerOwnTransactions]) runs in none, whoever calls it. The registry makes
 * it when it starts ([ApiRegistry.requireExactly]) and hands it out ([ApiRegistry.invoker]).
 */
class ApiInvoker internal constructor(
    private val transactions: () -> TransactionService,
    private val authenticator: ApiAuthenticator,
    private val implementations: Map<ActionContract<*, *, *>, ApiRegistry.Entry>,
) {

    /**
     * The languages the server answers in, and its defaults: [ApiLocales.DEFAULT] until it is given its own. What makes
     * the language and the time zone of each call from what its client tells.
     */
    @Volatile
    var locales: ApiLocales = ApiLocales.DEFAULT

    /**
     * The user of [accessToken], told by its registry's [ApiAuthenticator]; `null` for no token, or one the server
     * does not know (expired, or its session ended).
     *
     * @throws ApiException the authenticator's own refusal as it is (an [Api.Error.SESSION_EXPIRED], say); for any other
     *   failure, [Api.Error.UNAVAILABLE] when the data is out of reach ([DatabaseOutage]) and [Api.Error.INTERNAL]
     *   otherwise, whose detail stays in the log. A failure of the domain is not translated as an action's would be:
     *   no action declares, for the resolving of its token, a refusal the domain makes
     */
    fun callerOf(accessToken: String?): SecurityContext? {
        if (accessToken.isNullOrBlank()) return null
        return try {
            authenticator.resolve(accessToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            throw e
        } catch (e: Throwable) {
            throw if (DatabaseOutage.isOutage(e)) {
                LOG.warn("The access token: the sessions are out of reach", e)
                ApiException(Api.Error.UNAVAILABLE, cause = e)
            } else {
                LOG.error("The access token could not be resolved", e)
                ApiException(Api.Error.INTERNAL, cause = e)
            }
        }
    }

    /** What an action answered: its body, the headers its implementation added, and the time it took. */
    class Answer(val body: Any?, val headers: Map<String, String>, val time: Duration)

    /**
     * Does [action] for [caller], the user [callerOf] told (`null` for none). [told] is the language and time zone the client told (`Accept-Language` and
     * [Api.TIME_ZONE_HEADER] over REST); [locales] makes the call's of them. What the implementation of an action that
     * reports gives ([ApiContext.progress]) goes to [progress]. The action runs at [clock], read in the call's time
     * zone: the clock of the application that runs it in its process ([LocalActionRunner]); `null` for the server's
     * ([ApiLocales.clock]).
     *
     * @throws IllegalStateException for a contract with no implementation
     */
    suspend fun invoke(
        contract: ActionContract<*, *, *>,
        action: Any?,
        caller: SecurityContext?,
        clientAddress: String?,
        told: ClientLocale = ClientLocale.UNKNOWN,
        progress: ProgressSink<Any?> = ProgressSink.none(),
        clock: Clock? = null,
    ): Answer {
        val entry = implementations[contract] ?: throw IllegalStateException("$contract has no implementation")
        val start = TimeSource.Monotonic.markNow()
        if (!contract.public && caller == null) {
            throw ApiException(Api.Error.SESSION_EXPIRED)
        }
        val resolving = locales
        val context = ApiContext(
            if (contract.public) null else caller, clientAddress, resolving.resolve(told), clock ?: resolving.clock,
            progress,
        )
        val body = try {
            // the call's own implementation, made before its transaction: a constructor reads nothing, and one that
            // refuses the call refuses it before any transaction opens
            val impl = entry.factory(context)
            // the service read here, inside: one that cannot be had is a failure of the call like any other
            val service = if (contract.method.isWrite && !entry.ownTransactions) transactions() else null
            if (service == null) impl.run(action) else service.required { impl.run(action) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw failureOf(contract, e)
        }
        return Answer(body, context.answerHeaders, start.elapsedNow())
    }

    internal fun failureOf(contract: ActionContract<*, *, *>, e: Throwable): ApiException {
        val failure = translated(contract.toString(), e)
        val error = failure.error
        if (error in contract.errors || (error is Api.Error && !error.declaredByTheAction)) return failure
        // a failure the action does not declare is the server's mistake: the client is told it as one
        LOG.error("$contract answered ${failure.code}, which it does not declare", e)
        return ApiException(Api.Error.INTERNAL, cause = e)
    }

    /** [e] as the [ApiException] it means; [what] names what failed, for the log. */
    internal fun translated(what: String, e: Throwable): ApiException = when (e) {
        is ApiException -> e
        // the domain's failures go with the item's own text: the domain's may tell what the caller may not know. Only a
        // request it refuses keeps its detail, which says what to change in it. The domain's text goes to the log
        is AccessDeniedException -> refused(what, e, ApiException(Api.Error.FORBIDDEN, cause = e))
        is TooManyRequestsException -> refused(
            what, e,
            ApiException(
                Api.Error.TOO_MANY_REQUESTS,
                params = e.retryAfterSeconds?.let { mapOf("seconds" to it.toString()) } ?: emptyMap(),
                cause = e,
            ),
        )
        is NotFoundException -> refused(what, e, ApiException(Api.Error.NOT_FOUND, cause = e))
        // the domain's detail says what to correct; with none, the code's own text
        is InvalidRequestException ->
            refused(what, e, ApiException(Api.Error.INVALID_INPUT, e.message?.takeIf { it.isNotBlank() }, cause = e))
        else -> if (DatabaseOutage.isOutage(e)) {
            LOG.warn("$what: the data is out of reach", e)
            ApiException(Api.Error.UNAVAILABLE, cause = e)
        } else {
            LOG.error("$what failed", e)
            ApiException(Api.Error.INTERNAL, cause = e)
        }
    }

    /** A request the domain refused: a warning with its reason, without the stack, which says nothing more. */
    private fun refused(what: String, e: Throwable, failure: ApiException): ApiException {
        LOG.warn("$what: ${e.message}")
        return failure
    }

    private companion object {
        val LOG = Log.getLogger("ApiInvoker")
    }
}
