package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.todomvc.support.FakeClock
import br.com.wdc.framework.cube.todomvc.support.FakeServer
import br.com.wdc.framework.cube.todomvc.support.FakeServer.TodoData
import br.com.wdc.framework.cube.todomvc.support.Gate
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The journal of a navigation against a TodoMVC with real requirements: each scenario injects a failure (and, where it
 * matters, a delay) and checks four things afterwards: the screen, the address, the presenter's own state, and a
 * navigation that follows, where stale state shows.
 *
 * The events run in coroutines of a [runTest] scope: a second event that arrives while the first one waits is launched
 * in a coroutine of its own, and [runCurrent] runs every coroutine that can go on. A slow call is held by a [Gate]; the
 * clock is a [FakeClock], whose timers run as actions when a test moves it.
 */
class TodoMvcChallengeTest {

    private lateinit var clock: FakeClock
    private lateinit var server: FakeServer
    private lateinit var app: TodoApp
    private lateinit var host: TodoHost

    @BeforeTest
    fun setUp() {
        clock = FakeClock()
        server = FakeServer()
        server.addList("A", "Sprint", sprint = true, shared = false)
        server.addList("B", "Home", sprint = false, shared = false)
        server.addList("C", "Work", sprint = false, shared = false)
        server.addList("S", "Shared", sprint = false, shared = true)
        server.seed("A", 1, "write tests", false, 60_000L)
        server.seed("A", 2, "review PR", true, null)
        server.seed("B", 7, "buy milk", false, null)
        server.seed("B", 8, "pay rent", false, 120_000L)
        server.seed("C", 9, "plan week", false, null)
        server.seed("S", 60, "shared thing", false, null)
        app = TodoApp(clock, server)
        host = TodoHost(app)
        app.session.signIn("jdoe", clock.now)
    }

    private val list: ListPresenter get() = assertNotNull(app.listPresenter())

    // :: C1 — identity and the "changed?" guard

    @Test
    fun c01_aFailedDetailOfAnotherList_thenThatList_loadsIt() = runTest {
        onList("A")
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        host.open("todo?ls-id=B&td-id=7")
        settleOrigin("A")

        assertEquals(1, host.failures.size)
        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "list A Sprint")
        assertContains(host.screen, "write tests")
        assertEquals("A", list.scope.listId)

