package br.com.wdc.framework.api.server

import kotlin.coroutines.cancellation.CancellationException
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import kotlin.time.TimeSource

/**
 * Runs actions in the server's process, for the caller [caller] gives at each call — the application's signed-in
 * user. The server's own presenters (a remote view) hold one. The action's outcome is made by its contract, as over
 * REST, with the headers its implementation added and both times measured here.
 *
 * The action and the answer pass as they are, with no copy. With [throughCodecs], both go through the contract first,
 * as over REST — the action into its request and back, the answer through its codec —: a test runs in the process and
 * still proves them.
 */
class LocalActionRunner<P : Any>(
    private val invoker: ApiInvoker<P>,
    private val throughCodecs: Boolean = false,
    private val caller: () -> P?,
) : ActionRunner {

    override suspend fun <O> run(action: ApiAction<O>): O {
        @Suppress("UNCHECKED_CAST")
        val contract = action.contract as ActionContract<ApiAction<O>, Any?, O>
        val start = TimeSource.Monotonic.markNow()
        val received = if (throughCodecs) copy(contract, action) else action
        val answer = invoker.invoke(contract, received, callerOf(contract), clientAddress = null)
        val body = if (throughCodecs) copyAnswer(contract, answer.body) else answer.body
        return contract.outcome(ApiReply(body, ApiTiming(answer.time, start.elapsedNow()), answer.headers))
    }

    /**
     * Who calls, asked only for an action that is not public; what goes wrong finding out (a database that cannot be
     * reached) is answered as the action's own failure would be.
     */
    private fun callerOf(contract: ActionContract<*, *, *>): P? {
        if (contract.public) return null
        return try {
            caller()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw invoker.failureOf(contract, e)
        }
    }

    private fun <O> copy(contract: ActionContract<ApiAction<O>, Any?, O>, action: ApiAction<O>): ApiAction<O> {
        val request = ActionRequest()
        contract.write(request, action)
        // as the server reads it: the values as text, the body as JSON
        val received = ActionRequest()
        request.path.forEach { (name, value) -> received.pathValue(name, value) }
        request.query.forEach { (name, value) -> received.queryValue(name, value) }
        received.bodyJson = request.bodyJson
        return contract.read(received)
    }

    private fun copyAnswer(contract: ActionContract<*, Any?, *>, body: Any?): Any? {
        if (contract.answer.bytes || contract.answer.void || body == null) return body
        val out = JsonStreamWriter()
        contract.answer.codec.write(out, body)
        return contract.answer.codec.read(JsonStreamReader(out.result()))
    }
}
