package br.com.wdc.framework.cube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

/** [CubeIntent.showScope] hands a scope to the slot offered under a name, or fails naming the place given. */
class CubeIntentSlotTest {

    @Test
    fun showScope_handsTheScopeToTheSlotOffered() {
        val intent = CubeIntent.parse("cart")
        var shown: Scope? = null
        intent.setScopeSlot("content", ScopeSlot { shown = it })
        val scope = EmptyScope()

        intent.showScope("content", scope, intent.place)

        assertSame(scope, shown)
    }

    @Test
    fun showScope_withoutASlot_failsNamingThePlaceGiven() {
        val intent = CubeIntent.parse("cart")
        val given = CubeIntent.parse("home").place

        val failure = assertFailsWith<IllegalStateException> { intent.showScope("content", EmptyScope(), given) }

        assertEquals("home: no slot was offered by its parent", failure.message)
    }
}