        onList("B")
        assertEquals("list?ls-id=B", host.url())
        assertContains(host.screen, "list B Home")
        assertContains(host.screen, "buy milk")
        assertFalse("write tests" in host.screen, host.screen)
    }

    // :: C2 — the answer of the undone load arrives after the rollback

    @Test
    fun c02_aFailedNavigation_neverStartsItsLoad() = runTest {
        onList("A")
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        host.open("todo?ls-id=B&td-id=7")

        assertEquals(0, server.pendingLoads("B"), "the load waits for the commit")
        assertEquals("list?ls-id=A", host.url())
        assertFalse(list.scope.loading)

        onList("B")
        assertContains(host.screen, "buy milk")
    }

    @Test
    fun c02_theAnswerOfALoadStartedByAFailedNavigation_isDropped() = runTest {
        app.loadsAtOnce = true
        onList("A")
        app.faults.failApply("todo", IllegalStateException("detail failed"))
        host.open("todo?ls-id=B&td-id=7")
        assertEquals(1, server.pendingLoads("B"))

        server.respond("B") // late
        settleOrigin("A")
        host.refresh()

        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "write tests")
        assertFalse("buy milk" in host.screen, host.screen)
        assertFalse(list.scope.loading)

        onList("B")
        assertContains(host.screen, "buy milk")
    }

    // :: C3 — the late answer arrives after the next load started

    @Test
    fun c03_theAnswerOfALoadStartedByAFailedNavigation_doesNotPassForTheNextOne() = runTest {
        app.loadsAtOnce = true
        onList("A")
        app.faults.failApply("todo", IllegalStateException("detail failed"))
        host.open("todo?ls-id=B&td-id=7")

        host.open("list?ls-id=C") // C's load starts
        server.respond("B") // B's late answer
        host.refresh()

        assertContains(host.screen, "list C Work filter=all [skeleton]")
        assertFalse("buy milk" in host.screen, host.screen)

        server.respond("C")
        host.refresh()
        assertContains(host.screen, "plan week")
        assertFalse("buy milk" in host.screen, host.screen)
    }

    @Test
    fun c03_theAnswerOfASupersededLoad_isDropped() = runTest {
        onList("A")
        host.open("list?ls-id=B")
        host.open("list?ls-id=C")

        server.respond("B")
        host.refresh()
        assertContains(host.screen, "list C Work filter=all [skeleton]")

        server.respond("C")
        host.refresh()
        assertContains(host.screen, "plan week")
        assertFalse("buy milk" in host.screen, host.screen)
    }

    // :: C4 — the sprint clock

    @Test
    fun c04_theClockOfTheSprintList_keepsRunningAfterAFailedSwitch() = runTest {
        onList("A")
        clock.advance(3_000)
        host.refresh()
        assertContains(host.screen, "clock=t=3s")

        app.faults.failApply("list", IllegalStateException("list failed"))
        host.open("list?ls-id=B")
        clock.advance(2_000)
        host.refresh()

        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "clock=t=5s", message = "the clock still runs")
        assertTrue(list.clockRunning())

        onList("B")
        assertFalse("clock=" in host.screen, host.screen)
        assertFalse(list.clockRunning())
    }

    // :: C5 — typing while a slow navigation runs

    @Test
    fun c05_whatTheUserTypesDuringAFailedNavigation_survivesIt() = runTest {
        onList("A")
        host.type("milk")
        val gate = server.arm("fetchTodo")
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        val flip = inBackground { host.open("todo?ls-id=B&td-id=7") }
        awaitEntered(gate)
        val redraws = host.redraws()
        host.type("eggs") // does not wait for the navigation
        assertEquals(redraws, host.redraws(), "typing asks for no redraw")
        gate.open()
        flip.join()

        assertEquals("list?ls-id=A", host.url())
        assertEquals("eggs", list.scope.newTodoText)

        host.click(list.scope.onAdd)
        assertContains(host.screen, "[ ] eggs")
    }

    // :: C6 — a push arrives during a slow navigation that fails

    /*
     * The Java port also refuses a scope field set from another thread while a navigation runs. Kotlin has no such
     * check (a field setter is not suspending, and coroutines change threads): the push goes in as an action of the
     * presenter, which waits for the navigation, and the test checks its outcome.
     */
    @Test
    fun c06_aPushDuringAFailedNavigation_waitsAndIsAppliedAfter() = runTest {
        onList("A")
        val gate = server.arm("fetchTodo")
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        val flip = inBackground { host.open("todo?ls-id=B&td-id=7") }
        awaitEntered(gate)
        val push = inBackground { server.push("A", TodoData(50, "from bob", false, null)) }
        awaitWaiting(push)
        gate.open()
        flip.join()
        push.join()
        settleOrigin("A")
        host.refresh()

        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "from bob")
        assertContains(host.screen, "write tests")

        onList("B")
        assertFalse("from bob" in host.screen, host.screen)
    }

    // :: C7 — a dialog awaited while the user presses Back

    @Test
    fun c07_backWhileTheDeleteDialogWaits_doesNotDeadlock() = runTest {
        host.open("lists")
        onList("A")
        val list = this@TodoMvcChallengeTest.list
        val row = list.scope.rows[0]

        val delete = inBackground { host.click(row.onDelete) }
        runCurrent()
        assertTrue(list.scope.confirm?.message != null, "the dialog opens")
        assertContains(host.frame(), "confirm: Delete \"write tests\"?")

        val back = inBackground { host.back() }
        runCurrent()
        try {
            assertEquals("lists", host.url(), "Back runs while the dialog waits")
        } finally {
            // without it the coroutines of a deadlock would never end
            val answer = list.pendingAnswer()
            if (answer != null && host.url() != "lists") answer.complete(false)
        }
        back.join()
        delete.join()
        assertFalse(delete.isActive, "the delete ended: the dialog left with its list")

        host.refresh()
        assertContains(host.screen, "(pick a list)")
        assertEquals(2, server.todosOf("A").size)

        onList("A")
        assertNull(this@TodoMvcChallengeTest.list.scope.confirm)
    }

    // :: C8 — events while a slow action runs

    @Test
    fun c08_eventsDuringASlowAction_waitInTheirOrder() = runTest {
        onList("A")
        onList("B")
        val list = this@TodoMvcChallengeTest.list
        val gate = server.arm("saveList")

        val save = inBackground { host.click(list.scope.onSave) }
        awaitEntered(gate)
        assertContains(host.frame(), "saving...", message = "the slow action shows its progress")

        val open = inBackground { host.click(list.scope.onOpenTodo, 7L) }
        awaitWaiting(open)
        val back = inBackground { host.back() }
        awaitWaiting(back)
        gate.open()
        save.join()
        open.join()
        back.join()

        assertEquals(0, host.failures.size, host.failures.toString())
        assertEquals("list?ls-id=B", host.url(), "the detail opened, then Back closed it")
        assertFalse("detail" in host.screen, host.screen)
        assertEquals(listOf("list?ls-id=A", "list?ls-id=B", "todo?ls-id=B&td-id=7"), host.history())
    }

    // :: C9 — a notice emitted during a navigation that fails

    @Test
    fun c09_aNoticeEmittedDuringAFailedNavigation_staysShown() = runTest {
        onList("A")
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        host.open("todo?ls-id=S&td-id=60")

        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "notice#1: List Shared is shared")

        onList("B")
        assertContains(host.screen, "notice#1")
    }

    // :: C10 — rows with a countdown of their own

    @Test
    fun c10_theCountdownOfTheRowsBroughtBack_keepsRunning() = runTest {
        onList("A")
        clock.advance(1_000)
        host.refresh()
        assertContains(host.screen, "write tests (59s)")

        app.faults.failApply("list", IllegalStateException("list failed"))
        host.open("list?ls-id=B")
        settleOrigin("A")
        clock.advance(5_000)
        host.refresh()

        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "write tests (54s)", message = "the row's countdown runs")
        assertEquals(1, list.rowTimersRunning())

        onList("B")
        assertEquals(1, list.rowTimersRunning(), "only B's row counts down")
    }

    // :: C11 — the session expires during a navigation that fails for another reason

    @Test
    fun c11_theSessionThatExpiresDuringAFailedNavigation_isCheckedByTheNextEntry() = runTest {
        onList("A")
        val gate = server.arm("fetchTodo")
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        val flip = inBackground { host.open("todo?ls-id=B&td-id=7") }
        awaitEntered(gate)
        app.session.expire(clock.now)
        gate.open()
        flip.join()

        assertEquals("list?ls-id=A", host.url(), "no guard runs on the way back")
        assertContains(host.screen, "list A Sprint")

        host.open("list?ls-id=B")
        assertEquals("login?lg-next=list%3Fls-id%3DB", host.url())
        assertContains(host.screen, "login next=list?ls-id=B")
    }

    @Test
    fun c11_aRedirectToTheLoginThatFails_isUndoneWithTheNavigation() = runTest {
        onList("A")
        app.session.expire(clock.now)
        app.faults.failApply("login", IllegalStateException("login failed"))

        host.open("list?ls-id=B")

        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "list A Sprint")

        host.open("list?ls-id=B")
        assertContains(host.screen, "login next=list?ls-id=B")
    }

    // :: C12 — failures after the commit

    @Test
    fun c12_aReleaseThatFailsAtTheCommit_keepsTheNewComposition() = runTest {
        onList("A")
        host.open("todo?ls-id=A&td-id=1")
        assertContains(host.screen, "detail #1")
        app.faults.failRelease("todo")

        host.open("list?ls-id=A")

        assertEquals("list?ls-id=A", host.url())
        assertFalse("detail" in host.screen, host.screen)

        onList("B")
        assertEquals("list?ls-id=B", host.url())
        assertContains(host.screen, "buy milk")
    }

    @Test
    fun c12_aHistoryThatFails_keepsTheNewComposition_andTheNextNavigationRunsAlone() = runTest {
        onList("A")
        app.faults.failHistory(IllegalStateException("history failed"))

        host.open("list?ls-id=B")

        assertEquals(1, host.failures.size)
        assertContains(host.screen, "list B Home")
        assertEquals("list?ls-id=A", host.url(), "the address the history could not record")

        onList("C")
        assertEquals("list?ls-id=C", host.url())
        assertContains(host.screen, "plan week")
        assertEquals(1, host.failures.size)
    }

    // :: C13 — a failure that is not an Exception

    @Test
    fun c13_anErrorInApplyParameters_isUndoneToo() = runTest {
        onList("A")
        app.faults.failApply("todo", AssertionError("not an exception"))

        host.open("todo?ls-id=A&td-id=1")

        assertIs<AssertionError>(host.failures[0])
        assertEquals("list?ls-id=A", host.url())
        assertFalse("detail" in host.screen, host.screen)

        host.open("todo?ls-id=A&td-id=1")
        assertContains(host.screen, "detail #1 write tests")
    }

    @Test
    fun c13_anErrorInANavigationOfAnAction_isUndoneAndReachesTheHost() = runTest {
        onList("A")
        app.faults.failApply("todo", AssertionError("not an exception"))

        host.click(list.scope.onOpenTodo, 1L)

        assertIs<AssertionError>(host.failures[0])
        assertEquals("list?ls-id=A", host.url())
        assertFalse("detail" in host.screen, host.screen)
    }

    // :: C14 — the first navigation fails

    @Test
    fun c14_aColdStartThatFails_composesNothing_andTheHostGoesToTheRoot() = runTest {
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        host.open("todo?ls-id=B&td-id=7")

        assertEquals(1, host.failures.size, "nothing came back: nothing was composed before")
        assertEquals("", host.url())
        assertEquals(0, app.presenterCount())
        assertContains(host.screen, "(blank)")
        assertEquals(0, server.subscribers())
        assertEquals(0, server.pendingLoads("B"), "the load of B waited for a commit that never came")
    }

    @Test
    fun c14_theHostStartsOnTheRoot_whenTheFirstAddressFails() = runTest {
        app.faults.failApply("todo", IllegalStateException("detail failed"))

        host.start("todo?ls-id=B&td-id=7")

        assertEquals("lists", host.url())
        assertContains(host.screen, "(pick a list)")

        host.open("todo?ls-id=B&td-id=7")
        server.respond("B")
        host.refresh()
        assertEquals("todo?ls-id=B&td-id=7", host.url())
        assertContains(host.screen, "detail #7 buy milk")
        assertEquals(1, server.subscribers())
    }

    // :: C15 — the derived counters

    @Test
    fun c15_theDerivedCounters_matchTheRowsBroughtBack() = runTest {
        onList("A")
        assertContains(host.screen, "1 items left | clear completed")

        app.faults.failApply("list", IllegalStateException("list failed"))
        host.open("list?ls-id=C")
        settleOrigin("A")

        assertContains(host.screen, "1 items left | clear completed")

        onList("C")
        assertContains(host.screen, "1 items left\n")
    }

    // :: C16 — a plain list changed in place

    @Test
    fun c16_theListsOfTheScreen_areReplaced_soAFailedNavigationBringsThemBack() = runTest {
        onList("A")
        assertContains(host.screen, "tags=[sprint]")

        app.faults.failApply("list", IllegalStateException("list failed"))
        host.open("list?ls-id=S")

        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "tags=[sprint]")

        onList("S")
        assertContains(host.screen, "tags=[shared]")
    }

    @Test
    fun c16_aListChangedInPlace_isRefusedOrNeverReachesTheField() = runTest {
        onList("A")
        val scope = list.scope

        // a Kotlin cast to MutableList is refused by the cast itself; through the JVM's own List the change is refused
        assertFailsWith<ClassCastException> {
            @Suppress("UNCHECKED_CAST")
            (scope.tags as MutableList<String>).add("late")
        }
        assertFailsWith<UnsupportedOperationException> {
            @Suppress("UNCHECKED_CAST", "PLATFORM_CLASS_MAPPED_TO_KOTLIN")
            (scope.tags as java.util.List<String>).add("late")
        }

        val own = mutableListOf("mine")
        app.runAction { scope.tags = own }
        own += "changed in place"
        assertEquals(listOf("mine"), scope.tags)
    }

    // :: C17 — the network falls during the navigation, and stays down

    @Test
    fun c17_theNetworkFallsDuringANavigation_andTheListFromBeforeComesBackWithoutIt() = runTest {
        onList("A")
        val gate = server.arm("fetchTodo")

        val flip = inBackground { host.open("todo?ls-id=B&td-id=7") }
        awaitEntered(gate) // the list already switched to B
        server.down = true
        gate.open() // the detail's call fails: the network is down
        flip.join()
        host.refresh()

        assertEquals(1, host.failures.size)
        assertEquals("list?ls-id=A", host.url())
        assertContains(host.screen, "list A Sprint")
        assertContains(host.screen, "write tests", message = "A's todos, with no call to bring them")
        assertFalse("[skeleton]" in host.screen, host.screen)

        server.down = false
        onList("B")
        assertContains(host.screen, "buy milk")
    }

    // :: Helpers

    private suspend fun onList(listId: String) {
        host.open("list?ls-id=$listId")
        do { // every load of the list asked so far answers, the stale ones first
            server.respond(listId)
        } while (server.pendingLoads(listId) > 0)
        host.refresh()
        assertNotNull(app.listPresenter())
    }

    /**
     * Answers the load of the list a failed navigation went back to, when the way back asked for one: a rollback that
     * rebuilds the list loads it again. With nothing asked, nothing happens.
     */
    private suspend fun settleOrigin(listId: String) {
        if (server.pendingLoads(listId) > 0) {
            server.respond(listId)
            host.refresh()
        }
    }

    /** Runs a user event in a coroutine of its own, as a second event arriving while the first one runs. */
    private fun TestScope.inBackground(event: suspend () -> Unit): Job = launch { event() }

    /** Runs what can go on, then checks the call reached the gate. */
    private fun TestScope.awaitEntered(gate: Gate) {
        runCurrent()
        assertTrue(gate.hasEntered, "the call never reached the gate")
    }

    /** Runs what can go on, then checks the event is still waiting its turn. */
    private fun TestScope.awaitWaiting(job: Job) {
        runCurrent()
        assertTrue(job.isActive, "the event should be waiting its turn")
    }
}
