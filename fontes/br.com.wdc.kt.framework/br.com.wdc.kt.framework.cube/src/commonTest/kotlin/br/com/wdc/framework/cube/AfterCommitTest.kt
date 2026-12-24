package br.com.wdc.framework.cube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * What a failed navigation cannot undo waits for its commit (ADR 0042): effects outside the scope fields run once the
 * navigation is accepted, the journal takes back only what the navigation still holds, a kept field is left alone, a
 * collection is kept as a copy, and an action can wait for the user's answer without holding the others.
 */
class AfterCommitTest {

    class RootScope : Scope() {
        var content: Scope? by prop(null)
    }

    class HomeScope : Scope() {
        var shown: String by prop("own panels")
        var draft: String by prop("milk")

        /** Something said to the user: a failed navigation leaves it. */
        var notice: String? by keptProp(null)
        var lines: List<String> by prop(emptyList())
    }

    private class App : CubeApplication(listOf(ROOT, OPEN, HOME, DETAIL)) {
        val scope = RootScope()

        val log = mutableListOf<String>()

        /** Run by every presenter (the root as "root") at the start of its applyParameters. */
        var onApply: (String) -> Unit = {}

        /** Run by every presenter when released, with its name. */
        var onRelease: (String) -> Unit = {}

        /** How many times the detail still fails. */
        var detailFailures = 0

        /** With a user, the open area sends to the home. */
        var signedIn = false

        /** The `initialization` of each of the root's `applyParameters`. */
        val initializations = mutableListOf<Boolean>()
    }

    private class Open(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.onApply("open")
            if (app.signedIn) {
                app.flip(HOME, intent)
                return false
            }
            app.scope.content = scope
            return true
        }

