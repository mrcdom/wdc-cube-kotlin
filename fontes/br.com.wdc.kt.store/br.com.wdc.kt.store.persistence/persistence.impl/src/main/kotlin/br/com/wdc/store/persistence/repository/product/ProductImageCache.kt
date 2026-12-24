package br.com.wdc.store.persistence.repository.product

import br.com.wdc.framework.commons.log.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * The product images this instance already served, original and resized, so that each is read from the database and
 * resized once. An image saved here is dropped by [changed] — [ProductRepositoryImpl] calls it once a write of the
 * image, or a delete of the product, commits —, which also tells the [listeners][onChanged]: with several backend
 * instances, the ones that pass it on to the others, which drop it with [evict]. Whoever writes the products without
 * the repository (the database reset) calls [changedAll], which the listeners then installed pass on as a [clear].
 */
object ProductImageCache {

    private val LOG = Log.getLogger("ProductImageCache")

    private const val MAX_SIZE = 200

    // Key: "id" for the original, "id_size" for a resized one
    private val images = ConcurrentHashMap<String, ByteArray>()

    // The keys in the order they were first kept (one dropped meanwhile is skipped when its turn to go comes)
    private val order = java.util.concurrent.ConcurrentLinkedQueue<String>()

    private val listeners = CopyOnWriteArrayList<(productId: Long?) -> Unit>()

    /** The image kept under [key]: `"id"` for the original, `"id_size"` for a resized one. */
    operator fun get(key: String): ByteArray? = images[key]

    /**
     * Counts every drop. A read takes it before the database ([generation]) and keeps what it read only if no drop
     * came meanwhile ([put]): an image changed while it was being read — here or on another instance — is not put
     * back by the read that saw the old one.
     */
    private val drops = AtomicLong()

    /** Taken before reading an image from the database, and given back to [put]. */
    fun generation(): Long = drops.get()

    /** Keeps the image read, unless a drop came after [generation] — then what was read may be the old one. */
    fun put(key: String, bytes: ByteArray, generation: Long) {
        if (drops.get() != generation) return
        if (images.put(key, bytes) == null) order.add(key)
        // a drop came between the check and the put
        if (drops.get() != generation) images.remove(key, bytes)
        // full: the oldest go, so that what is asked for now is still kept. (It used to stop keeping anything: the
        // size of an image is the caller's to choose, and two hundred sizes asked once left every later request to
        // be read and resized again.)
        while (images.size > MAX_SIZE) images.remove(order.poll() ?: break)
    }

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
        drops.incrementAndGet()
        val ofTheProduct = { key: String -> key == "$productId" || key.startsWith("${productId}_") }
        images.keys.removeIf(ofTheProduct)
        order.removeIf(ofTheProduct)
    }

    /** Drops every image. */
    fun clear() {
        drops.incrementAndGet()
        images.clear()
        order.clear()
    }

    /** How many images are kept. */
    internal val size: Int get() = images.size

    /**
     * Calls [listener] with the product whose image changed on this instance, or `null` when every image may have
     * ([changedAll]). Closing the result stops it.
     */
    fun onChanged(listener: (productId: Long?) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }
}
