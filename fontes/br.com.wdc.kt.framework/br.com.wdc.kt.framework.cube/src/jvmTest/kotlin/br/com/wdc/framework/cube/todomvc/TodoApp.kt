package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.framework.cube.todomvc.support.FakeClock
import br.com.wdc.framework.cube.todomvc.support.FakeServer
import br.com.wdc.framework.cube.todomvc.support.Faults
import java.util.concurrent.atomic.AtomicLong

/**
 * TodoMVC with several lists, on the Cube. The root of the place tree ([TodoRoot]) shows the page frame ([AppScope]):
 * going to the root goes on to the lists, or to the login with no session.
 */
class TodoApp(val clock: FakeClock, val server: FakeServer) : CubeApplication(PLACES) {

    /** The page frame, which the host draws; the root presenter ([TodoRoot]) shows it. */
    val scope = AppScope()

    val faults = Faults()
    val session = Session()

    /**
     * The list starts its load at once, inside the navigation, instead of once it is accepted: a load that may be
     * answered after a navigation that failed, which only the token protects.
     */
    var loadsAtOnce = false

    /**
     * The list starts and stops its timers at once, inside the navigation, instead of once it is accepted: what an
     * application written before `afterCommit` does, which an `UndoProbe` shows.
     */
    var timersAtOnce = false

    /** Told of every history update: the browser. */
    var historyListener: () -> Unit = {}

    /** Where the tokens of the loads come from: never brought back, so a token is never given twice. */
    private val loadTokens = AtomicLong()

    /** The unexpected failures alerted, for the tests. */
    val alerted = ArrayList<Throwable>()

    /**
     * Navigates to [address], noting the place it names on the intent: a step only sees its own place, and the login
     * sends the user back to the one asked for (R8). A redirect keeps the note.
     */
    suspend fun go(address: String): Boolean {
        val intent = CubeIntent.parse(address)
        intent.setAttribute(TARGET, intent.place?.placeName ?: "")
        return flip(intent)
    }

    /** The address the navigation in transit goes to: where the login sends the user back (R8). */
    fun targetAddress(intent: CubeIntent): String {
        val target = intent.getAttribute(TARGET) as String? ?: RootKeys.PLACE.placeName
        val query = intent.toString().substringAfter('?', "")
        return if (query.isEmpty()) target else "$target?$query"
    }

    /** Runs what the list does to its timers: once the navigation is accepted, or at once ([timersAtOnce]). */
    fun timers(effect: () -> Unit) {
        if (timersAtOnce) effect() else afterCommit(effect)
    }

    fun nextLoadToken(): Long = loadTokens.incrementAndGet()

    /** A notice for the user, from any presenter (R9). */
    fun notice(text: String) {
        scope.notice = text
        scope.noticeSeq += 1
    }

    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        alerted += e
        scope.errorSeq += 1
    }

    override fun updateHistory() {
        faults.checkHistory()
        historyListener()
    }

    /** The place shown; `null` before the first navigation is accepted. */
    val currentPlace: CubePlace? get() = getLastPlace()

    fun listPresenter(): ListPresenter? = getPresenter(ListKeys.PLACE.id) as ListPresenter?

    fun presenterCount(): Int {
        var count = 0
        forEachPresenter { count++ }
        return count
    }

    companion object {
        /** Every place an address can name. */
        val PLACES = listOf(RootKeys.PLACE, LoginKeys.PLACE, ListsKeys.PLACE, ListKeys.PLACE, TodoKeys.PLACE)

        internal const val TARGET = "todo-target"
    }
}

/** The root of the place tree: it shows the page frame and, alone, goes on to the lists, or to the login. */
class TodoRoot(app: TodoApp) : AbstractCubePresenter<TodoApp, AppScope>(app, app.scope) {

    private val contentSlot = ScopeSlot { scope.content = it }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        if (deepest) {
            if (app.session.isValid(app.clock.now)) {
                ListsKeys(app, intent).flip()
            } else {
                LoginKeys(app, intent).flip()
            }
            return false
        }
        RootKeys(app, intent).parentSlot = contentSlot
        app.faults.checkApply("app")
        return true
    }
}

/** The user's session: it lasts [TTL] from the sign-in (R8). */
class Session {

    private var user: String? = null
    private var expiresAt = 0L

    fun signIn(user: String, now: Long) {
        this.user = user
        this.expiresAt = now + TTL
    }

    /** Ends it from now on: what a server's expiry looks like to the client. */
    fun expire(now: Long) {
        this.expiresAt = now
    }

    fun isValid(now: Long): Boolean = user != null && now < expiresAt

    companion object {
        const val TTL = 30 * 60_000L
    }
}