        override fun release() {
            app.log += "open-"
            app.onRelease("open")
        }
    }

    private class Home(app: App) : AbstractCubePresenter<App, HomeScope>(app, HomeScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.onApply("home")
            if (initialization) app.log += "home+"
            app.scope.content = scope
            return true
        }

        override fun release() {
            app.log += "home-"
            app.onRelease("home")
        }
    }

    private class Detail(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.onApply("detail")
            if (app.detailFailures > 0) {
                app.detailFailures--
                throw IllegalStateException("detail failed")
            }
            return true
        }

        override fun release() {
            app.log += "detail-"
            app.onRelease("detail")
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("commit") { app: App ->
            TestRoot(app, app.scope) { _, initialization, _ ->
                app.initializations += initialization
                app.onApply("root")
                true
            }
        }
        val OPEN = ROOT.child("commit-open") { app: App -> Open(app) }
        val HOME = ROOT.child("commit-home") { app: App -> Home(app) }
        val DETAIL = HOME.child("commit-detail") { app: App -> Detail(app) }
    }

    private val App.home: Home get() = getPresenter(HOME.id) as Home

    private suspend fun appAt(place: CubeTreePlace): App {
        val app = App()
        assertTrue(app.flip(place))
        app.log.clear()
        return app
    }

    // :: What lives outside the fields waits for the commit

    @Test
    fun anEffect_runsOnceTheCompositionIsAccepted_andWhatItChangesStays() = runTest {
        val app = appAt(OPEN)
        app.onApply = { name ->
            if (name == "home") app.afterCommit {
                app.log += "effect, presenters ${app.presenterMap.keys}"
                app.home.scope.shown = "set by the effect"
                app.afterCommit { app.log += "effect asked for by an effect" }
            }
        }

        assertTrue(app.flip(HOME))

        assertEquals(
            listOf("home+", "open-", "effect, presenters [${ROOT.id}, ${HOME.id}]", "effect asked for by an effect"),
            app.log,
        )
        assertNull(app.navigation, "the slot is given back once the effects ran")
        assertEquals("set by the effect", app.home.scope.shown)
    }

    @Test
    fun aNavigationThatFails_neverRunsItsEffects() = runTest {
        val app = appAt(HOME)
        app.onApply = { name -> app.afterCommit { app.log += "effect of $name" } }
        app.detailFailures = 1

        assertFailsWith<IllegalStateException> { app.flip(DETAIL) }

        assertFalse(app.log.any { it.startsWith("effect") }, app.log.toString())

        app.onApply = {}
        assertTrue(app.flip(HOME))
        assertFalse(app.log.any { it.startsWith("effect") }, "nothing left over for the next commit")
    }

    @Test
    fun anEffectAskedForOutsideANavigation_runsAtOnce() = runTest {
        val app = appAt(HOME)

        app.afterCommit { app.log += "effect" }

        assertEquals(listOf("effect"), app.log)
    }

    @Test
    fun theEffectsOfAnInterruptedNavigation_runAtTheCommitOfTheRedirect() = runTest {
        val app = appAt(OPEN)
        var asked = 0
        app.onApply = { name ->
            // by the navigation the open area interrupts
            if (name == "root" && asked++ == 0) app.afterCommit { app.log += "effect" }
        }
        app.signedIn = true

        app.flip(OPEN)

        assertEquals(setOf(ROOT.id, HOME.id), app.presenterMap.keys)
        assertEquals(1, app.log.count { it == "effect" }, "asked for by the first navigation, run once by the redirect")
    }

    @Test
    fun anEffectAskedForByAReleaseOnTheWayBack_runsAtOnce() = runTest {
        val app = appAt(HOME)
        app.onRelease = { name -> app.afterCommit { app.log += "effect of $name's release" } }
        app.detailFailures = 1

        assertFailsWith<IllegalStateException> { app.flip(DETAIL) }

        assertTrue("effect of detail's release" in app.log, app.log.toString())
    }

    @Test
    fun aListenerOfTheAcceptedNavigationThatFails_reachesTheCaller_andTheOthersAreTold() = runTest {
        val app = appAt(OPEN)
        app.whenNavigationAccepted { throw IllegalStateException("first listener failed") }
        app.whenNavigationAccepted { app.log += "second listener" }
        app.whenNavigationAccepted { throw IllegalArgumentException("third listener failed") }

        val caught = assertFailsWith<IllegalStateException> { app.flip(HOME) }

        // told in order, each whatever failed before it, the first failure carrying the others
        assertEquals("first listener failed", caught.message)
        assertEquals(listOf("third listener failed"), caught.suppressedExceptions.map { it.message })
        assertTrue("second listener" in app.log)
        assertEquals(setOf(ROOT.id, HOME.id), app.presenterMap.keys)
    }

    @Test
    fun anEffectThatFails_reachesTheCaller_withTheCompositionKept_andTheOthersRun() = runTest {
        val app = appAt(OPEN)
        app.onApply = { name ->
            if (name == "home") {
                app.afterCommit { throw IllegalStateException("effect failed") }
                app.afterCommit { app.log += "second effect" }
            }
        }

        val caught = assertFailsWith<IllegalStateException> { app.flip(HOME) }

        assertEquals("effect failed", caught.message)
        assertTrue("second effect" in app.log)
        assertNull(app.navigation)
        assertEquals(setOf(ROOT.id, HOME.id), app.presenterMap.keys)
        app.onApply = {}
        assertTrue(app.flip(DETAIL), "the next navigation runs")
    }

    @Test
    fun twoEffectsThatThrowTheSameFailure_reachTheCallerOnce_andTheOthersRun() = runTest {
        val app = appAt(OPEN)
        val failure = IllegalStateException("shared failure")
        app.onApply = { name ->
            if (name == "home") {
                app.afterCommit { throw failure }
                app.afterCommit { throw failure }
                app.afterCommit { app.log += "third effect" }
            }
        }

        val caught = assertFailsWith<IllegalStateException> { app.flip(HOME) }

        assertSame(failure, caught)
        assertTrue(caught.suppressedExceptions.isEmpty())
        assertTrue("third effect" in app.log)
        assertNull(app.navigation)
    }

    @Test
    fun aFirstNavigationThatFails_leavesTheNextOneAsTheFirst() = runTest {
        val app = App()
        app.detailFailures = 1

        assertFailsWith<IllegalStateException> { app.flip(DETAIL) }
        assertTrue(app.flip(HOME))
        assertTrue(app.flip(DETAIL))

        assertEquals(listOf(true, true, false), app.initializations, "initialized again after a first navigation failed")
    }

    // :: What the journal takes back

    @Test
    fun aKeptField_isLeftAsTheFailedNavigationSetIt() = runTest {
        val app = appAt(HOME)
        val home = app.home
        app.onApply = { name ->
            if (name == "home") {
                home.scope.shown = "detail panels"
                home.scope.notice = "the detail may fail: its data is partial"
            }
        }
        app.detailFailures = 1

        assertFailsWith<IllegalStateException> { app.flip(DETAIL) }

        assertEquals("own panels", home.scope.shown)
        assertEquals("the detail may fail: its data is partial", home.scope.notice)
    }

    @Test
    fun aFieldWrittenSilentlySinceTheNavigationSetIt_keepsThatValue() = runTest {
        val app = appAt(HOME)
        val home = app.home
        app.onApply = { name ->
            if (name == "home") {
                home.scope.shown = "detail panels"
                home.scope.draft = "" // the navigation clears the field
                home.scope.setSilently(home.scope::draft, "eggs") // and the user types meanwhile
            }
        }
        app.detailFailures = 1

        assertFailsWith<IllegalStateException> { app.flip(DETAIL) }

        assertEquals("own panels", home.scope.shown, "what the navigation still holds comes back")
        assertEquals("eggs", home.scope.draft, "what the user typed stays")
    }

    @Test
    fun aSilentWrite_asksForNoRepaint_andIsNotJournaled() = runTest {
        val app = appAt(HOME)
        val home = app.home
        var repaints = 0
        home.scope.setUpdater { repaints++ }

        home.scope.setSilently(home.scope::draft, "eggs")

        assertEquals("eggs", home.scope.draft)
        assertEquals(0, repaints)
    }

    @Test
    fun aCollection_isKeptAsACopy() = runTest {
        val app = appAt(HOME)
        val scope = app.home.scope
        val lines = mutableListOf("a")

        scope.lines = lines
        lines += "b"

        assertEquals(listOf("a"), scope.lines, "a change in place does not reach the field")
        assertNotSame<List<String>>(lines, scope.lines)
        scope.lines = listOf("a", "b")
        assertEquals(listOf("a", "b"), scope.lines)
    }

    // :: An action that waits for the user

    @Test
    fun theActionsThatWait_runInTheOrderTheyArrived() = runTest {
        val app = appAt(HOME)
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        launch { app.runAction { release.await() } }
        runCurrent()

        for (name in listOf("click", "back", "push", "timer")) {
            launch { app.runAction { order += name } }
            runCurrent()
        }
        assertEquals(emptyList(), order)
        release.complete(Unit)
        runCurrent()

        assertEquals(listOf("click", "back", "push", "timer"), order)
    }

    @Test
    fun anActionThatAwaits_letsTheOthersRun_andGoesOnInItsTurn() = runTest {
        val app = appAt(HOME)
        val calls = mutableListOf<String>()
        val answer = CompletableDeferred<Boolean>()

        val asking = launch {
            app.runAction {
                calls += "asks"
                app.runAction { calls += "nested, before" }
                calls += "answered ${app.await(answer)}"
                app.runAction { calls += "nested, after" }
            }
        }
        runCurrent()
        assertEquals(listOf("asks", "nested, before"), calls)

        launch { app.runAction { calls += "another action" } }
        runCurrent()
        assertEquals("another action", calls.last(), "another action ran while it waited")

        app.runAction {
            calls += "the click answers"
            answer.complete(true)
            calls += "the click ends"
        }
        asking.join()

        assertEquals(
            listOf(
                "asks", "nested, before", "another action", "the click answers", "the click ends", "answered true",
                "nested, after",
            ),
            calls,
        )
    }

    @Test
    fun await_isRefusedToACoroutineTheActionStarted_andTwiceAtOnce() = runTest {
        val app = appAt(HOME)
        val answer = CompletableDeferred<Unit>()

        app.runAction {
            val child = async { runCatching { app.await(answer) }.exceptionOrNull() }
            assertTrue(child.await() is IllegalStateException, "a coroutine the action started does not hold the turn")
        }

        val waiting = launch {
            app.runAction {
                app.await(answer)
            }
        }
        runCurrent()
        assertTrue(waiting.isActive)
        answer.complete(Unit)
        waiting.join()
        assertTrue(app.flip(DETAIL), "the turn was given back")
    }

    @Test
    fun aCoroutineTheActionStarted_takesTurnsWhileTheActionWaits() = runTest {
        val app = appAt(HOME)
        val calls = mutableListOf<String>()
        val answer = CompletableDeferred<Unit>()

        val asking = launch {
            app.runAction {
                // started from the action's own context: a child of the action, with its mark
                CoroutineScope(currentCoroutineContext()).launch { app.runAction { calls += "child" } }
                calls += "asks"
                app.await(answer)
                calls += "answered"
            }
        }
        runCurrent()
        assertEquals(listOf("asks", "child"), calls, "the child ran while the action waited")
        answer.complete(Unit)
        asking.join()
        assertEquals(listOf("asks", "child", "answered"), calls)
    }

    @Test
    fun setSilently_isRefusedOnAFieldThatHoldsScopes() = runTest {
        val app = appAt(HOME)

        assertFailsWith<IllegalArgumentException> { app.scope.setSilently(app.scope::content, EmptyScope()) }
    }

    @Test
    fun await_isOnlyForAnActionOutsideANavigation() = runTest {
        val app = appAt(HOME)
        val answer = CompletableDeferred("given")

        assertFailsWith<IllegalStateException> { app.await(answer) }
        app.runAction { assertEquals("given", app.await(answer)) }

        app.onApply = { name -> if (name == "home") app.log += "navigating" }
        app.navigation = CubeNavigation<CubeApplication>(app)
        try {
            app.runAction { assertFailsWith<IllegalStateException> { app.await(answer) } }
        } finally {
            app.navigation = null
        }
        assertTrue(app.flip(DETAIL), "the turn was given back")
    }
}
