package br.com.wdc.framework.cube.todomvc

import br.com.wdc.framework.cube.UndoProbe
import br.com.wdc.framework.cube.todomvc.support.FakeClock
import br.com.wdc.framework.cube.todomvc.support.FakeServer
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The TodoMVC's ordinary navigations, with no failure injected, each one also tried and undone by an [UndoProbe]: a
 * rule of the journal broken by a presenter shows here, on the normal path.
 */
class TodoMvcUndoProbeTest {

    private lateinit var server: FakeServer
    private lateinit var app: TodoApp
    private lateinit var host: TodoHost
    private lateinit var probe: UndoProbe

    @BeforeTest
    fun setUp() {
        val clock = FakeClock()
        server = FakeServer()
        server.addList("A", "Sprint", sprint = true, shared = false)
        server.addList("B", "Home", sprint = false, shared = false)
        server.addList("S", "Shared", sprint = false, shared = true)
        server.seed("A", 1, "write tests", false, 60_000L)
        server.seed("A", 2, "review PR", true, null)
        server.seed("B", 7, "buy milk", false, null)
        server.seed("B", 8, "pay rent", false, 120_000L)
        server.seed("S", 60, "shared thing", false, null)
        app = TodoApp(clock, server)
        host = TodoHost(app)
        probe = UndoProbe.install(app)
    }

    /** Signs in, goes through the lists, a filter, a detail and back, a shared list and Back. */
    private suspend fun tour() {
        host.start("") // the root alone, which goes on to the lists or the login
        host.click((app.scope.content as LoginScope).onSignIn, "jdoe")
        open("list?ls-id=A")
        host.click(app.listPresenter()!!.scope.onFilter, ListKeys.ACTIVE)
        host.click(app.listPresenter()!!.scope.onOpenTodo, 1L)
        host.click((app.listPresenter()!!.scope.detail as TodoScope).onClose)
        open("list?ls-id=B")
        open("todo?ls-id=B&td-id=8")
        open("list?ls-id=S")
        host.back()
        host.back()
        server.respondAll()
        host.refresh()
        assertEquals(0, host.failures.size, host.failures.toString())
    }

    private suspend fun open(address: String) {
        host.open(address)
        server.respondAll()
        host.refresh()
    }

    @Test
    fun theOrdinaryNavigations_wouldEachComeBackExactly() = runTest {
        tour()

        assertTrue(probe.navigationsProbed >= 10, "probed ${probe.navigationsProbed}")
        assertEquals(emptyList(), probe.differences)
        probe.assertUndoable()
        assertEquals("list?ls-id=B", host.url())
    }

    @Test
    fun timersStoppedInsideTheNavigation_showWithNoFailureInjected() = runTest {
        app.timersAtOnce = true // as an application written before afterCommit

        tour()

        val differences = probe.differences
        assertTrue(differences.any { "ListPresenter" in it && ".clockTimer" in it }, differences.toString())
        assertTrue(differences.any { "ListPresenter" in it && ".rowTimers" in it }, differences.toString())
    }
}
