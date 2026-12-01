package br.com.wdc.framework.commons.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The in-memory session storage of the desktop app and of each remote session. */
class JvmSessionStorageTest {

    private val storage: SessionStorage = JvmSessionStorage()

    @Test
    fun typedValues_comeBackAsStored_andAnAbsentKeyIsTheDefault() {
        storage.set("name", "Ana")
        storage.set("count", 3)
        storage.set("id", 9_000_000_000L)
        storage.set("ratio", 0.25)
        storage.set("on", false)

        assertEquals("Ana", storage.getString("name"))
        assertEquals(3, storage.getInt("count"))
        assertEquals(9_000_000_000L, storage.getLong("id"))
        assertEquals(0.25, storage.getDouble("ratio"))
        assertEquals(false, storage.getBoolean("on"))
        assertEquals(setOf("name", "count", "id", "ratio", "on"), storage.keys())
        assertEquals(5, storage.size)

        assertNull(storage.getString("absent"))
        assertNull(storage.getInt("absent"))
        assertNull(storage.getLong("absent"))
        assertNull(storage.getDouble("absent"))
        assertNull(storage.getBoolean("absent"))
        assertEquals("x", storage.getString("absent", "x"))
        assertEquals(1, storage.getInt("absent", 1))
        assertEquals(2L, storage.getLong("absent", 2L))
        assertEquals(1.5, storage.getDouble("absent", 1.5))
        assertEquals(true, storage.getBoolean("absent", true))

        // a value of another kind is not the value asked for: the default stands
        assertEquals(7, storage.getInt("name", 7))
        assertEquals(7L, storage.getLong("ratio", 7L))
        assertEquals(7.5, storage.getDouble("name", 7.5))
        assertEquals(true, storage.getBoolean("count", true))
    }

    @Test
    fun aNullValue_removesTheKey_likeRemoveAndClear() {
        val noText: String? = null
        val noInt: Int? = null
        val noLong: Long? = null
        val noDouble: Double? = null
        val noFlag: Boolean? = null
        for (key in listOf("a", "b", "c", "d", "e", "f", "g")) storage.set(key, "kept")

        storage.set("a", noText)
        storage.set("b", noInt)
        storage.set("c", noLong)
        storage.set("d", noDouble)
        storage.set("e", noFlag)
        assertEquals(setOf("f", "g"), storage.keys())
        assertFalse(storage.contains("a"))
        assertTrue(storage.contains("f"))

        storage.remove("f")
        assertFalse(storage.contains("f"))
        assertEquals(1, storage.size)

        storage.clear()
        assertEquals(0, storage.size)
        assertNull(storage.getString("g"))
    }
}
