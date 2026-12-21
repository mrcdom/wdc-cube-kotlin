package br.com.wdc.framework.commons.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InMemoryClientStorageTest {

    private val storage = InMemoryClientStorage()

    @Test
    fun aValue_comesBackAsKept_andNullRemovesIt() {
        storage.set("name", "Ana")
        assertEquals("Ana", storage.get("name"))

        storage.set("name", null)
        assertNull(storage.get("name"))

        storage.set("name", "Bia")
        storage.remove("name")
        assertNull(storage.get("name"))
    }

    @Test
    fun itIsItsOwnSecureView_andGivesNothingToSynchronize() {
        assertSame(storage, storage.secure())
        storage.set("k", "v")
        assertTrue(storage.all().isEmpty())
    }
}
