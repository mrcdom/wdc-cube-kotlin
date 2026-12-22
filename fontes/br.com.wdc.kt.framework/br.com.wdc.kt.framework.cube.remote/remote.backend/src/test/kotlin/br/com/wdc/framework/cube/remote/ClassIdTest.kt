package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Each scope declares the id of the client component that draws it (`CLASS_ID`), as in the Java framework. Two classes
 * with one id would be drawn by the same component, and nothing would tell until the screen showed: the session refuses
 * the second class when it is drawn, naming both. A scope that declares no id is refused the same way.
 */
class ClassIdTest {

    class Page : Scope() {
        companion object {
            const val CLASS_ID = "aa0000000001"
        }
    }

    class Panel : Scope() {
        companion object {
            const val CLASS_ID = "aa0000000002"
        }
    }

    class SameAsPanel : Scope() {
        companion object {
            const val CLASS_ID = Panel.CLASS_ID
        }
    }

    class LikeTheBrowser : Scope() {
        companion object {
            const val CLASS_ID = BrowserScope.CLASS_ID
        }
    }

    class Undeclared : Scope()

    private class Host : CubeApplication() {
        val support = RemoteApplicationSupport(id = "ids", app = this, content = Page(), security = TEST_SECURITY)

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) = Unit
    }

    @Test
    fun aScope_isDrawnUnderTheIdItDeclares() {
        val host = Host()
        assertEquals(Page.CLASS_ID, host.support.viewOf(Page()).instanceId.substringBefore(":"))
        assertEquals(Page.CLASS_ID, host.support.viewOf(Page()).instanceId.substringBefore(":"), "a second scope of the same class")
    }

    @Test
    fun theFrameworksDialogs_carryTheJavaIds() {
        assertEquals("5d1c8e3a9f27", RemoteApplicationSupport.classIdOf(ConfirmScope::class.java))
        assertEquals("a84f2b6c03d9", RemoteApplicationSupport.classIdOf(AlertScope::class.java))
    }

    @Test
    fun aClassWithTheIdOfAnother_isRefused_namingBoth() {
        val host = Host()
        host.support.viewOf(Panel())
        val refused = assertFailsWith<IllegalStateException> { host.support.viewOf(SameAsPanel()) }
        val text = refused.message!!
        assertTrue(text.contains("SameAsPanel") && text.contains("\$Panel"), text)
    }

    @Test
    fun aClassWithTheBrowsersId_isRefused() {
        val refused = assertFailsWith<IllegalStateException> { Host().support.viewOf(LikeTheBrowser()) }
        assertTrue(refused.message!!.contains("LikeTheBrowser"), refused.message)
    }

    @Test
    fun aScopeThatDeclaresNoId_isRefused_byName() {
        val refused = assertFailsWith<IllegalStateException> { Host().support.viewOf(Undeclared()) }
        assertTrue(refused.message!!.contains("Undeclared"), refused.message)
    }

    @Test
    fun theRefusal_isPerSession() {
        Host().support.viewOf(Panel())
        Host().support.viewOf(SameAsPanel())
    }
}
