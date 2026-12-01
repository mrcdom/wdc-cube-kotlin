package br.com.wdc.store.persistence.rest

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * The product images this instance already served, original and resized, so that each is read from the database and
 * resized once. An image saved here is dropped by [changed], which also tells the [listeners][onChanged] — with several
 * backend instances, the ones that pass it on to the others, which drop it with [evict].
 */
object ProductImageCache {

    private const val MAX_SIZE = 200

    // Key: "id" for the original, "id_size" for a resized one
    private val images = ConcurrentHashMap<String, ByteArray>()

    private val listeners = CopyOnWriteArrayList<(productId: Long) -> Unit>()

    internal operator fun get(key: String): ByteArray? = images[key]

    /**
     * Counts every drop. A read takes it before the database ([generation]) and keeps what it read only if no drop
     * came meanwhile ([put]): an image changed while it was being read — here or on another instance — is not put
     * back by the read that saw the old one.
     */
    private val drops = AtomicLong()

    /** Taken before reading an image from the database, and given back to [put]. */
    internal fun generation(): Long = drops.get()

    /** Keeps the image read, unless a drop came after [generation] — then what was read may be the old one. */
    internal fun put(key: String, bytes: ByteArray, generation: Long) {
        if (images.size >= MAX_SIZE || drops.get() != generation) return
        images[key] = bytes
        // a drop came between the check and the put
        if (drops.get() != generation) images.remove(key, bytes)
    }

    /** The image of [productId] changed here: drops it and tells the listeners. */
    internal fun changed(productId: Long) {
        evict(productId)
        for (listener in listeners) listener(productId)
    }

    /** Drops the image of [productId], original and resized, without telling anyone. */
    fun evict(productId: Long) {
        drops.incrementAndGet()
        images.keys.removeIf { it == "$productId" || it.startsWith("${productId}_") }
    }

    /** Drops every image. */
    fun clear() {
        drops.incrementAndGet()
        images.clear()
    }

    /** Calls [listener] with the product whose image changed on this instance. Closing the result stops it. */
    fun onChanged(listener: (productId: Long) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }
}
