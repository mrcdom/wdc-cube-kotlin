package br.com.wdc.framework.cube

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The intent names where the navigation goes, for every step: a guard hands the refused address to the sign-in. */
class NavigationTargetTest {

    private class App : CubeApplication(listOf(ROOT, SIGN_IN, STORE, PRODUCTS, PRODUCT)) {
        var signedIn = false

        /** The guard redirects over the intent in transit, as keys built from it do, instead of a new one. */
        var overTheSameIntent = false

        val seen = mutableListOf<String>()

        fun signIn(): SignIn = getPresenter(SIGN_IN.id) as SignIn
    }

    private open class Plain(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope()) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean = true
    }

    /** Above the store's sections: sends whoever is not signed in to the sign-in, with where they were going. */
    private class Guard(app: App) : Plain(app) {
        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.seen += intent.toString()
            if (app.signedIn) return true
            // read before the redirect: the redirect sets the place of the intent it is given to its own target
            val refused = intent.toString()
            val signIn = if (app.overTheSameIntent) intent else CubeIntent()
            signIn.setParameter("next", refused)
            app.flip(SIGN_IN, signIn)
            return false
        }
    }

    private class SignIn(app: App) : Plain(app) {
        var next: String? = null
        var target: CubePlace? = null

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            next = intent.getParameterAsString("next", null)
            target = intent.place
            return true
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("nt-root") { app: App -> Plain(app) }
        val SIGN_IN = ROOT.child("nt-sign-in") { app: App -> SignIn(app) }
        val STORE = ROOT.child("nt-store") { app: App -> Guard(app) }
        val PRODUCTS = STORE.child("nt-products") { app: App -> Plain(app) }
        val PRODUCT = PRODUCTS.child("nt-product") { app: App -> Plain(app) }
    }

    @Test
    fun aStepAboveTheTarget_readsTheTarget() = runTest {
        val app = App()
        app.signedIn = true

        assertTrue(app.flip("nt-product?unit=2&product=7"))

        assertEquals(listOf("nt-product?unit=2&product=7"), app.seen)
    }

    @Test
    fun theGuardHandsTheRefusedAddressToTheSignIn_whichGoesThereLater() = runTest {
        val app = App()

        assertFalse(app.flip("nt-products?unit=2"))

        assertEquals("nt-products?unit=2", app.signIn().next)
        assertSame(SIGN_IN, app.lastPlace)

        app.signedIn = true
        assertTrue(app.flip(app.signIn().next!!))
        assertSame(PRODUCTS, app.lastPlace)
    }

    @Test
    fun theGuardsOwnPlace_isAnAddressLikeAnyOther() = runTest {
        val app = App()

        app.flip("nt-store")

        assertEquals("nt-store", app.signIn().next)

        app.signedIn = true
        assertTrue(app.flip(app.signIn().next!!))
        assertSame(STORE, app.lastPlace)
    }

    @Test
    fun afterARedirect_theTargetIsTheLatest() = runTest {
        val app = App()

        app.flip("nt-products?unit=2")

        assertSame(SIGN_IN, app.signIn().target, "the redirect is a navigation of its own")
    }

    @Test
    fun aRedirectOverTheIntentInTransit_handsOnTheAddressReadBeforeIt_andMovesTheIntentToItsTarget() = runTest {
        val app = App()
        app.overTheSameIntent = true
        val intent = CubeIntent.parse("nt-products?unit=2")

        assertFalse(app.flip(intent))

        assertEquals("nt-products?unit=2", app.signIn().next)
        assertSame(SIGN_IN, app.signIn().target)
        assertSame(SIGN_IN, intent.place, "after the navigation, the intent names the last target set: the redirect's")
    }

    @Test
    fun anIntentGoesThroughEachPlaceOfItsPath_andNoOther() {
        val intent = CubeIntent()
        intent.place = PRODUCT

        assertTrue(intent.goesThrough(ROOT))
        assertTrue(intent.goesThrough(STORE))
        assertTrue(intent.goesThrough(PRODUCTS))
        assertTrue(intent.goesThrough(PRODUCT))
        assertFalse(intent.goesThrough(SIGN_IN))
        assertFalse(intent.goesThrough(null))
        assertFalse(CubeIntent().goesThrough(ROOT), "no place, no path")
        assertFalse(CubeIntent.parse("nt-product").goesThrough(ROOT), "a parsed place only carries a name")
    }
}
