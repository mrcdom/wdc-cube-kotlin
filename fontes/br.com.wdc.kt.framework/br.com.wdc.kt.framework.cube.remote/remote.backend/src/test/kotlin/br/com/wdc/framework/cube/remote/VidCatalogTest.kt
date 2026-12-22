package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The catalog of vids says which client component paints each scope: two scopes with one vid would be painted by the
 * same component, and nothing would tell until the screen showed. The session refuses such a catalog when it is made.
 */
class VidCatalogTest {

    private class Page : Scope()
    private class Confirm : Scope()
    private class Alert : Scope()

    private class Host(vids: Map<KClass<out Scope>, String>) : CubeApplication() {
        val support = RemoteApplicationSupport(id = "vids", app = this, vids = vids, content = Page(), security = TEST_SECURITY)

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) = Unit
    }

    @Test
    fun aCatalogWithDistinctVids_isTaken() {
        Host(mapOf(Page::class to "aa0000000001", Confirm::class to "aa0000000002", Alert::class to "aa0000000003"))
    }

    @Test
    fun twoScopesWithTheSameVid_areRefused_byName() {
        val refused = assertFailsWith<IllegalArgumentException> {
            Host(mapOf(Page::class to "aa0000000001", Confirm::class to "aa0000000003", Alert::class to "aa0000000003"))
        }
        assertTrue(refused.message!!.contains("Confirm") && refused.message!!.contains("Alert"), refused.message)
    }

    @Test
    fun aScopeWithTheBrowsersVid_isRefused() {
        val refused = assertFailsWith<IllegalArgumentException> {
            Host(mapOf(Page::class to BrowserScope.VID))
        }
        assertTrue(refused.message!!.contains("Page"), refused.message)
    }
}
