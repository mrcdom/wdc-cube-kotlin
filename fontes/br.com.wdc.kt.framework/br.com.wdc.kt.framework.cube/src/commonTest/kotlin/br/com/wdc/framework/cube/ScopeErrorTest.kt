package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ScopeErrorTest {

    init {
        JsonOutputFactory.installCommon()
    }

    private data class Text(val key: String) : ScopeValue {
        override fun writeJson(json: ExtensibleObjectOutput) {
            json.beginObject()
            json.name("key").value(key)
            json.endObject()
        }
    }

    private class FormScope : Scope() {
        var error: ScopeError<Text>? by field(null)
    }

    @Test
    fun anError_goesAsItsCodeAndItsMessage_andNoErrorIsLeftOut() {
        val scope = FormScope()
        assertEquals("""{"id":"f:1"}""", scope.toJson("f:1"))
        scope.error = ScopeError(3, Text("error.empty"))
        assertEquals("""{"id":"f:1","error":{"code":3,"message":{"key":"error.empty"}}}""", scope.toJson("f:1"))
    }

    @Test
    fun theSameError_isNoChange_andAnotherCodeIs() {
        val scope = FormScope()
        var changes = 0
        scope.setUpdater { changes++ }
        scope.error = ScopeError(3, Text("error.empty"))
        scope.error = ScopeError(3, Text("error.empty"))
        assertEquals(1, changes, "an equal error is not a change")
        scope.error = ScopeError(4, Text("error.empty"))
        assertEquals(2, changes, "the same message under another code is")
        scope.error = null
        assertEquals(3, changes)
    }

    private class PlainScope : Scope() {
        var error: ScopeError<String>? by field(null)
    }

    @Test
    fun aPlainText_isAMessageToo() {
        val scope = PlainScope().apply { error = ScopeError(2, "Name is required") }
        assertEquals("""{"id":"p:1","error":{"code":2,"message":"Name is required"}}""", scope.toJson("p:1"))
    }

    @Test
    fun codeZero_isNoError() {
        assertFailsWith<IllegalArgumentException> { ScopeError(0, Text("error.none")) }
    }
}
