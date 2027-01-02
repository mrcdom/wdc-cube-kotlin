package br.com.wdc.framework.domain.entity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class KeyedEntityTest {

    private open class Book(var id: Long?, var title: String? = null) : KeyedEntity() {
        override val key get() = id
    }

    private class Atlas(id: Long?) : Book(id)

    private class Author(val id: Long?) : KeyedEntity() {
        override val key get() = id
    }

    private data class CopyKey(val bookId: Long, val shelf: String)

    private class Copy(val bookId: Long?, val shelf: String?) : KeyedEntity() {
        override val key get() = if (bookId == null || shelf == null) null else CopyKey(bookId, shelf)
    }

    @Test
    fun theSameKey_isTheSameEntity_whateverElseItHolds() {
        assertEquals(Book(1, "Dune"), Book(1, "Dune Messiah"))
        assertEquals(Book(1).hashCode(), Book(1, "Dune").hashCode())
        assertEquals(listOf(Book(1), Book(2)), listOf(Book(1), Book(2)))
        assertNotEquals(Book(1), Book(2))
        assertNotEquals(listOf(Book(1), Book(2)), listOf(Book(2), Book(1)))
    }

    @Test
    fun anEntityWithoutAKey_isOnlyItself() {
        val new = Book(null)
        assertEquals(new, new)
        assertNotEquals(new, Book(null))
        assertNotEquals(new, Book(1))
        assertNotEquals(Book(1), new)
    }

    @Test
    fun entitiesOfTwoClasses_areNeverEqual() {
        assertNotEquals<KeyedEntity>(Book(1), Author(1))
        assertNotEquals<KeyedEntity>(Book(1), Atlas(1))
        assertNotEquals<KeyedEntity>(Atlas(1), Book(1))
    }

    @Test
    fun aKeyOfTwoFields_isComparedByBoth() {
        assertEquals(Copy(1, "A"), Copy(1, "A"))
        assertNotEquals(Copy(1, "A"), Copy(1, "B"))
        assertNotEquals(Copy(1, null), Copy(1, null))
    }

    @Test
    fun anEntityInASet_isStillFoundOnceItHasAKey() {
        val new = Book(null)
        val books = hashSetOf(new, Book(2))
        new.id = 1
        assertTrue(new in books)
        assertTrue(Book(1) in books)
    }
}
