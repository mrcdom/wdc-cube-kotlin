package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActionTest {

    private class App : CubeApplication() {
        var histories = 0
        val alerts = mutableListOf<String>()

        override fun updateHistory() {
            histories++
        }

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += "$message: ${e.message}"
        }

        // stands in for a remote host's cipher: the tests check who deciphers, not the cipher
        override fun decipherClientValue(text: String): String = text.reversed()
    }

    private class ShopScope : Scope() {
        var count: Int by prop(0)
        val onAdd = event(1)
        val onSet = eventOf(2, FormParam.asInt("p.count"))
        val onMove = eventOf2(3, FormParam.asLong("p.id"), FormParam.asInt("p.to"))
        val onFail = event(4)
        val onSecret = eventOf2(5, FormParam.asString("name"), FormParam.ciphered("secret"))
        val onPlace = eventOf3(6, FormParam.asLong("p.id"), FormParam.asInt("p.row"), FormParam.asString("p.note"))
    }

    private class ShopPresenter(app: App) : AbstractCubePresenter<App, ShopScope>(app, ShopScope()) {
        val moves = mutableListOf<Pair<Long?, Int?>>()
        val secrets = mutableListOf<Pair<String?, String>>()
        val placed = mutableListOf<Triple<Long?, Int?, String?>>()

        init {
            scope.onAdd.bind { scope.count++ }
            scope.onSet.bind { scope.count = it ?: -1 }
            scope.onMove.bind { id, to -> moves += id to to }
            scope.onFail.bind { throw IllegalStateException("boom") }
            scope.onSecret.bind { name, secret -> secrets += name to secret }
            scope.onPlace.bind { id, row, note -> placed += Triple(id, row, note) }
        }
    }

    private class OwnFailurePresenter(app: App) : AbstractCubePresenter<App, ShopScope>(app, ShopScope()) {
        val failures = mutableListOf<String>()

        init {
            scope.onFail.bind { throw IllegalStateException("boom") }
        }

        override fun onActionFailure(caught: Exception) {
            failures += caught.message ?: ""
        }
    }

    @Test
    fun anAction_runsItsBody_thenRepublishesTheAddress() = runTest {
        val app = App()
        val presenter = ShopPresenter(app)
        presenter.scope.onAdd()
        presenter.scope.onSet(7)
        assertEquals(7, presenter.scope.count)
        assertEquals(2, app.histories)
    }

    @Test
    fun aFailureTheBodyDidNotHandle_goesToTheApplication_andTheAddressIsStillRepublished() = runTest {
        val app = App()
        val presenter = ShopPresenter(app)
        presenter.scope.onFail()
        assertEquals(listOf("During an action of ShopPresenter: boom"), app.alerts)
        assertEquals(1, app.histories)
    }

    @Test
    fun aRemoteEvent_runsTheActionBoundToItsCode_withTheValuesOfTheForm() = runTest {
        val presenter = ShopPresenter(App())
        presenter.scope.dispatch(1, emptyMap())
        assertEquals(1, presenter.scope.count)
        presenter.scope.dispatch(2, mapOf("p.count" to "12"))
        assertEquals(12, presenter.scope.count)
        presenter.scope.dispatch(3, mapOf("p.id" to 5, "p.to" to 2.0))
        assertEquals(listOf<Pair<Long?, Int?>>(5L to 2), presenter.moves)
        presenter.scope.dispatch(6, mapOf("p.id" to "9", "p.row" to 3, "p.note" to "top"))
        assertEquals(listOf(Triple<Long?, Int?, String?>(9L, 3, "top")), presenter.placed)
    }

    @Test
    fun aFailureOfAnEvent_goesThroughThePresentersOwnHandler() = runTest {
        val app = App()
        val presenter = OwnFailurePresenter(app)
        presenter.scope.dispatch(4, emptyMap())
        assertEquals(listOf("boom"), presenter.failures)
        assertEquals(emptyList(), app.alerts, "the presenter handled it")
    }

    @Test
    fun anUnknownCode_isAnError_notIgnored() = runTest {
        val presenter = ShopPresenter(App())
        val e = assertFailsWith<ClientInputException> { presenter.scope.dispatch(9, emptyMap()) }
        assertTrue("9" in e.message!!, e.message)
    }

    @Test
    fun aDeclaredEventNoPresenterBound_isAnError_whenTheClientSendsIt() = runTest {
        val scope = ShopScope()
        val e = assertFailsWith<ClientInputException> { scope.dispatch(1, emptyMap()) }
        assertTrue("not bound" in e.message!!, e.message)
    }

    @Test
    fun aCodeDeclaredTwice_failsWhenTheScopeIsMade() {
        class Twice : Scope() {
            val onA = event(1)
            val onB = event(1)
        }
        assertFailsWith<IllegalStateException> { Twice() }
    }

    @Test
    fun anEventBoundTwice_failsWhenBinding() {
        class Twice(app: App) : AbstractCubePresenter<App, ShopScope>(app, ShopScope()) {

            init {
                scope.onAdd.bind {}
                scope.onAdd.bind {}
            }
        }
        assertFailsWith<IllegalStateException> { Twice(App()) }
    }

    @Test
    fun aCipheredValue_isDecipheredByTheApplication_andReachesOnlyTheEvent() = runTest {
        val presenter = ShopPresenter(App())
        presenter.scope.dispatch(5, mapOf("name" to "jdoe", "secret" to "terces"))
        assertEquals(listOf<Pair<String?, String>>("jdoe" to "secret"), presenter.secrets)
    }

    @Test
    fun aCipheredValueTheClientDidNotSend_isAnError() = runTest {
        val presenter = ShopPresenter(App())
        assertFailsWith<ClientInputException> { presenter.scope.dispatch(5, mapOf("name" to "jdoe")) }
        assertEquals(emptyList(), presenter.secrets)
    }

    @Test
    fun aCipheredValue_isRefused_byAnApplicationThatTakesNone() {
        val plain = object : CubeApplication() {
            override fun updateHistory() {}
        }
        val secret = FormParam.ciphered("secret")
        // an application with no remote client never gets one: the server's mistake, not the client's
        assertFailsWith<UnsupportedOperationException> { secret.read(mapOf("secret" to "terces"), plain) }
        // read with no application: the server's mistake too
        assertFailsWith<IllegalStateException> { secret.read(mapOf("secret" to "terces")) }
    }

    private class RowScope : Scope() {
        val onRemove = event(1)
    }

    private class RowsPresenter(app: App) : AbstractCubePresenter<App, ShopScope>(app, ShopScope()) {
        val row = RowScope()
        val removed = mutableListOf<String>()

        init {
            row.onRemove.bind { removed += "row" }
            scope.onAdd.bind { removed += "add" }
        }

        fun letGo() = markReleased()
    }

    @Test
    fun aReleasedPresentersEvents_runNothing_aSegmentsIncluded() = runTest {
        val app = App()
        val presenter = RowsPresenter(app)
        val row = presenter.row
        presenter.letGo()

        row.onRemove()
        row.dispatch(1, emptyMap()) // a segment's event stays bound, and its guard runs nothing
        presenter.scope.onAdd() // the presenter's own are unbound
        assertEquals(emptyList(), presenter.removed)
        assertEquals(0, app.histories, "nothing ran, so nothing is republished")
        assertFailsWith<ClientInputException> { presenter.scope.dispatch(1, emptyMap()) }
    }

    @Test
    fun aClickThatWaitedForTheTurn_runsNothing_ifThePresenterWasReleasedMeanwhile() = runTest {
        val app = App()
        val presenter = RowsPresenter(app)
        val gate = CompletableDeferred<Unit>()
        launch { app.runAction { gate.await() } } // a navigation holds the turn
        runCurrent()
        val click = launch { presenter.row.onRemove() } // took the body, waits for the turn
        runCurrent()
        presenter.letGo()
        gate.complete(Unit)
        click.join()
        assertEquals(emptyList(), presenter.removed)
    }

    @Test
    fun sync_copiesWhatTheViewSent_beforeTheEvent() = runTest {
        val presenter = ShopPresenter(App())
        presenter.scope.onSync { presenter.scope.count = (it["count"] as String).toInt() }
        presenter.scope.sync(mapOf("count" to "4"))
        assertEquals(4, presenter.scope.count)
    }

    private class SlowPresenter(app: App) : AbstractCubePresenter<App, ShopScope>(app, ShopScope()) {
        val log = mutableListOf<String>()
        val network = CompletableDeferred<Unit>()

        init {
            // waits on "the network" between its two steps
            scope.onAdd.bind {
                log += "buy:start"
                network.await()
                log += "buy:end"
            }
            scope.onSet.bind { log += "set:$it" }
            // an action that runs another one of the same application
            scope.onMove.bind { _, _ ->
                log += "move"
                scope.onSet(1)
            }
        }
    }

    @Test
    fun anActionThatStartsWhileAnotherWaitsOnIO_runsAfterIt_notInterleaved() = runTest {
        val presenter = SlowPresenter(App())
        launch { presenter.scope.onAdd() }
        runCurrent()
        launch { presenter.scope.onSet(2) }
        runCurrent()
        assertEquals(listOf("buy:start"), presenter.log, "the second action waits")

        presenter.network.complete(Unit)
        runCurrent()
        assertEquals(listOf("buy:start", "buy:end", "set:2"), presenter.log)
    }

    @Test
    fun anActionThatRunsAnother_doesNotWaitForItself() = runTest {
        val presenter = SlowPresenter(App())
        presenter.scope.onMove(1L, 2)
        assertEquals(listOf("move", "set:1"), presenter.log)
    }

    @Test
    fun tryRunAction_runsWhenNoActionHoldsTheTurn_andTellsItDidNotWhenOneDoes() = runTest {
        val app = App()
        val calls = mutableListOf<String>()
        assertTrue(app.tryRunAction { calls += "free" })

        val release = CompletableDeferred<Unit>()
        val holding = launch { app.runAction { release.await() } }
        runCurrent()
        assertFalse(app.tryRunAction { calls += "busy" }, "an action holds the turn")

        release.complete(Unit)
        holding.join()
        assertTrue(app.tryRunAction { calls += "free again" })
        assertEquals(listOf("free", "free again"), calls)
    }

    @Test
    fun tryRunAction_insideAnAction_isRefused() = runTest {
        // the turn is held by the action that asks: it does not run its block inside its own turn (ADR 0098)
        val app = App()
        var ran = true
        app.runAction { ran = app.tryRunAction {} }
        assertFalse(ran)
    }
}
