package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A load runs off the turn of the actions, and its answer comes in a turn of its own (ADR 0050). */
class DeliveryTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
    }

    class ListScope : Scope() {
        var rows: List<String> by prop(emptyList())
        var failure: String? by prop(null)
    }

    private class App : CubeApplication(listOf(ROOT, LIST, OTHER)) {
        val scope = RootScope()

        /** Where the calls run: the test's own scope, so that `runCurrent` moves them. */
        lateinit var offTurn: CoroutineScope

        /** Run by the list at the start of its applyParameters. */
        var onApply: (ListPresenter) -> Unit = {}

        /** The list's applyParameters fails after [onApply]. */
        var listFails = false

        val alerts = mutableListOf<String?>()

        /** How many times every counted load was answered. */
        var settled = 0

        override fun deliveriesSettled() {
            settled++
        }

        override fun startOffTurn(call: suspend () -> Unit) {
            offTurn.launch { call() }
        }

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += e.message
        }
    }

    private class ListPresenter(app: App) : AbstractCubePresenter<App, ListScope>(app, ListScope()) {
        val load = delivery<List<String>>(failed = { scope.failure = it.message }) { scope.rows = it }

        /** With the default failure: it goes on as an action's would. */
        val plain = delivery<String> { scope.rows = listOf(it) }

        /** A load that only completes the screen. */
        val extra = delivery<String> { scope.rows = listOf(it) }.complementary()

        /** An answer its handler cannot take. */
        val picky = delivery<String> { throw IllegalArgumentException("cannot show $it") }

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.onApply(this)
            if (app.listFails) throw IllegalStateException("list failed")
            app.scope.content = scope
            return true
        }
    }

    private class Other(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.scope.content = scope
            return true
        }
    }

    private companion object {
        val ROOT = CubePlace.root("delivery") { app: App -> TestRoot(app, app.scope) }
        val LIST = ROOT.child("delivery-list") { app: App -> ListPresenter(app) }
        val OTHER = ROOT.child("delivery-other") { app: App -> Other(app) }
    }

    private val App.list: ListPresenter get() = getPresenter(LIST.id) as ListPresenter

    private suspend fun CoroutineScope.appAtTheList(): App {
        val app = App()
        app.offTurn = this
        assertTrue(app.flip(LIST))
        return app
    }

    @Test
    fun aStartInANavigation_waitsForItsCommit_andAFailedNavigationStartsNothing() = runTest {
        val app = App()
        app.offTurn = this
        var calls = 0
        app.onApply = { list -> list.load.start { calls++; listOf("a") } }
        app.listFails = true

        assertFailsWith<IllegalStateException> { app.flip(LIST) }
        runCurrent()
        assertEquals(0, calls, "a navigation that fails starts nothing")

        app.listFails = false
        assertTrue(app.flip(LIST))
        runCurrent()
        assertEquals(1, calls)
        assertEquals(listOf("a"), app.list.scope.rows)
    }

    @Test
    fun aComplementaryLoad_isNotCounted_andIsStillAnswered() = runTest {
        val app = appAtTheList()
        val counted = CompletableDeferred<List<String>>()
        val complementary = CompletableDeferred<String>()

        app.list.load.start { counted.await() }
        app.list.extra.start { complementary.await() }
        runCurrent()
        assertEquals(1, app.deliveriesPending, "only the load the screen waits for")

        counted.complete(listOf("a"))
        runCurrent()
        assertEquals(0, app.deliveriesPending)
        assertEquals(1, app.settled, "settled once the counted load is answered")
        complementary.complete("b")
        runCurrent()
        assertEquals(listOf("b"), app.list.scope.rows, "the complementary answer is applied as any other")
        assertEquals(0, app.deliveriesPending)
        assertEquals(1, app.settled, "not again for the complementary one")
    }

    @Test
    fun aFailedNavigation_startsNeitherACountedNorAComplementaryLoad() = runTest {
        val app = App()
        app.offTurn = this
        var calls = 0
        app.onApply = { list ->
            list.load.start { calls++; listOf("a") }
            list.extra.start { calls++; "b" }
        }
        app.listFails = true

        assertFailsWith<IllegalStateException> { app.flip(LIST) }
        runCurrent()
        assertEquals(0, calls)
        assertEquals(0, app.deliveriesPending)
    }

    @Test
    fun theCallRunsWhileAnActionHoldsTheTurn_andItsAnswerWaitsForTheTurn() = runTest {
        val app = appAtTheList()
        val gate = CompletableDeferred<Unit>()
        launch { app.runAction { gate.await() } }
        runCurrent()
        var called = false

        app.list.load.start { called = true; listOf("b") }
        runCurrent()

        assertTrue(called, "the call does not wait for the action")
        assertEquals(emptyList(), app.list.scope.rows, "the answer does")
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("b"), app.list.scope.rows)
    }

    @Test
    fun onlyTheLastStart_isApplied_andCancelDropsTheAnswers() = runTest {
        val app = appAtTheList()
        val first = CompletableDeferred<List<String>>()
        val second = CompletableDeferred<List<String>>()

        app.list.load.start { first.await() }
        app.list.load.start { second.await() }
        runCurrent()
        second.complete(listOf("page 2"))
        runCurrent()
        first.complete(listOf("page 1"))
        runCurrent()
        assertEquals(listOf("page 2"), app.list.scope.rows, "the page asked last, not the one that came last")

        val third = CompletableDeferred<List<String>>()
        app.list.load.start { third.await() }
        app.list.load.cancel()
        third.complete(listOf("page 3"))
        runCurrent()
        assertEquals(listOf("page 2"), app.list.scope.rows)
    }

    // :: Inside a navigation

    /** An application at the list, with a load of page 2 on its way, answered when [answer] is completed. */
    private suspend fun CoroutineScope.appWithALoadOnItsWay(answer: CompletableDeferred<List<String>>): App {
        val app = appAtTheList()
        app.list.load.start { answer.await() }
        return app
    }

    private suspend fun App.failToGo(onApply: (ListPresenter) -> Unit) {
        this.onApply = onApply
        listFails = true
        assertFailsWith<IllegalStateException> { flip(LIST) }
        listFails = false
    }

    private suspend fun App.go(onApply: (ListPresenter) -> Unit) {
        this.onApply = onApply
        assertTrue(flip(LIST))
    }

    @Test
    fun aFailedNavigationThatStartsTheSameDelivery_leavesTheLoadOnItsWay() = runTest {
        val answer = CompletableDeferred<List<String>>()
        val app = appWithALoadOnItsWay(answer)
        var called = false

        app.failToGo { list -> list.load.start { called = true; listOf("page 3") } }
        answer.complete(listOf("page 2"))
        runCurrent()

        assertFalse(called, "the failed navigation started nothing")
        assertEquals(listOf("page 2"), app.list.scope.rows)
        assertEquals(0, app.deliveriesPending)
    }

    @Test
    fun aFailedNavigationThatCancelsTheDelivery_leavesTheLoadOnItsWay() = runTest {
        val answer = CompletableDeferred<List<String>>()
        val app = appWithALoadOnItsWay(answer)

        app.failToGo { list -> list.load.cancel() }
        answer.complete(listOf("page 2"))
        runCurrent()

        assertEquals(listOf("page 2"), app.list.scope.rows)
    }

    /** A piece of the list that gives up the list's load, and asks for another, when it leaves. */
    private class LeavingPart(private val list: ListPresenter, private val started: () -> Unit) :
        ChildPresenter<App, ListPresenter, EmptyScope>(list, EmptyScope()) {
        override fun release() {
            list.load.cancel()
            list.load.start { started(); listOf("what the part left") }
        }
    }

    @Test
    fun whatAFailedNavigationMade_givesUpNoLoad_norStartsOne_asItLeaves() = runTest {
        val answer = CompletableDeferred<List<String>>()
        val app = appWithALoadOnItsWay(answer)
        var called = false

        app.failToGo { list -> LeavingPart(list) { called = true } }
        runCurrent()
        assertFalse(called, "nothing started on the way back")
        answer.complete(listOf("page 2"))
        runCurrent()

        assertEquals(listOf("page 2"), app.list.scope.rows)
        assertEquals(0, app.deliveriesPending)
    }

    @Test
    fun anAcceptedNavigationThatStartsTheSameDelivery_makesTheLoadOnItsWayStale() = runTest {
        val answer = CompletableDeferred<List<String>>()
        val app = appWithALoadOnItsWay(answer)
        val next = CompletableDeferred<List<String>>()

        app.failToGo { list -> list.load.start { listOf("page 3") } }
        app.go { list -> list.load.start { next.await() } }
        answer.complete(listOf("page 2"))
        runCurrent()
        assertEquals(emptyList(), app.list.scope.rows)
        next.complete(listOf("page 4"))
        runCurrent()

        assertEquals(listOf("page 4"), app.list.scope.rows)
    }

    @Test
    fun anAcceptedNavigationThatCancelsTheDelivery_makesTheLoadOnItsWayStale() = runTest {
        val answer = CompletableDeferred<List<String>>()
        val app = appWithALoadOnItsWay(answer)

        app.go { list -> list.load.cancel() }
        answer.complete(listOf("page 2"))
        runCurrent()

        assertEquals(emptyList(), app.list.scope.rows)
    }

    @Test
    fun ofSeveralStartsInOneNavigation_onlyTheLastRuns_andNoneWhenACancelFollows() = runTest {
        val app = appAtTheList()
        val called = mutableListOf<String>()

        app.go { list ->
            list.load.start { called += "page 1"; listOf("page 1") }
            list.load.start { called += "page 2"; listOf("page 2") }
        }
        runCurrent()
        assertEquals(listOf("page 2"), called, "one call, for the page asked last")
        assertEquals(listOf("page 2"), app.list.scope.rows)

        app.go { list ->
            list.load.start { called += "page 3"; listOf("page 3") }
            list.load.cancel()
        }
        runCurrent()
        assertEquals(listOf("page 2"), called, "given up before it started")
        assertEquals(0, app.deliveriesPending)
    }

    @Test
    fun aReleasedPresenter_getsNoAnswer() = runTest {
        val app = appAtTheList()
        val list = app.list
        val answer = CompletableDeferred<List<String>>()
        list.load.start { answer.await() }
        runCurrent()

        assertTrue(app.flip(OTHER))
        answer.complete(listOf("late"))
        runCurrent()

        assertEquals(emptyList(), list.scope.rows)
        assertEquals(emptyList(), app.alerts)
    }

    @Test
    fun atMostFourCalls_runAtOnce() = runTest {
        val app = appAtTheList()
        val gate = CompletableDeferred<Unit>()
        var running = 0
        var most = 0
        var ran = 0

        repeat(6) {
            app.list.load.start {
                running++
                most = maxOf(most, running)
                gate.await()
                running--
                ran++
                emptyList()
            }
        }
        runCurrent()

        assertEquals(CubeApplication.MAX_DELIVERIES_RUNNING, running)
        gate.complete(Unit)
        runCurrent()
        assertEquals(6, ran, "the others ran once a call was done")
        assertEquals(CubeApplication.MAX_DELIVERIES_RUNNING, most)
    }

    @Test
    fun aFailure_goesToTheFailedHandler_andByDefaultToTheAlert() = runTest {
        val app = appAtTheList()

        app.list.load.start { throw IllegalStateException("offline") }
        app.list.plain.start { throw IllegalStateException("broken") }
        runCurrent()

        assertEquals("offline", app.list.scope.failure)
        assertEquals(listOf<String?>("broken"), app.alerts)
    }

    @Test
    fun aFailureOfTheHandler_goesToTheAlert() = runTest {
        val app = appAtTheList()

        app.list.picky.start { "x" }
        runCurrent()

        assertEquals(listOf<String?>("cannot show x"), app.alerts)
    }

    @Test
    fun anApplicationReleased_appliesNoAnswer() = runTest {
        val app = appAtTheList()
        val list = app.list
        val answer = CompletableDeferred<List<String>>()
        list.load.start { answer.await() }
        runCurrent()

        app.release()
        answer.complete(listOf("late"))
        runCurrent()

        assertEquals(emptyList(), list.scope.rows)
    }

    @Test
    fun releasingTheApplication_stopsTheCallsItLaunchedElsewhere_andStartsNoneAfter() = runTest {
        // the calls run in the test's scope, not the application's own, as an application that launches them on its
        // presenters' scope does
        val app = appAtTheList()
        val list = app.list
        var stopped = false
        var calls = 0
        list.load.start {
            try {
                CompletableDeferred<List<String>>().await()
            } finally {
                stopped = true
            }
        }
        runCurrent()
        assertEquals(1, app.deliveriesPending)

        app.release()
        runCurrent()
        assertTrue(stopped, "the call running was cancelled")
        assertEquals(0, app.deliveriesPending)

        list.load.start { calls++; listOf("late") }
        runCurrent()
        assertEquals(0, calls, "nothing starts after the release")
        assertEquals(0, app.deliveriesPending)
    }

    @Test
    fun aCallCancelledBeforeItStarts_isSettledByTheRelease() = runTest {
        val app = appAtTheList()
        // the application launches the calls on a scope of its own, which its host cancels before the call runs
        val hostScope = CoroutineScope(coroutineContext + Job())
        app.offTurn = hostScope
        var calls = 0
        app.list.load.start { calls++; listOf("never") }
        assertEquals(1, app.deliveriesPending)

        hostScope.cancel()
        runCurrent()
        assertEquals(0, calls, "the call never ran, nor its own finally")

        app.release()
        assertEquals(0, app.deliveriesPending)
    }
}
