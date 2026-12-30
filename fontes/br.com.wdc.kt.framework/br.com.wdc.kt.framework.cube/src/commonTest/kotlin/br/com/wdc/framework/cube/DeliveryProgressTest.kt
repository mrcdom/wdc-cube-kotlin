package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.log.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A delivery whose call reports how far it got ([Delivery.reporting], ADR 0131). */
class DeliveryProgressTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
    }

    private class App : CubeApplication(listOf(ROOT, IMPORT, OTHER)) {
        val scope = RootScope()

        /** Where the calls and the reports' turns run: the test's own scope, so that `runCurrent` moves them. */
        lateinit var offTurn: CoroutineScope

        val alerts = mutableListOf<String?>()

        /** How many times every counted load was answered. */
        var settled = 0

        override fun deliveriesSettled() {
            settled++
        }

        /** How many times something was started off the turn: a call, or a report's turn. */
        var offTurnStarts = 0

        override fun startOffTurn(call: suspend () -> Unit) {
            offTurnStarts++
            offTurn.launch { call() }
        }

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += e.message
        }
    }

    private class ImportPresenter(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        val shown = mutableListOf<String>()

        val load = delivery<String>(failed = { shown += "failed: ${it.message}" }) { shown += it }
            .reporting<Int> { shown += "$it rows" }

        /** A load that only completes the screen. */
        val extra = delivery<String> { shown += it }.reporting<Int> { shown += "$it rows" }.complementary()

        /** A report its handler cannot take. */
        val picky = delivery<String> {}.reporting<Int> { throw IllegalStateException("bad report") }

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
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
        val ROOT = CubeTreePlace.root("progress") { app: App -> TestRoot(app, app.scope) }
        val IMPORT = ROOT.child("progress-import") { app: App -> ImportPresenter(app) }
        val OTHER = ROOT.child("progress-other") { app: App -> Other(app) }
    }

    private val App.import: ImportPresenter get() = getPresenter(IMPORT.id) as ImportPresenter

    private suspend fun CoroutineScope.appAtTheImport(): App {
        val app = App()
        app.offTurn = this
        assertTrue(app.flip(IMPORT))
        return app
    }

    @Test
    fun aReport_isApplied_whileTheCallRuns_andTheAnswerComesLast() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val step = CompletableDeferred<Unit>()
        val end = CompletableDeferred<String>()
        p.load.start { progress ->
            progress.report(100)
            step.await()
            progress.report(200)
            end.await()
        }
        runCurrent()
        assertEquals(listOf("100 rows"), p.shown, "a report comes while the call still runs")

        step.complete(Unit)
        runCurrent()
        end.complete("5 rows refused")
        runCurrent()
        assertEquals(listOf("100 rows", "200 rows", "5 rows refused"), p.shown)
        assertEquals(emptyList(), app.alerts)
    }

    @Test
    fun theProgress_isTheSinkAnActionReportsTo_turnedByFrom() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val end = CompletableDeferred<String>()
        var action: ProgressSink<String>? = null
        p.load.start { progress ->
            // what a runner gets: the action reports its own values, and the presenter shows its own
            val sink = progress.from<String> { it.toInt() }
            action = sink
            sink.report("100")
            end.await()
        }
        runCurrent()
        assertEquals(listOf("100 rows"), p.shown)
        assertTrue(action!!.wanted, "wanted while the delivery's call is")
        end.complete("done")
        runCurrent()
        assertEquals(listOf("100 rows", "done"), p.shown)
        assertFalse(action!!.wanted, "answered: the action is no longer wanted either")
    }

    @Test
    fun reportsBeforeTheirTurn_areMerged_theNewestWins() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val step = CompletableDeferred<Unit>()
        val end = CompletableDeferred<String>()
        p.load.start { progress ->
            progress.report(100)
            progress.report(200)
            progress.report(300)
            step.await()
            progress.report(400)
            end.await()
        }
        runCurrent()
        assertEquals(2, app.offTurnStarts, "the call, and one turn for the three reports")
        assertEquals(listOf("300 rows"), p.shown)
        step.complete(Unit)
        runCurrent()
        end.complete("done")
        runCurrent()
        assertEquals(listOf("300 rows", "400 rows", "done"), p.shown)
    }

    @Test
    fun aReportWhoseTurnComesAfterTheAnswer_isNotApplied() = runTest {
        val app = appAtTheImport()
        val p = app.import
        var progress: Delivery.Progress<Int>? = null
        p.load.start {
            progress = it
            it.report(100) // its turn comes after the answer's
            "done"
        }
        runCurrent()
        assertEquals(listOf("done"), p.shown, "nothing after the answer")
        assertFalse(progress!!.wanted, "answered: no longer wanted")
    }

    @Test
    fun aLaterStart_makesTheEarlierCallUnwanted_andItsReportsAreNotApplied() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val step = CompletableDeferred<Unit>()
        var first: Delivery.Progress<Int>? = null
        p.load.start {
            first = it
            step.await()
            it.report(1)
            "first"
        }
        runCurrent()
        p.load.start { "second" }
        runCurrent()
        assertFalse(first!!.wanted)

        step.complete(Unit)
        runCurrent()
        assertEquals(listOf("second"), p.shown)
    }

    @Test
    fun aReportWhoseTurnComesAfterALaterStart_isNotApplied() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val end = CompletableDeferred<String>()
        p.load.start {
            it.report(1)
            p.load.start { "second" } // before the report's turn
            end.await()
        }
        runCurrent()
        end.complete("first")
        runCurrent()
        assertEquals(listOf("second"), p.shown)
    }

    @Test
    fun cancel_isVisibleToTheCall_andNothingIsApplied() = runTest {
        val app = appAtTheImport()
        val p = app.import
        var wantedBefore: Boolean? = null
        var wantedAfterCancel: Boolean? = null
        p.load.start {
            wantedBefore = it.wanted
            it.report(1)
            p.load.cancel()
            wantedAfterCancel = it.wanted
            "done"
        }
        runCurrent()
        assertEquals(true, wantedBefore)
        assertEquals(false, wantedAfterCancel)
        assertEquals(emptyList(), p.shown)
        assertEquals(0, app.deliveriesPending)
    }

    @Test
    fun aReleasedPresenter_getsNoReport_andTheCallSeesIt() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val step = CompletableDeferred<Unit>()
        var progress: Delivery.Progress<Int>? = null
        p.load.start {
            progress = it
            step.await()
            it.report(1)
            "done"
        }
        runCurrent()
        assertTrue(app.flip(OTHER))
        assertFalse(progress!!.wanted)

        step.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), p.shown)
        assertEquals(emptyList(), app.alerts)
    }

    @Test
    fun aReportMadeBeforeThePresentersRelease_isNotApplied_whenItsTurnComesAfter() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val end = CompletableDeferred<String>()
        var progress: Delivery.Progress<Int>? = null
        p.load.start {
            progress = it
            end.await()
        }
        runCurrent()

        progress!!.report(1) // wanted: its turn is launched, and waits
        assertTrue(app.flip(OTHER))
        runCurrent()
        assertEquals(emptyList(), p.shown)
        end.complete("done")
        runCurrent()
        assertEquals(emptyList(), p.shown)
        assertEquals(emptyList(), app.alerts)
    }

    @Test
    fun aComplementaryReportingLoad_isNotCounted() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val step = CompletableDeferred<Unit>()
        p.extra.start {
            it.report(7)
            step.await()
            "extra"
        }
        runCurrent()
        assertEquals(0, app.deliveriesPending, "the screen does not wait for it")
        step.complete(Unit)
        runCurrent()
        assertEquals(listOf("7 rows", "extra"), p.shown)
        assertEquals(0, app.settled)
    }

    @Test
    fun aCountedReportingLoad_isPendingUntilItsAnswer_notUntilItsReports() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val end = CompletableDeferred<String>()
        p.load.start {
            it.report(1)
            end.await()
        }
        runCurrent()
        assertEquals(listOf("1 rows"), p.shown)
        assertEquals(1, app.deliveriesPending, "a report settles nothing")
        assertEquals(0, app.settled)

        end.complete("done")
        runCurrent()
        assertEquals(0, app.deliveriesPending)
        assertEquals(1, app.settled)
        assertEquals(listOf("1 rows", "done"), p.shown)
    }

    @Test
    fun aReportHandlerThatFails_goesToTheApplication_asAnActionsFailure() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val end = CompletableDeferred<String>()
        p.picky.start {
            it.report(1)
            end.await()
        }
        runCurrent()
        assertEquals(listOf<String?>("bad report"), app.alerts)
        end.complete("done")
        runCurrent()
    }

    @Test
    fun anApplicationReleased_appliesNoReport() = runTest {
        val app = appAtTheImport()
        val p = app.import
        val step = CompletableDeferred<Unit>()
        p.load.start {
            it.report(1)
            step.await()
            "done"
        }
        app.release() // before the call even ran
        runCurrent()
        step.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), p.shown)
    }
}
