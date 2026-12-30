package br.com.wdc.framework.codegen

import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** The design tokens as each target writes them, and the modes of the CSS. */
class GenerateDesignTokensTest {

    private val tokens = """
        {
          "color": { "${'$'}type": "color", "primary": { "${'$'}value": "#3366FF" }, "overlay": { "${'$'}value": "#00000080" } },
          "space": { "${'$'}type": "dimension", "md": { "${'$'}value": "16px" } }
        }
    """.trimIndent()

    private fun config(base: Path) = GenerateDesignTokens.Config(base)
        .withSource(Path.of("tokens.json"))
        .withPrefix("books")
        .withObjectName("BooksTokens")
        .withKotlin(Path.of("kt"), "books.design")
        .withTypeScript(Path.of("ts/tokens.ts"))
        .withCss(Path.of("css/tokens.css"))

    @Test
    fun eachTarget_writesTheTokens(@TempDir base: Path) {
        base.resolve("tokens.json").writeText(tokens)
        val files = GenerateDesignTokens.render(config(base))
        assertEquals(listOf("kt/BooksTokens.kt", "ts/tokens.ts", "css/tokens.css"), files.files.keys.map { it.toString() })
        val kotlin = files.content("BooksTokens.kt")
        assertTrue(kotlin.contains("package books.design"), kotlin)
        assertTrue(kotlin.contains("const val Primary: Long = 0xFF3366FFL"), kotlin)
        assertTrue(kotlin.contains("const val Overlay: Long = 0x80000000L"), kotlin)
        assertTrue(kotlin.contains("const val Md: Int = 16"), kotlin)
        assertTrue(files.content("tokens.ts").contains("primary: '#3366FF',"))
        assertEquals(
            """
            /* Generated from tokens.json by GenerateDesignTokens: do not edit. */
            :root {
              --books-color-primary: #3366FF;
              --books-color-overlay: rgba(0, 0, 0, 0.5);
              --books-space-md: 16px;
            }

            """.trimIndent(),
            files.content("tokens.css"),
        )
    }

    @Test
    fun aMode_isWrittenUnderItsSelector_withOnlyTheTokensItChanges(@TempDir base: Path) {
        base.resolve("tokens.json").writeText(tokens)
        base.resolve("tokens.dark.json").writeText("""{ "color": { "${'$'}type": "color", "primary": { "${'$'}value": "#99BBFF" } } }""")
        val css = GenerateDesignTokens.render(config(base).withMode("dark", "[data-theme=\"dark\"]")).content("tokens.css")
        assertTrue(css.endsWith("[data-theme=\"dark\"] {\n  --books-color-primary: #99BBFF;\n}\n"), css)
        val kotlin = GenerateDesignTokens.render(config(base).withMode("dark", "[data-theme=\"dark\"]")).content("BooksTokens.kt")
        assertTrue(kotlin.contains("0xFF3366FFL") && !kotlin.contains("0xFF99BBFFL"), "the other targets hold the base")
    }

    @Test
    fun aModeWithATokenTheBaseHasNot_orOfAnotherType_orWithoutItsFile_isRefused(@TempDir base: Path) {
        base.resolve("tokens.json").writeText(tokens)
        val dark = config(base).withMode("dark", "[data-theme=\"dark\"]")

        base.resolve("tokens.dark.json").writeText("""{ "color": { "${'$'}type": "color", "accent": { "${'$'}value": "#FF0000" } } }""")
        assertEquals(
            "The mode dark has tokens the base has not: [color-accent]",
            assertFailsWith<IllegalStateException> { GenerateDesignTokens.render(dark) }.message,
        )

        base.resolve("tokens.dark.json").writeText("""{ "space": { "md": { "${'$'}type": "fontWeight", "${'$'}value": 700 } } }""")
        assertEquals(
            "The mode dark makes space-md a fontWeight; the base has it a dimension",
            assertFailsWith<IllegalStateException> { GenerateDesignTokens.render(dark) }.message,
        )

        val compact = config(base).withMode("compact", "[data-density=\"compact\"]")
        assertTrue(assertFailsWith<IllegalStateException> { GenerateDesignTokens.render(compact) }.message!!.startsWith("The mode compact has no file"))
    }

    @Test
    fun aWrongMode_isRefused_evenWithNoCssToWrite(@TempDir base: Path) {
        base.resolve("tokens.json").writeText(tokens)
        val noCss = GenerateDesignTokens.Config(base)
            .withSource(Path.of("tokens.json"))
            .withKotlin(Path.of("kt"), "books.design")
            .withMode("compact", "[data-density=\"compact\"]")
        assertTrue(assertFailsWith<IllegalStateException> { GenerateDesignTokens.render(noCss) }.message!!.startsWith("The mode compact has no file"))
    }

    @Test
    fun aValueOfTheWrongForm_isRefused(@TempDir base: Path) {
        base.resolve("tokens.json").writeText("""{ "space": { "${'$'}type": "dimension", "md": { "${'$'}value": "1.5rem" } } }""")
        assertEquals("A dimension is whole pixels: 1.5rem", assertFailsWith<IllegalArgumentException> { GenerateDesignTokens.render(config(base)) }.message)
    }
}
