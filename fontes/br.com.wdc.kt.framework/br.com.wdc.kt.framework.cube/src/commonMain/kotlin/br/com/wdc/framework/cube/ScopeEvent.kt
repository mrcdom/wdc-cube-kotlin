package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlin.concurrent.Volatile

/**
 * An action of a scope, declared in its field with its event code and the values it reads from the form data a remote
 * view sends ([FormParam]): `val onOpenProduct = eventOf(1, FormParam.asLong("p.productId"))` ([Scope.event],
 * [Scope.eventOf], [Scope.eventOf2]). The declaration is the whole contract with the client. The presenter binds it to
 * what it does, once (`scope.onOpenProduct.bind { onOpenProduct(it) }`, in [AbstractPresenter]), which guards it; a
 * presenter that is released unbinds it. For a view it is an action like any other: `scope.onOpenProduct(id)`.
 *
 * An event nobody bound does nothing when a view calls it, and is the client's mistake when a remote view fires it
 * ([ClientInputException]). What it carries is never logged: it may be a password.
 */
sealed class ScopeEvent(
    internal val owner: Scope,
    /** The event code, unique in the scope. */
    val code: Int,
    /** The values it reads from the form data, in the order it takes them. */
    val formParams: List<FormParam<*>>,
    /**
     * Whether a remote view fires it without the user (a size it measured, say): its request is not the user's, so the
     * page is not busy while it runs and does not hold the user's clicks. The generated contract sends it with
     * `submitSilent`.
     */
    val silent: Boolean = false,
) {
    /** Whether a presenter bound it. */
    abstract val isBound: Boolean

    /**
     * Runs the event a remote view fired, reading its values from [formData] before its body's guard runs: what the
     * client got wrong is a [ClientInputException], never a failure of the presenter. The body is read once: an
     * unbinding that comes meanwhile does not leave the event half run.
     */
    internal abstract suspend fun dispatch(formData: Map<String, Any?>)

    internal fun notBoundForTheClient(): Nothing =
        throw ClientInputException("${owner::class.simpleName}: event code $code is not bound")

    internal fun <T> read(param: FormParam<T>, formData: Map<String, Any?>): T = param.read(formData, owner.application)

    /** Refuses a second binding: the event's body is the presenter's, and nobody else's. */
    internal fun checkNotBound() {
        check(!isBound) { "${owner::class.simpleName}: event code $code is bound twice" }
    }

    /** A view called an event nobody bound: nothing runs. The values are not logged (a password, for one). */
    internal fun notBound() {
        LOG.debug("{}: event code {} not bound", owner::class.simpleName, code)
    }

    private companion object {
        val LOG = Log.getLogger("ScopeEvent")
    }
}

/** An event with no values: `val onBuy = event(1)` in the scope, `scope.onBuy.bind { onBuy() }` in the presenter. */
class Event internal constructor(owner: Scope, code: Int, silent: Boolean = false) :
    ScopeEvent(owner, code, emptyList(), silent), Action {
    @Volatile
    private var body: (suspend () -> Unit)? = null

    override val isBound: Boolean get() = body != null

    internal fun bindBody(body: suspend () -> Unit) {
        checkNotBound()
        this.body = body
    }

    internal fun unbindBody(body: suspend () -> Unit) {
        if (this.body === body) this.body = null
    }

    override suspend fun invoke() {
        body?.invoke() ?: notBound()
    }

    override suspend fun dispatch(formData: Map<String, Any?>) {
        val body = body ?: notBoundForTheClient()
        body()
    }
}

/** An event with one value: `val onAddToCart = eventOf(2, FormParam.asInt("p.quantity"))`. */
class EventOf<T> internal constructor(owner: Scope, code: Int, private val param: FormParam<T>, silent: Boolean = false) :
    ScopeEvent(owner, code, listOf(param), silent), ActionOf<T> {
    @Volatile
    private var body: (suspend (T) -> Unit)? = null

    override val isBound: Boolean get() = body != null

    internal fun bindBody(body: suspend (T) -> Unit) {
        checkNotBound()
        this.body = body
    }

    internal fun unbindBody(body: suspend (T) -> Unit) {
        if (this.body === body) this.body = null
    }

    override suspend fun invoke(value: T) {
        body?.invoke(value) ?: notBound()
    }

    override suspend fun dispatch(formData: Map<String, Any?>) {
        val body = body ?: notBoundForTheClient()
        body(read(param, formData))
    }
}

/** An event with two values: `val onEnter = eventOf2(1, FormParam.asString("p.userName"), FormParam.ciphered("p.password"))`. */
class EventOf2<T, U> internal constructor(
    owner: Scope,
    code: Int,
    private val first: FormParam<T>,
    private val second: FormParam<U>,
    silent: Boolean = false,
) : ScopeEvent(owner, code, listOf(first, second), silent), ActionOf2<T, U> {
    @Volatile
    private var body: (suspend (T, U) -> Unit)? = null

    override val isBound: Boolean get() = body != null

    internal fun bindBody(body: suspend (T, U) -> Unit) {
        checkNotBound()
        this.body = body
    }

    internal fun unbindBody(body: suspend (T, U) -> Unit) {
        if (this.body === body) this.body = null
    }

    override suspend fun invoke(first: T, second: U) {
        body?.invoke(first, second) ?: notBound()
    }

    override suspend fun dispatch(formData: Map<String, Any?>) {
        val body = body ?: notBoundForTheClient()
        body(read(first, formData), read(second, formData))
    }
}

/** An event with three values, as [EventOf2]. */
class EventOf3<T, U, V> internal constructor(
    owner: Scope,
    code: Int,
    private val first: FormParam<T>,
    private val second: FormParam<U>,
    private val third: FormParam<V>,
    silent: Boolean = false,
) : ScopeEvent(owner, code, listOf(first, second, third), silent), ActionOf3<T, U, V> {
    @Volatile
    private var body: (suspend (T, U, V) -> Unit)? = null

    override val isBound: Boolean get() = body != null

    internal fun bindBody(body: suspend (T, U, V) -> Unit) {
        checkNotBound()
        this.body = body
    }

    internal fun unbindBody(body: suspend (T, U, V) -> Unit) {
        if (this.body === body) this.body = null
    }

    override suspend fun invoke(first: T, second: U, third: V) {
        body?.invoke(first, second, third) ?: notBound()
    }

    override suspend fun dispatch(formData: Map<String, Any?>) {
        val body = body ?: notBoundForTheClient()
        body(read(first, formData), read(second, formData), read(third, formData))
    }
}

/**
 * The event a form field that goes at once goes as ([Scope.liveField]): silent, bound to the field for good, with the
 * value the view wrote. The view contract names it by the field; it is no event of the scope's own.
 */
internal class FieldEvent<T>(
    owner: Scope,
    code: Int,
    private val param: FormParam<T>,
    private val input: suspend (T) -> Unit,
) : ScopeEvent(owner, code, listOf(param), silent = true) {

    override val isBound: Boolean get() = true

    override suspend fun dispatch(formData: Map<String, Any?>) {
        input(read(param, formData))
    }
}
