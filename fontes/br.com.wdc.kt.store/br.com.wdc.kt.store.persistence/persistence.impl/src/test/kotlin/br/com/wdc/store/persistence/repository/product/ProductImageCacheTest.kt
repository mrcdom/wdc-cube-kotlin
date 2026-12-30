package br.com.wdc.store.persistence.repository.product

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** An image read before a change is not put back in the cache after it. */
class ProductImageCacheTest {

    @AfterTest
    fun clear() = ProductImageCache.clear()

    private val old = byteArrayOf(1)
    private val new = byteArrayOf(2)

    @Test
    fun anImageReadWithNoChangeMeanwhile_isKept() {
        val generation = ProductImageCache.generation()
        ProductImageCache.put(7, null, old, generation)
        assertContentEquals(old, ProductImageCache[7])
    }

    @Test
    fun anImageChangedWhileItWasBeingRead_isNotPutBack_byTheReadThatSawTheOldOne() {
        // a read takes the generation, and reads the old image from the database...
        val generation = ProductImageCache.generation()
        // ...the image changes meanwhile, here (changed) or on another instance (evict)...
        ProductImageCache.changed(7)
        // ...and the read comes back with what it saw
        ProductImageCache.put(7, null, old, generation)
        ProductImageCache.put(7, 64, old, generation)
        assertNull(ProductImageCache[7], "the old image was served for as long as the cache lived")
        assertNull(ProductImageCache[7, 64])

        // the next read sees the new one, and keeps it
        ProductImageCache.put(7, null, new, ProductImageCache.generation())
        assertContentEquals(new, ProductImageCache[7])
    }

    @Test
    fun aDropOfAnyImage_orOfAll_countsToo() {
        for (drop in listOf<() -> Unit>({ ProductImageCache.evict(99) }, { ProductImageCache.clear() })) {
            val generation = ProductImageCache.generation()
            drop()
            ProductImageCache.put(7, null, old, generation)
            assertNull(ProductImageCache[7])
        }
    }

    @Test
    fun whenFull_theOldestGo_andWhatIsAskedForNowIsStillKept() {
        // the size of an image is the caller's to choose: many sizes asked once must not leave the cache keeping nothing
        val generation = ProductImageCache.generation()
        for (size in 1..300) ProductImageCache.put(7, size, old, generation)

        assertEquals(200, ProductImageCache.size)
        assertNull(ProductImageCache[7, 1], "the first ones went")
        assertContentEquals(old, ProductImageCache[7, 300], "the latest is kept")

        // an image dropped meanwhile does not count as one to go
        ProductImageCache.evict(7)
        assertEquals(0, ProductImageCache.size)
        val after = ProductImageCache.generation()
        for (size in 1..200) ProductImageCache.put(8, size, new, after)
        assertContentEquals(new, ProductImageCache[8, 1])
    }

    @Test
    fun aChangeOfAll_dropsEveryImage_andTellsTheListenersWithNoProduct_evenPastOneThatFails() {
        ProductImageCache.put(7, null, old, ProductImageCache.generation())
        val heard = ArrayList<Long?>()
        ProductImageCache.onChanged { error("a listener that fails") }.use {
            ProductImageCache.onChanged { heard += it }.use {
                ProductImageCache.changedAll()
            }
        }
        assertNull(ProductImageCache[7])
        assertEquals(listOf<Long?>(null), heard)
    }

    @Test
    fun whenFull_anImageAskedForAgain_staysAndTheOneAskedForLongestAgoGoes() {
        val generation = ProductImageCache.generation()
        for (size in 1..200) ProductImageCache.put(7, size, old, generation)
        assertContentEquals(old, ProductImageCache[7, 1], "asked for again")

        ProductImageCache.put(7, 201, old, generation)

        assertEquals(200, ProductImageCache.size)
        assertContentEquals(old, ProductImageCache[7, 1], "kept: it was asked for last but one")
        assertNull(ProductImageCache[7, 2], "the one asked for longest ago went")
    }
}
