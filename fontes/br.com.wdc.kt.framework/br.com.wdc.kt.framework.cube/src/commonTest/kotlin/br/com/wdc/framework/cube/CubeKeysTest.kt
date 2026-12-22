package br.com.wdc.framework.cube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class CubeKeysTest {

    private class TestApp : CubeApplication(listOf(ROOT, TopKeys.PLACE, LeafKeys.PLACE)) {
        val calls = mutableListOf<String>()
        var stopHere = false
    }

    private class TestPresenter(app: TestApp) : AbstractCubePresenter<TestApp, EmptyScope>(app, EmptyScope()) {
        var received: CubeIntent? = null

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            received = intent
            return true
        }
    }

    private open class TopKeys protected constructor(app: TestApp, intent: CubeIntent?, place: CubeTreePlace) :
        CubeKeys<TestApp>(app, intent, place) {

        constructor(app: TestApp, intent: CubeIntent? = null) : this(app, intent, PLACE)

        companion object {
            val PLACE = ROOT.child("top") { app: TestApp -> TestPresenter(app) }
        }

        var page: Int
            get() = intent.getParameterAsInteger("tp-page") ?: 0
            set(value) = intent.setParameter("tp-page", value.takeIf { it > 0 })
    }

    private class LeafKeys(app: TestApp, intent: CubeIntent? = null) : TopKeys(app, intent, PLACE) {
        companion object {
            val PLACE = TopKeys.PLACE.child("leaf") { app: TestApp -> TestPresenter(app) }
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("keys") { app: TestApp ->
            TestRoot(app) { _, initialization, deepest ->
                app.calls += "init=$initialization deepest=$deepest"
                !app.stopHere
            }
        }
    }

    @Test
    fun aChild_knowsItsPath_andHasALargerIdThanItsParent() {
        assertSame(TopKeys.PLACE, LeafKeys.PLACE.parent)
        assertSame(ROOT, TopKeys.PLACE.parent)
        assertNull(ROOT.parent)
        assertEquals(listOf(ROOT, TopKeys.PLACE, LeafKeys.PLACE), LeafKeys.PLACE.path, "the root is the first step")
        assertEquals(listOf(ROOT), ROOT.path)
        assertSame(ROOT, LeafKeys.PLACE.root)
        assertTrue(TopKeys.PLACE in ROOT)
        assertTrue(TopKeys.PLACE.id > ROOT.id)
        assertTrue(LeafKeys.PLACE.id > TopKeys.PLACE.id)
        assertTrue(LeafKeys.PLACE in TopKeys.PLACE)
        assertFalse(TopKeys.PLACE in LeafKeys.PLACE)
        assertEquals("leaf", LeafKeys.PLACE.placeName, "the name is what the address carries, as given")
    }

    @Test
    fun aNameThatWouldBreakTheAddress_isRefused() {
        for (name in listOf("", " ", "a b", "a\tb", "a?b", "a&b", "a#b", "a=b")) {
            assertFailsWith<IllegalArgumentException>(name) { TopKeys.PLACE.child(name) { app: TestApp -> TestPresenter(app) } }
            assertFailsWith<IllegalArgumentException>(name) { CubeTreePlace.root(name) { app: TestApp -> TestPresenter(app) } }
        }
    }

    @Test
    fun flip_stepsThroughThePath_andKeepsWhatWasSet() = runTest {
        val app = TestApp()
        val keys = LeafKeys(app).apply { page = 3 }
        assertSame(LeafKeys.PLACE, keys.intent.place, "a new intent goes to the keys' place")

        assertTrue(keys.flip())
        assertNotNull(app.getPresenter(TopKeys.PLACE.id))
        assertNotNull(app.getPresenter(LeafKeys.PLACE.id))
        assertEquals(3, LeafKeys(app, keys.intent).page)

        assertTrue(TopKeys(app).flip())
        assertNull(app.getPresenter(LeafKeys.PLACE.id), "leaving the leaf releases its presenter")
        assertNotNull(app.getPresenter(TopKeys.PLACE.id))
    }

    @Test
    fun anAddress_resolvesAmongThePlacesOfTheApplication_andAnUnknownOneToTheRoot() = runTest {
        val app = TestApp()
        assertSame(LeafKeys.PLACE, app.placeOf("leaf"))
        assertSame(ROOT, app.rootPlace)
        assertSame(ROOT, app.placeOf("nowhere"))
        assertSame(ROOT, app.placeOf(null))

        assertTrue(app.flip("leaf?tp-page=2"))
        assertNotNull(app.getPresenter(LeafKeys.PLACE.id))
        val leaf = app.getPresenter(LeafKeys.PLACE.id) as TestPresenter
        assertEquals(2, LeafKeys(app, leaf.received).page, "the parameters of the address arrive")
    }

    @Test
    fun theListOfPlaces_refusesARepeatedName_noRootOrTwo_andAPlaceOfAnotherTree() {
        val twin = ROOT.child("top") { app: TestApp -> TestPresenter(app) }
        val otherRoot = CubeTreePlace.root("other-keys") { app: TestApp -> TestPresenter(app) }
        val stranger = otherRoot.child("stranger") { app: TestApp -> TestPresenter(app) }
        assertFailsWith<IllegalArgumentException> { object : CubeApplication(listOf(ROOT, TopKeys.PLACE, twin)) {} }
        assertFailsWith<IllegalArgumentException>("no root") { object : CubeApplication(listOf(TopKeys.PLACE)) {} }
        assertFailsWith<IllegalArgumentException>("two roots") { object : CubeApplication(listOf(ROOT, otherRoot)) {} }
        assertFailsWith<IllegalArgumentException>("another tree") { object : CubeApplication(listOf(ROOT, stranger)) {} }
        assertFailsWith<IllegalStateException>("no places, no root") { object : CubeApplication() {}.rootPlace }
    }

    @Test
    fun aPlaceOfAnotherTree_isNotNavigatedTo() = runTest {
        val stranger = CubeTreePlace.root("stranger-keys") { app: TestApp -> TestPresenter(app) }
        assertFailsWith<IllegalArgumentException> { TestApp().flip(stranger) }
    }

    @Test
    fun theRoot_isTheFirstStepOfEveryNavigation() = runTest {
        val app = TestApp()
        LeafKeys(app).flip()
        LeafKeys(app).flip()
        assertEquals(listOf("init=true deepest=false", "init=false deepest=false"), app.calls, "initialized once")
        assertNotNull(app.getPresenter(ROOT.id), "the root keeps its presenter")

        // to the root itself: the root is the deepest
        assertTrue(app.flip(ROOT))
        assertEquals("init=false deepest=true", app.calls.last())
        assertNull(app.getPresenter(TopKeys.PLACE.id), "the root alone keeps only its own presenter")
        assertNotNull(app.getPresenter(ROOT.id))

        // the root can stop the navigation at itself
        app.stopHere = true
        assertFalse(LeafKeys(app).flip())
        assertNull(app.getPresenter(TopKeys.PLACE.id))
    }
}
