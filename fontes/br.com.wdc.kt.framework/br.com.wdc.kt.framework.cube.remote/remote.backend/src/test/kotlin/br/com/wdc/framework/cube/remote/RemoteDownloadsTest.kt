package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.cube.Download
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A download's address: signed for its session, good until it expires, and only for the download it names. */
class RemoteDownloadsTest {

    private val now = 1_800_000_000L
    private val downloads = RemoteDownloads("session-a", TEST_SECURITY)

    private fun hello() = Download.of("hello.txt", "text/plain", "hello".encodeToByteArray())

    /** The id, the expiry and the signature of an address `download/<id>?exp=<exp>&sig=<sig>`. */
    private fun partsOf(url: String): List<String> =
        listOf(url.substring("download/".length, url.indexOf('?')), url.substringAfter("exp=").substringBefore('&'), url.substringAfter("sig="))

    private fun find(url: String, at: Long): Download? {
        val (id, exp, sig) = partsOf(url)
        return downloads.find(id, exp, sig, at)
    }

    @Test
    fun anAddress_findsItsDownload_untilItExpires() {
        val download = hello()
        val url = downloads.urlOf(download, now)
        assertSame(download, find(url, now))
        assertSame(download, find(url, now + RemoteDownloads.LIFETIME_SECONDS - 1))
        assertNull(find(url, now + RemoteDownloads.LIFETIME_SECONDS))
    }

    @Test
    fun theSameDownload_keepsItsAddress_andGetsANewOneOnceItExpired() {
        val download = hello()
        val url = downloads.urlOf(download, now)
        assertEquals(url, downloads.urlOf(download, now + 10))
        val later = downloads.urlOf(download, now + RemoteDownloads.LIFETIME_SECONDS)
        assertNotEquals(url, later)
        assertNotNull(find(later, now + RemoteDownloads.LIFETIME_SECONDS))
    }

    @Test
    fun anAddressOfAnotherSession_orChanged_isNotFound() {
        val (id, exp, sig) = partsOf(downloads.urlOf(hello(), now))

        val other = RemoteDownloads("session-b", TEST_SECURITY)
        other.urlOf(hello(), now)
        assertNull(other.find(id, exp, sig, now), "another session's signature")

        assertNull(downloads.find(id, (exp.toLong() + 3600).toString(), sig, now), "a later expiry")
        assertNull(downloads.find("2", exp, sig, now), "another id")
        assertNull(downloads.find(id, "soon", sig, now), "no number")
        assertNull(downloads.find(id, exp, "", now), "no signature")
    }

    @Test
    fun theOldest_isForgotten_pastTheMost() {
        val first = downloads.urlOf(hello(), now)
        var last = first
        repeat(RemoteDownloads.MAX_OFFERED) { last = downloads.urlOf(hello(), now) }
        assertNull(find(first, now))
        assertNotNull(find(last, now))
    }
}
