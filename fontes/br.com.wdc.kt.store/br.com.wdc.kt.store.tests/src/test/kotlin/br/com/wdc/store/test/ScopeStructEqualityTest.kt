package br.com.wdc.store.test

import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.store.api.product.ProductStructs.ProductItem
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import java.io.File
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * The structures the scopes carry are equal by value: a field compares a new value with the one it holds, so a list of
 * equal items loaded again is no change, and a remote client does not get it again.
 */
class ScopeStructEqualityTest {

    init {
        JsonOutputFactory.installCommon()
    }

    private val presentationSources = File("../br.com.wdc.kt.store.presentation/src")

    @Test
    fun everyStructureAScopeCarries_isEqualByValue() {
        val structs = structsOf(scopeClasses())
        assertTrue(structs.size >= 4, "the scopes carry structures: $structs")
        for (struct in structs) {
            assertNotEquals(
                Any::class.java, struct.getMethod("equals", Any::class.java).declaringClass,
                "${struct.name} needs equals: an equal value set again would go to the client again",
            )
            assertNotEquals(
                Any::class.java, struct.getMethod("hashCode").declaringClass,
                "${struct.name} needs hashCode, with its equals",
            )
        }
    }

    @Test
    fun aListOfEqualProducts_loadedAgain_isNoChange() {
        val panel = ProductsPanelScope()
        panel.products = listOf(ProductInfo.of(product(12.5)))
        val since = panel.stamp()

        val again = listOf(ProductInfo.of(product(12.5)))
        assertNotSame(panel.products!![0], again[0])
        panel.products = again

        assertEquals(null, panel.write("p:1", output(), since, null), "not stamped again: nothing to send")
    }

    @Test
    fun aProductWhosePriceChanged_isAChange() {
        val panel = ProductsPanelScope()
        panel.products = listOf(ProductInfo.of(product(12.5)))
        val since = panel.stamp()

        panel.products = listOf(ProductInfo.of(product(99.0)))

        assertEquals(setOf("products"), panel.write("p:1", output(), since, null)?.fields)
    }

    /** Every class of the presentation that extends [Scope], found in its sources. */
    private fun scopeClasses(): List<Class<*>> {
        val declaration = Regex("""^class (\w+)(?:\([^)]*\))?\s*:\s*Scope\(\)""", RegexOption.MULTILINE)
        val classes = presentationSources.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.flatMap { file ->
            val text = file.readText()
            val pkg = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE).find(text)!!.groupValues[1]
            declaration.findAll(text).map { Class.forName("$pkg.${it.groupValues[1]}") }
        }.toList()
        assertTrue(classes.size >= 9, "scopes not found under ${presentationSources.absolutePath}")
        return classes
    }

    /**
     * The [ScopeValue] classes the getters of [owners] return, inside lists too, and those they carry in turn; a scope
     * held by one of them (a dialog of the framework, for one) is looked into as well.
     */
    private fun structsOf(owners: List<Class<*>>): Set<Class<*>> {
        val found = LinkedHashSet<Class<*>>()
        val seen = HashSet<Class<*>>(owners)
        val pending = ArrayDeque(owners)
        while (pending.isNotEmpty()) {
            val owner = pending.removeFirst()
            for (method in owner.declaredMethods) {
                if (!method.name.startsWith("get") || method.parameterCount != 0) continue
                for (type in classesIn(method.genericReturnType)) {
                    if (ScopeValue::class.java.isAssignableFrom(type) && found.add(type)) pending.add(type)
                    if (Scope::class.java.isAssignableFrom(type) && type != Scope::class.java && seen.add(type)) pending.add(type)
                }
            }
        }
        return found
    }

    private fun classesIn(type: Type): List<Class<*>> = when (type) {
        is Class<*> -> listOf(type)
        is ParameterizedType -> classesIn(type.rawType) + type.actualTypeArguments.flatMap(::classesIn)
        is WildcardType -> type.upperBounds.flatMap(::classesIn)
        else -> emptyList()
    }

    private fun output() = JsonOutputFactory.createStringOutput().output

    private fun product(price: Double) = ProductItem(id = 7, name = "Mug", price = price, description = "A mug")
}
