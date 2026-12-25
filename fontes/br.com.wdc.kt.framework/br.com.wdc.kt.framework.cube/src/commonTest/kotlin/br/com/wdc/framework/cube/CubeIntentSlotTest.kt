package br.com.wdc.framework.cube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

/** [CubeIntent.showScope] hands a scope to the slot offered under a name, or fails naming the place. */
class CubeIntentSlotTest {

    @Test
    fun showScope_handsTheScopeToTheSlotOffered() {
        val intent = CubeIntent.parse("cart")
        var shown: Scope? = null
        intent.setScopeSlot("content", ScopeSlot { shown = it })
        val scope = EmptyScope()

        intent.showScope("content", scope)

        assertSame(scope, shown)
    }

    @Test
    fun showScope_withoutASlot_failsNamingThePlaceOfTheIntent_orTheOneGiven() {
        val intent = CubeIntent.parse("cart")

        val ofTheIntent = assertFailsWith<IllegalStateException> { intent.showScope("content", EmptyScope()) }
        assertEquals("cart: no slot was offered by its parent", ofTheIntent.message)

        val given = CubeIntent.parse("home").place
        val ofTheOneGiven = assertFailsWith<IllegalStateException> { intent.showScope("content", EmptyScope(), given) }
        assertEquals("home: no slot was offered by its parent", ofTheOneGiven.message)
    }
}
