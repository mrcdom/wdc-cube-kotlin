package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An address's parameters come in the order of the path, root to deepest, whatever order the presenters' map keeps. */
class AddressOrderTest {

    private class App : CubeApplication(listOf(ROOT, SECTION, RECORD))

    /** Shows one parameter, which it writes back. */
    private class Shows(app: App, private val name: String) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        private var value: String? = null

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            value = intent.getParameterAsString(name, null)
            return true
        }

        override fun publishParameters(intent: CubeIntent) {
            intent.setParameter(name, value)
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("ao-root") { app: App -> Shows(app, "ro-a") }
        val SECTION = ROOT.child("ao-section") { app: App -> Shows(app, "se-b") }
        val RECORD = SECTION.child("ao-record") { app: App -> Shows(app, "re-c") }
    }

    @Test
    fun theParameters_comeFromTheRootDown_whateverTheMapsOrder() = runTest {
        val app = App()
        assertTrue(app.flip("ao-record?re-c=3&se-b=2&ro-a=1"))

        // the map of the presenters alive, kept in the order opposite to the path's
        val alive = app.presenterMap
        app.presenterMap = linkedMapOf<Int, CubePresenter>().apply {
            for (place in listOf(RECORD, SECTION, ROOT)) put(place.id, alive.getValue(place.id))
        }
        assertEquals(listOf(RECORD.id, SECTION.id, ROOT.id), app.presenterMap.keys.toList(), "the map's own order")

        assertEquals("ao-record?ro-a=1&se-b=2&re-c=3", app.newIntent().toString())
    }

    @Test
    fun keysBuiltWithoutAnIntent_startFromThatAddress() = runTest {
        val app = App()
        app.flip("ao-record?ro-a=1&se-b=2&re-c=3")

        val keys = object : CubeKeys<App>(app, null, RECORD) {}

        assertEquals("ao-record?ro-a=1&se-b=2&re-c=3", keys.intent.toString())
    }
}
