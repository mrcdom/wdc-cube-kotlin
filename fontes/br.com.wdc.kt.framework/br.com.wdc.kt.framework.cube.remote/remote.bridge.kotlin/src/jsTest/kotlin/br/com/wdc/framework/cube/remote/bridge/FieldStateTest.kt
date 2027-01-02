package br.com.wdc.framework.cube.remote.bridge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A form field's writer keeps the view's state of the field: what the host writes back meets what was typed. */
class FieldStateTest {

    private val vsid = "aaaaaaaaaaaa:1"

    @Test
    fun aValueWrittenBack_thatEqualsTheStateBeforeTheTyping_isStillAChangeTheViewSees() {
        val bridge = RemoteBridge()
        val binding = bridge.bindingOf(vsid)
        var draws = 0
        binding.onChange = { draws++ }

        binding.setScope(JSON.parse("""{"#":"$vsid","postalCode":"12345678"}"""))
        bridge.setField(vsid, "postalCode", "12345-6780")
        assertEquals("12345-6780", bridge.scopeOf(vsid).string("postalCode"))
        assertEquals(2, draws)

        binding.setScope(JSON.parse("""{"#":"$vsid","~":true,"postalCode":"12345678"}"""))
        assertEquals("12345678", bridge.scopeOf(vsid).string("postalCode"))

        bridge.setField(vsid, "postalCode", null)
        assertFalse(bridge.scopeOf(vsid).has("postalCode"))
    }

    @Test
    fun theValueGoesInTheFormDataToo_forTheNextEvent() {
        val bridge = RemoteBridge()
        bridge.setField(vsid, "street", "Main St")
        assertEquals("Main St", bridge.formMap[vsid]["street"] as String)
    }
}
