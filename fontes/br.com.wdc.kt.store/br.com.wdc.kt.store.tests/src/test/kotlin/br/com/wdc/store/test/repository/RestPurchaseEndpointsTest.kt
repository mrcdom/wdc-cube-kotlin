package br.com.wdc.store.test.repository

import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.store.domain.exception.BusinessException
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** The purchase HTTP contract seen from outside, without going through the client repository. */
class RestPurchaseEndpointsTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-purchase-endpoints")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private fun post(operation: String, body: String) = env.postJson("/api/repo/purchase/$operation", body)

    @Test
    fun projectedItems_withNegativeSlice_areRefused() {
        // the database refused the negative LIMIT/OFFSET, and the API answered 500
        for (slice in listOf(""""limit":-1""", """"offset":-1""")) {
            val body = """{"projection":{"id":1,"items":{"shape":{"id":1},$slice}}}"""
            val e = assertThrows(BusinessException::class.java, { post("fetch", body) }, slice)
            assertTrue(e.message!!.contains("negative"), e.message)
        }
    }

    @Test
    fun projectedItems_withASlice_stillWork() {
        val response = post("fetch", """{"projection":{"id":1,"items":{"shape":{"id":1},"limit":1,"offset":0}}}""")
        assertTrue(response.startsWith("""{"items":["""), response)
    }

    @Test
    fun aPurchaseDateThatIsNoIsoDateTime_isTheRequestsFault() {
        // in Java this was a 500 (the codec parsed it with no guard); here every body read answers 400 for it
        for (date in listOf("true", "\"x\"", "1", "\"2026-13-01T00:00:00Z\"")) {
            val e = assertThrows(InvalidRequestException::class.java, { post("insert", """{"entity":{"buyDate":$date}}""") }, date)
            assertTrue(e.message!!.startsWith("HTTP 400"), e.message)
        }
    }

    @Test
    fun aSliceNumberBelowZero_isRefused() {
        for (slice in listOf(""""limit":-1""", """"offset":-1""")) {
            val e = assertThrows(InvalidRequestException::class.java, { post("fetch", "{$slice}") }, slice)
            assertTrue(e.message!!.contains("negative"), e.message)
        }
        val e = assertThrows(InvalidRequestException::class.java) { post("fetch-page", """{"page":-1,"pageSize":10}""") }
        assertTrue(e.message!!.contains("negative"), e.message)
    }
}
