package br.com.wdc.framework.cube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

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
}
