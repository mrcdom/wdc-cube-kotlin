package br.com.wdc.framework.cube.util

import br.com.wdc.framework.cube.CubeIntent
import kotlin.test.Test
import kotlin.test.assertEquals

/** What [QueryStringBuilder] writes: RFC 3986's unreserved characters as they are, the rest percent-encoded. */
class QueryStringBuilderTest {

    private fun write(parameters: Map<String, Any?>): String = QueryStringBuilder().apply { append(parameters) }.toString()

    @Test
    fun aSpaceIsPercentTwenty_notAPlus() {
        assertEquals("msg=hello%20world", write(mapOf("msg" to "hello world")))
    }

    @Test
    fun theUnreservedCharacters_goAsTheyAre_andTheRestIsEncoded() {
        assertEquals("v=aZ09-._~", write(mapOf("v" to "aZ09-._~")))
        assertEquals("v=%2A%2B%26%3D%25%2F%3F%23", write(mapOf("v" to "*+&=%/?#")))
    }

    @Test
    fun anEmptyValue_isWritten_andReadsBackEmpty() {
        val written = write(mapOf("a" to "", "b" to "1"))
        assertEquals("a=&b=1", written)
        val intent = CubeIntent().also { QueryStringParser.parse(it, written) }
        assertEquals("", intent.getParameterValue("a"))
    }

    @Test
    fun whatIsWritten_readsBackTheSame() {
        for (value in listOf("hello world", "a+b", "x&y=z", "100%", "~tilde*star", "ação", "😀", "")) {
            val intent = CubeIntent().also { QueryStringParser.parse(it, write(mapOf("k y" to value))) }
            assertEquals(value, intent.getParameterValue("k y"), value)
        }
    }

    @Test
    fun aPrimitiveArray_repeatsTheName_likeAList() {
        assertEquals("n=1&n=2", write(mapOf("n" to intArrayOf(1, 2))))
        assertEquals("n=1&n=2", write(mapOf("n" to longArrayOf(1L, 2L))))
        assertEquals("b=true", write(mapOf("b" to booleanArrayOf(true))))
        assertEquals("n=1&n=2", write(mapOf("n" to linkedSetOf(1, 2))))
    }
}
