package br.com.wdc.store.persistence.repository.product

import br.com.wdc.framework.commons.log.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * The product images this instance already read, original and resized, so that each is read from the database and
 * resized once. [ProductRepositoryImpl] fills it and reads it ([ProductRepositoryImpl.fetchImage], outside a
 * transaction), and drops an image with [changed] once a write of the image, or a delete of the product, commits;
 * [changed] also tells the [listeners][onChanged]: with several backend instances, the ones that pass it on to the
 * others, which drop it with [evict]. Whoever writes the products without the repository (the database reset) calls
 * [changedAll], which the listeners then installed pass on as a [clear].
 */
object ProductImageCache {

    private val LOG = Log.getLogger("ProductImageCache")

    private const val MAX_SIZE = 200

    // Key: "id" for the original, "id_size" for a resized one ([keyOf]). In the order they were last asked for: when
    // full, the one asked for longest ago goes (least recently used)
    private val images = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>): Boolean = size > MAX_SIZE
    }

    private val listeners = CopyOnWriteArrayList<(productId: Long?) -> Unit>()

    /** The image of [productId] kept: the original, or with [size] the one resized to it. */
    operator fun get(productId: Long, size: Int? = null): ByteArray? = synchronized(images) { images[keyOf(productId, size)] }

    /**
     * Counts every drop. A read takes it before the database ([generation]) and keeps what it read only if no drop
     * came meanwhile ([put]): an image changed while it was being read — here or on another instance — is not put
     * back by the read that saw the old one.
     */
    private val drops = AtomicLong()

    /** Taken before reading an image from the database, and given back to [put]. */
    fun generation(): Long = drops.get()

    /**
     * Keeps the image of [productId] read (the original, or with [size] the one resized to it), unless a drop came
     * after [generation] — then what was read may be the old one.
     */
    fun put(productId: Long, size: Int?, bytes: ByteArray, generation: Long) {
        // under the lock a drop takes too: none comes between the check and the put
        synchronized(images) {
            if (drops.get() != generation) return
            // full: the one asked for longest ago goes, so that what is asked for now is still kept. (It used to stop
            // keeping anything: the size of an image is the caller's to choose, and two hundred sizes asked once left
            // every later request to be read and resized again.)
            images[keyOf(productId, size)] = bytes
        }
    }

    private fun keyOf(productId: Long, size: Int?): String = if (size == null) "$productId" else "${productId}_$size"

    /** The image of [productId] changed here: drops it and tells the listeners. */
    internal fun changed(productId: Long) {
        evict(productId)
        tell(productId)
    }

    /** Every image may have changed here (the products were written without the repository): drops them all and tells the listeners, with `null`. */
    fun changedAll() {
        clear()
        tell(null)
    }

    /** A listener that fails does not keep the others from hearing it, nor the write from completing. */
    private fun tell(productId: Long?) {
        for (listener in listeners) {
            try {
                listener(productId)
            } catch (e: Exception) {
                LOG.warn("An image change listener failed", e)
            }
        }
    }

    /** Drops the image of [productId], original and resized, without telling anyone. */
    fun evict(productId: Long) {
        synchronized(images) {
            drops.incrementAndGet()
            images.keys.removeIf { key -> key == "$productId" || key.startsWith("${productId}_") }
        }
    }

    /** Drops every image. */
    fun clear() {
        synchronized(images) {
            drops.incrementAndGet()
            images.clear()
        }
    }

    /** How many images are kept. */
    internal val size: Int get() = synchronized(images) { images.size }

    /**
     * Calls [listener] with the product whose image changed on this instance, or `null` when every image may have
     * ([changedAll]). Closing the result stops it.
     */
    fun onChanged(listener: (productId: Long?) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }
}
