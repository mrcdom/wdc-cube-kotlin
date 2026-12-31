package br.com.wdc.framework.cube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** A prop is declared with its name, the property's: the scope refuses one given twice. */
class PropNameTest {

    private class NamedScope : Scope() {
        var title: String by prop("Pets")
        var rows: List<Scope> by scopes()
        var cpf: String? by field(FormParam.asString("cpf"), "")
        var cpfError: String? by markOf(::cpf)
    }

    private open class TitledScope : Scope() {
        open var title: String by prop("")
    }

    /** An override of a declared property declares it again: the view would get two values under one name. */
    private class RetitledScope : TitledScope() {
        override var title: String by prop("again")
    }

    @Test
    fun eachProp_goesByTheNameItWasDeclaredWith_aMarkByItsFields() {
        val scope = NamedScope()
        assertEquals(listOf("title", "rows", "cpf", "cpfError"), scope.declaredProps().map { it.first })
        assertEquals(listOf(Triple<String, Int?, String?>("cpf", null, "cpfError")), scope.declaredFormFields())
    }

    @Test
    fun aNameGivenTwice_isRefused() {
        val e = assertFailsWith<IllegalArgumentException> { RetitledScope() }
        assertEquals("RetitledScope.title is declared twice: each prop goes to the client by its own name", e.message)
        assertEquals("", TitledScope().title, "declared once, it is a prop as any other")
    }

    @Test
    fun aForm_sOwnState_hasNoName() {
        val scope = NamedScope()
        scope.unsentState("checked", false)
        scope.unsentState("checked", true)
        assertEquals(listOf("title", "rows", "cpf", "cpfError"), scope.declaredProps().map { it.first })
    }
}
