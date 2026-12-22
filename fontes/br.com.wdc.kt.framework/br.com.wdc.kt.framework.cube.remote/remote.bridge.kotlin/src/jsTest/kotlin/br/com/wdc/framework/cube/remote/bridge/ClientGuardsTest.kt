package br.com.wdc.framework.cube.remote.bridge

import br.com.wdc.framework.commons.storage.ClientStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the client takes and refuses, as the TypeScript bridge and the Java framework's do (ADR 0083). */
class ClientGuardsTest {

    /** A session scope in memory that gives its entries to the host, as the browser's does. */
    private class MemoryStore : ClientStorage {
        val map = LinkedHashMap<String, String>()
        override fun get(key: String): String? = map[key]
        override fun set(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun all(): Map<String, String> = map.toMap()
        override fun secure(): ClientStorage = this
    }

    @Test
    fun aMessageThatIsNoJsonObject_isNoneOfTheProtocols() {
        assertNull(parsedHostMessage("this is not JSON"))
        assertNull(parsedHostMessage("null"))
        assertNull(parsedHostMessage("[1,2]"))
        assertNull(parsedHostMessage("42"))
        assertEquals(3, assertNotNull(parsedHostMessage("""{"requestId":3}""")).requestId as Int)
    }

    @Test
    fun theSessionScope_keepsTheBridgesOwnKeysToItself_inAnEmptyNamespace() {
        val store = MemoryStore()
        store.map["app_id"] = "the-tab"
        store.map["app_reloaded_for_session"] = "1"
        store.map["cart"] = "[]"
        assertTrue("app_id" in RemoteBridge.BRIDGE_KEYS && "app_reloaded_for_session" in RemoteBridge.BRIDGE_KEYS)
        val guarded = BridgeKeysGuard(store, "")

        assertEquals(mapOf("cart" to "[]"), guarded.all())
        guarded.set("app_id", "the-app-says")
        guarded.remove("app_reloaded_for_session")
        assertEquals("the-tab", store.map["app_id"])
        assertEquals("1", store.map["app_reloaded_for_session"])

        // the application's own keys go through
        guarded.set("cart", "[1]")
        assertEquals("[1]", guarded.get("cart"))
    }

    @Test
    fun aValueTakenAway_redrawsTheViewOnlyWhenItWasThere() {
        val binding = ViewBinding(RemoteBridge.BROWSER_VSID)
        binding.setScope(JSON.parse("""{"#":"${RemoteBridge.BROWSER_VSID}","contentViewId":"aaaaaaaaaaaa:1","error":{"delay":0}}"""))
        var redraws = 0
        binding.onChange = { redraws++ }

        binding.remove("error")
        assertNull(binding.scope.obj("error"))
        assertEquals(false, js("Object.prototype.hasOwnProperty").call(binding.values, "error"), "the key itself is gone")
        assertEquals(1, redraws)

        binding.remove("error")
        assertEquals(1, redraws, "nothing to take away: no redraw")
    }
}
