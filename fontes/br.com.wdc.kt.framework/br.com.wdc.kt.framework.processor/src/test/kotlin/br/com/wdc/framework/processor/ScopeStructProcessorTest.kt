package br.com.wdc.framework.processor

import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.cube.ScopeValue
import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.configureKsp
import kotlin.test.Test
import kotlin.test.assertEquals
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi

/** The JSON generated for a structure of a scope, compiled in the test, and what the processor refuses. */
@OptIn(ExperimentalCompilerApi::class)
class ScopeStructProcessorTest {

    private val imports = """
        package sample.`in`

        import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
        import br.com.wdc.framework.commons.lang.SortTerm
        import br.com.wdc.framework.cube.Download
        import br.com.wdc.framework.cube.ScopeStruct
        import br.com.wdc.framework.cube.ScopeValue
        import kotlinx.datetime.LocalDate

    """.trimIndent()

    private fun compile(source: String): JvmCompilationResult = KotlinCompilation().apply {
        sources = listOf(SourceFile.kotlin("Structs.kt", imports + source))
        inheritClassPath = true
        messageOutputStream = System.out
        configureKsp { symbolProcessorProviders += ScopeStructProcessorProvider() }
    }.compile()

    /** The first error of a compilation that failed, as the processor said it. */
    private fun error(source: String): String {
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        return result.messages.lines().first { it.startsWith("e: ") && "Error occurred in KSP" !in it }.substringAfter(": ").substringAfter(": ")
    }

    @Test
    fun eachParameter_goesUnderItsNameInItsOrder_andANullIsLeftOut() {
        val result = compile(
            """
            typealias Names = List<String>
            typealias Rows<T> = List<T>
            typealias Text = String?
            enum class Size { SMALL }
            object Shop {
                @ScopeStruct
                data class Part(val code: String?, val size: Size) : ScopeValue {
                    override fun writeJson(json: ExtensibleObjectOutput) = ShopPartJson.write(json, this)
                }
            }
            @ScopeStruct
            data class Order(
                val id: Long, val count: Int, val price: Double?, val gift: Boolean, val day: LocalDate, val `in`: String?,
                val file: Download, val parts: Rows<Shop.Part>, val names: Names?, val more: Map<String, Any>, val main: Shop.Part?,
                val order: ArrayList<SortTerm<Size>>,
                val text: Text, val `two words`: Int?,
            ) : ScopeValue {
                val label: String get() = "not a parameter"
                override fun writeJson(json: ExtensibleObjectOutput) = OrderJson.write(json, this)
            }
            object Made {
                private val part = Shop.Part("p", Size.SMALL)
                private val file = Download.of("a.txt", "text/plain", ByteArray(0))
                @JvmField val full: ScopeValue =
                    Order(7, 2, 1.5, true, LocalDate(2027, 1, 2), "i", file, listOf(part), listOf("n"), mapOf("k" to 1), part,
                        arrayListOf(SortTerm(Size.SMALL, true)), "t", 2)
                @JvmField val bare: ScopeValue = Order(7, 2, null, false, LocalDate(2027, 1, 2), null, file, emptyList(), null, emptyMap(), null, arrayListOf(), null, null)
            }
            """.trimIndent(),
        )
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        fun json(field: String): String {
            val value = result.classLoader.loadClass("sample.in.Made").getField(field).get(null) as ScopeValue
            return JsonStreamWriter().also { value.writeJson(it) }.result()
        }
        assertEquals(
            """{"id":7,"count":2,"price":1.5,"gift":true,"day":"2027-01-02","in":"i","file":{"name":"a.txt","type":"text/plain"},""" +
                """"parts":[{"code":"p","size":"SMALL"}],"names":["n"],"more":{"k":1},"main":{"code":"p","size":"SMALL"},"order":[{"field":"SMALL","descending":true}],"text":"t","two words":2}""",
            json("full"),
        )
        assertEquals(
            """{"id":7,"count":2,"gift":false,"day":"2027-01-02","file":{"name":"a.txt","type":"text/plain"},"parts":[],"more":{},"order":[]}""",
            json("bare"),
        )
    }

    @Test
    fun whatTheProcessorCannotWrite_isRefused() {
        val writes = "override fun writeJson(json: ExtensibleObjectOutput) = XJson.write(json, this)"
        fun holding(parameter: String) = error("class Tab\n@ScopeStruct data class X($parameter) : ScopeValue { $writes }")
        val data = "which does not go to a remote view: a text, a number, a Boolean, an enum, a day, a moment, a time, a SortTerm, " +
            "a Download, a ScopeValue, or a list or a map of them does"

        assertEquals("'tab' holds a Tab, $data", holding("val tab: Tab"))
        assertEquals("'tabs' does not say what its List holds", holding("val tabs: List<*>"))
        assertEquals(
            "XAJson is already the generated object of XA: rename one of the two",
            error(
                "@ScopeStruct data class XA(val id: Long) : ScopeValue { override fun writeJson(json: ExtensibleObjectOutput) = XAJson.write(json, this) }\n" +
                    "object X { @ScopeStruct data class A(val id: Long) : ScopeValue { override fun writeJson(json: ExtensibleObjectOutput) = XAJson.write(json, this) } }",
            ),
        )
        assertEquals("'tabs' holds a Tab, $data", holding("val tabs: List<Tab>?"))
        assertEquals(
            "A parameter of a @ScopeStruct is a val: changed in place, no field would tell the change",
            holding("var id: Long"),
        )
        assertEquals("'id' is private, and every parameter of a @ScopeStruct goes to the client", holding("private val id: Long"))
        assertEquals(
            "@ScopeStruct marks a data class: a scope's field tells a change by its equality",
            error("@ScopeStruct class X(val id: Long) : ScopeValue { $writes }"),
        )
        assertEquals(
            "A @ScopeStruct has no type parameters: what one holds is not known to be data",
            error("@ScopeStruct data class X<T>(val id: T) : ScopeValue { $writes }"),
        )
        assertEquals(
            "A @ScopeStruct is not private: the object that writes it, of its package, reads it",
            error("@ScopeStruct private data class X(val id: Long) : ScopeValue { $writes }"),
        )
        val declare = "A @ScopeStruct is a ScopeValue written by its generated object: declare $writes"
        assertEquals(declare, error("@ScopeStruct data class X(val id: Long) : ScopeValue"))
        assertEquals(declare, error("@ScopeStruct data class X(val id: Long)"))
    }
}
