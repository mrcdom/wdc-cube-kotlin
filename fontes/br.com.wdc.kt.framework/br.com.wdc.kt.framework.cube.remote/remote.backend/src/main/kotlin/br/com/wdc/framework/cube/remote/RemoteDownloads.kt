package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.cube.Download
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The downloads a session offered its client ([Download]): each one a value of a scope, written as
 * `{"name", "type", "url"}`, its address relative to the session's (`dispatcher/<id>/`):
 * `download/<n>?exp=<epoch seconds>&sig=<signature>`. The address is good for this session only, until it expires;
 * a scope written again after that gets a new one. At most [MAX_OFFERED] are kept, the oldest let go of first.
 */
internal class RemoteDownloads(private val sessionId: String, private val security: RemoteAppSecurity) {

    companion object {
        /** How long an address is good for. */
        const val LIFETIME_SECONDS = 3600L

        /** The most downloads a session keeps offered. */
        const val MAX_OFFERED = 100
    }

    private class Offered(val id: String, val download: Download, val expiresAt: Long, val url: String)

    private val ids = AtomicLong()
    private val byDownload = IdentityHashMap<Download, Offered>()
    private val byId = LinkedHashMap<String, Offered>()

    /** The address of [download], offered now if it was not, or offered again if its address expired. */
    @Synchronized
    fun urlOf(download: Download, nowSeconds: Long): String {
        prune(nowSeconds)
        byDownload[download]?.let { return it.url }
        val id = ids.incrementAndGet().toString()
        val expiresAt = nowSeconds + LIFETIME_SECONDS
        val url = "download/$id?exp=$expiresAt&sig=${security.signDownload(sessionId, id, expiresAt)}"
        val offered = Offered(id, download, expiresAt, url)
        byDownload[download] = offered
        byId[id] = offered
        while (byId.size > MAX_OFFERED) forget(byId.values.first())
        return url
    }

    /**
     * The download an address names, when its signature is this session's and it has not expired; `null` otherwise —
     * a forged address, one of another session's, or one that expired.
     */
    @Synchronized
    fun find(id: String, expiresAt: String, signature: String, nowSeconds: Long): Download? {
        val expires = expiresAt.toLongOrNull() ?: return null
        if (expires <= nowSeconds || !security.verifyDownload(sessionId, id, expires, signature)) return null
        val offered = byId[id] ?: return null
        return if (offered.expiresAt == expires) offered.download else null
    }

    private fun prune(nowSeconds: Long) {
        val iterator = byId.values.iterator()
        while (iterator.hasNext()) {
            val offered = iterator.next()
            if (offered.expiresAt <= nowSeconds) {
                iterator.remove()
                byDownload.remove(offered.download)
            }
        }
    }

    private fun forget(offered: Offered) {
        byId.remove(offered.id)
        byDownload.remove(offered.download)
    }
}
