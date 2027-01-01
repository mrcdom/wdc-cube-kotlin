package br.com.wdc.framework.cube

import kotlin.reflect.KProperty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.test.runTest

/** What a presenter keeps for itself: undone with a failed navigation, and no part of what its scope shows. */
class PresenterStateTest {

    private class HomeScope : Scope() {
        var title: String by prop("Home")
    }

    private class RowScope : Scope() {
        @Suppress("unused")
        var text: String? by prop(null)
    }

    private class HomePresenter(app: App) : AbstractCubePresenter<App, HomeScope>(app, HomeScope()) {

        var tabs: Map<String, Any> by state(emptyMap())
        var title: String? by state(null)
        var rows: List<RowScope> by state(emptyList())
        var chosen: Set<RowScope> by state(emptySet())

        /** What [state] makes for [property], as a delegated property does. */
        fun stateOf(property: KProperty<*>) = state(0).provideDelegate(this, property) as Scope.Field<*>

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            if (app.fails) {
                tabs = mapOf("orders" to this)
                throw IllegalStateException("the navigation fails")
            }
            return true
        }
    }

    private class App : CubeApplication(listOf(HOME)) {
        var fails = false

        fun home(): HomePresenter = presenterMap[HOME.id] as HomePresenter
    }

    private companion object {
        val HOME = CubePlace.root("home") { app: App -> HomePresenter(app) }
    }

    @Test
    fun aFailedNavigation_takesItBack() = runTest {
        val app = App()
        app.flip("home")
        val home = app.home()
        home.tabs = mapOf("data" to home)

        app.fails = true
        assertFailsWith<IllegalStateException> { app.flip("home") }

        assertEquals(mapOf<String, Any>("data" to home), home.tabs)
    }

    @Test
    fun itIsNoPropOfTheScope_evenWithTheNameOfOne_andItsChangeDrawsNothing() = runTest {
        val app = App()
        app.flip("home")
        val home = app.home()
        var drawn = 0
        home.scope.setUpdater { drawn++ }

        home.tabs = mapOf("data" to home)
        home.title = "mine"

        assertEquals(0, drawn)
        assertEquals(listOf("title"), home.scope.declaredProps().map { it.first })
        assertEquals("Home", home.scope.title)
        assertEquals("mine", home.title)
    }

    @Test
    fun aMessageNamesItByItsPresenter() = runTest {
        val app = App()
        app.flip("home")
        val scope = app.home().scope
        assertEquals("HomePresenter.tabs", scope.nameOf(app.home().stateOf(HomePresenter::tabs)))
        assertEquals("HomeScope.title", scope.nameOf(Scope.Field(scope, "title", "")))
    }

    @Test
    fun scopesItHolds_belongToTheApplication() = runTest {
        val app = App()
        app.flip("home")
        val row = RowScope()

        val one = RowScope()

        app.home().rows = listOf(row)
        app.home().chosen = setOf(one)

        assertSame(app, row.application)
        assertSame(app, one.application)
    }

    @Test
    fun theRootScope_isThereOnceANavigationIsAccepted() = runTest {
        val app = App()
        assertNull(app.rootScope())
        app.flip("home")
        assertSame<Scope?>(app.home().scope, app.rootScope())
        app.release()
        assertNull(app.rootScope())
    }
}
