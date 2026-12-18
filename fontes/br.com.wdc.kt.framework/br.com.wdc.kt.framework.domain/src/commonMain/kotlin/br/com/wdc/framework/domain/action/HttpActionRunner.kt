package br.com.wdc.framework.domain.action

import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.commons.serialization.SerializationToken
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.domain.exception.UnauthenticatedException

/**
 * How a client sends an action to the server: one JSON `POST`. The application implements it over its HTTP client,
 * which knows the session — the token, its renewal when the server refuses it, the id of each call.
 */
interface ActionTransport {

    /**
     * Sends [body] to [path] and suspends until the server answers, whatever the status. With [public], the call goes
     * without the session. Throws only when no answer came (connection refused, timeout): it is then unknown what the
     * server did.
     *
     * A call repeated by the transport — on a renewed token, say — keeps its id, so the server carries a command out
     * once.
     */
    suspend fun post(path: String, body: String, public: Boolean): ActionAnswer
}

/** The server's answer to an action: the status and the body as it came. */
class ActionAnswer(val status: Int, val body: String) {
    val ok: Boolean get() = status in 200..299
}

/**
 * Runs actions on a server: `POST <basePath><action.path>` with the request as the body, through [transport].
 *
 * A failure comes back as the exception the server threw: a failure the action declares ([Action.errors]) as an
 * [ActionException] with that [ActionError]; the others by status — 400 [InvalidRequestException], 401
 * [UnauthenticatedException], 403 [AccessDeniedException], 404 [NotFoundException], 409
 * [TransactionConflictException], 429 [TooManyRequestsException], any other [BusinessException]. The message of these
 * starts with `HTTP <status>`.
 */
class HttpActionRunner(
    private val transport: ActionTransport,
    private val basePath: String = DEFAULT_BASE_PATH,
) : ActionRunner {

    override suspend fun <Q, R> run(action: Action<Q, R>, request: Q): R {
        val out = JsonStreamWriter()
        action.request.write(out, request)
        val answer = transport.post(basePath + action.path, out.result(), action.public)
        if (!answer.ok) throw failure(action, answer)
        return try {
            action.response.read(JsonStreamReader(answer.body))
        } catch (e: InvalidRequestException) {
            // what a codec says of a request it cannot read is, of an answer, the server's fault, not the caller's
            throw BusinessException("The answer of ${action.path} is not what the action declares: ${e.message}", e)
        } catch (e: IllegalStateException) {
            throw BusinessException("The answer of ${action.path} is not what the action declares: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw BusinessException("The answer of ${action.path} is not what the action declares: ${e.message}", e)
        }
    }

    private fun failure(action: Action<*, *>, answer: ActionAnswer): RuntimeException {
        val (code, error) = readError(answer.body)
        val declared = code?.let { action.error(it) }?.takeIf { it.status == answer.status }
        if (declared != null) return ActionException(declared, error)

        val message = if (error.isNullOrEmpty()) "HTTP ${answer.status}" else "HTTP ${answer.status}: $error"
        return when (answer.status) {
            400 -> InvalidRequestException(message)
            401 -> UnauthenticatedException(message)
            403 -> AccessDeniedException(message)
            404 -> NotFoundException(message)
            409 -> TransactionConflictException(message)
            429 -> TooManyRequestsException(message)
            else -> BusinessException(message)
        }
    }

    /** The `code` and `error` of an error body; whatever it is not an object with them gives nulls. */
    private fun readError(body: String): Pair<String?, String?> = try {
        val input = JsonStreamReader(body)
        var code: String? = null
        var error: String? = null
        input.beginObject()
        while (input.hasNext()) {
            val name = input.nextName()
            when {
                input.peek() != SerializationToken.STRING -> input.skipValue()
                name == "code" -> code = input.nextString()
                name == "error" -> error = input.nextString()
                else -> input.skipValue()
            }
        }
        input.endObject()
        code to error
    } catch (e: RuntimeException) {
        null to body.takeIf { it.isNotBlank() }
    }

    companion object {
        /** Where the server's actions are, unless said otherwise. */
        const val DEFAULT_BASE_PATH = "/api/action"
    }
}
