package br.com.wdc.framework.commons.storage

import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class PreferencesClientStorageTest {

    private val node = Preferences.userRoot().node("br/com/wdc/framework/commons/storage/test-${System.nanoTime()}")
    private val storage = PreferencesClientStorage(node)

    @AfterTest
    fun drop() = node.removeNode()

    @Test
    fun aValue_isKeptInTheNode_acrossInstances() {
        storage.set("lang", "en-US")
        assertEquals("en-US", PreferencesClientStorage(node).get("lang"))
        storage.remove("lang")
        assertNull(PreferencesClientStorage(node).get("lang"))
    }

    @Test
    fun theSecureView_keepsItsValueCiphered_andAnotherInstanceReadsIt() {
        storage.secure().set("auth.token", "a secret")

        assertEquals("a secret", PreferencesClientStorage(node).secure().get("auth.token"))
        assertFalse(node.keys().any { node.get(it, null)?.contains("a secret") == true }, "nothing in the clear")
        assertNull(storage.get("auth.token"), "the plain view does not see it")
    }

    @Test
    fun aSecureValue_thatWasTamperedWith_readsAsAbsent_andIsDropped() {
        storage.secure().set("auth.token", "a secret")
        val stored = node.keys().single { it.endsWith("auth.token") }
        node.put(stored, "AAAAAAAAAAAAAAAAAAAAAAAAAAAA")

        assertNull(storage.secure().get("auth.token"))
        assertNull(node.get(stored, null))
    }

    @Test
    fun aPlainKey_mayNotTakeTheSecureViewsPrefix() {
        assertFailsWith<IllegalArgumentException> { storage.set("_sec.x", "v") }
    }
}
