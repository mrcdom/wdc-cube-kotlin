package br.com.wdc.framework.cube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a form value's failure says: the client's mistake, but for a ciphered value the server cannot decipher. */
class FormParamTest {

    private val plain = object : CubeApplication() {
        override fun updateHistory() {}
    }

    @Test
    fun aNumber_reads_andOneNotSent_isNull() {
        assertEquals(3, FormParam.asInt("p.quantity").read(mapOf("p.quantity" to "3")))
        assertNull(FormParam.asInt("p.quantity").read(emptyMap()))
    }

    @Test
    fun aValueThatDoesNotConvert_isTheClients() {
        assertFailsWith<ClientInputException> { FormParam.asInt("p.quantity").read(mapOf("p.quantity" to "1.5")) }
        assertFailsWith<ClientInputException> { FormParam.asLong("p.id").read(mapOf("p.id" to "x")) }
    }

    @Test
    fun aDecoderThatFails_anyWay_isTheClients() {
        val state = FormParam.of("p.a") { throw IllegalStateException("no") }
        val unsupported = FormParam.of("p.b") { throw UnsupportedOperationException("no") }
        assertFailsWith<ClientInputException> { state.read(mapOf("p.a" to "1"), plain) }
        assertFailsWith<ClientInputException> { unsupported.read(mapOf("p.b" to "1"), plain) }
    }

    @Test
    fun aCipheredValue_theApplicationCannotDecipherYet_isTheClients() {
        // a value ciphered before the connection has its key: the client sent it too soon
        val early = object : CubeApplication() {
            override fun updateHistory() {}
            override fun decipherClientValue(text: String): String = throw ClientInputException("no key yet")
        }
        assertFailsWith<ClientInputException> { FormParam.ciphered("p.secret").read(mapOf("p.secret" to "x"), early) }
    }

    @Test
    fun anEnum_readsByItsConstantsName_andNoneIsNull() {
        val severity = FormParam.asEnum<AlertSeverity>("p.severity")
        assertEquals(AlertSeverity.WARNING, severity.read(mapOf("p.severity" to "WARNING")))
        // absent, null and the "every one" choice's "" are none
        assertNull(severity.read(emptyMap()))
        assertNull(severity.read(mapOf("p.severity" to null)))
        assertNull(severity.read(mapOf("p.severity" to "")))
    }

    @Test
    fun anEnumsNameItDoesNotHave_isTheClients() {
        val severity = FormParam.asEnum<AlertSeverity>("p.severity")
        for (value in listOf("warning", "NOTICE", " ")) {
            assertFailsWith<ClientInputException>(value) { severity.read(mapOf("p.severity" to value)) }
        }
    }

    @Test
    fun theClientsText_isCutShort_inTheFailure_ofANumberADayAnEnumAndAnOrder() {
        val long = "x".repeat(FormParam.QUOTED_MAX + 10)
        val cut = "'" + "x".repeat(FormParam.QUOTED_MAX) + "…'"
        val failures = listOf(
            FormParam.asInt("p.quantity"),
            FormParam.asLong("p.id"),
            FormParam.asDate("p.day"),
            FormParam.asEnum<AlertSeverity>("p.severity"),
            FormParam.asSort<SortTermsTest.ProductSort>("p.sort"),
        ).map { param -> assertFailsWith<ClientInputException> { param.read(mapOf(param.name to long)) } }
        for (failure in failures) {
            assertTrue(cut in failure.message!!, failure.message)
            // nowhere in the chain of causes, which a log line prints whole
            for (cause in generateSequence<Throwable>(failure) { it.cause }) {
                assertTrue(long !in cause.message.orEmpty(), cause.message)
            }
        }
        assertEquals("'short'", FormParam.quoted("short"))
    }

    @Test
    fun aWholeNumberSentAsADouble_reads() {
        assertEquals(42L, FormParam.asLong("p.id").read(mapOf("p.id" to 42.0)))
        assertEquals(3, FormParam.asInt("p.page").read(mapOf("p.page" to 3.0)))
    }

    @Test
    fun aNumberThatIsNotTheWholeOneAsked_isTheClients() {
        for (value in listOf(2.9, 1e30, Double.NaN)) {
            assertFailsWith<ClientInputException>("$value") { FormParam.asLong("p.id").read(mapOf("p.id" to value)) }
        }
        assertFailsWith<ClientInputException> { FormParam.asInt("p.page").read(mapOf("p.page" to 4294967297.0)) }
    }

    @Test
    fun aCipheredValueReadWithNoApplication_isTheServers() {
        assertFailsWith<IllegalStateException> { FormParam.ciphered("p.secret").read(mapOf("p.secret" to "c2VjcmV0")) }
    }

    @Test
    fun aCipheredValueSentBeforeTheKey_isTheClients() {
        // the remote host before its connection agreed a key
        val keyless = object : CubeApplication() {
            override fun updateHistory() {}
            override fun decipherClientValue(text: String): String = throw IllegalStateException("no key agreed")
        }
        assertFailsWith<ClientInputException> { FormParam.ciphered("p.secret").read(mapOf("p.secret" to "c2VjcmV0"), keyless) }
    }

    @Test
    fun aCipheredValueInAnApplicationWithNoRemoteClient_isTheServers() {
        assertFailsWith<UnsupportedOperationException> {
            FormParam.ciphered("p.secret").read(mapOf("p.secret" to "c2VjcmV0"), plain)
        }
    }
}
