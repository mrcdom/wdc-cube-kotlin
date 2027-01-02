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

    @Test
    fun aGroupInsideAGroup_addsItsNameToItsTokens(@TempDir base: Path) {
        base.resolve("tokens.json").writeText(
            """
            {
              "color": {
                "D@type": "color",
                "brand": {
                  "D@description": "The brand's greens",
                  "900": { "D@value": "#0B3D3A" },
                  "softTint": { "D@value": "#DCEFEC" }
                },
                "ink": { "D@value": "#1D2A28" }
              },
              "space": { "D@type": "dimension", "4": { "D@value": "4px" }, "2xl": { "D@value": "40px" }, "extra-wide": { "D@value": "60px" } }
            }
            """.trimIndent().replace("D@", "$"),
        )
        base.resolve("tokens.dark.json").writeText(
            """{ "color": { "D@type": "color", "brand": { "900": { "D@value": "#DDF3F0" } } } }""".replace("D@", "$"),
        )
        val files = GenerateDesignTokens.render(config(base).withMode("dark", ".dark"))
        assertEquals(
            """
            /* Generated from tokens.json by GenerateDesignTokens: do not edit. */
            :root {
              --books-color-brand-900: #0B3D3A;
              --books-color-brand-soft-tint: #DCEFEC;
              --books-color-ink: #1D2A28;
              --books-space-4: 4px;
              --books-space-2xl: 40px;
              --books-space-extra-wide: 60px;
            }

            .dark {
              --books-color-brand-900: #DDF3F0;
            }

            """.trimIndent(),
            files.content("tokens.css"),
        )
        val kotlin = files.content("BooksTokens.kt")
        assertTrue(kotlin.contains("const val Brand900: Long = 0xFF0B3D3AL"), kotlin)
        assertTrue(kotlin.contains("const val BrandSoftTint: Long = 0xFFDCEFECL"), kotlin)
        assertTrue(kotlin.contains("const val Space4: Int = 4"), "no name starts with a digit: $kotlin")
        assertTrue(kotlin.contains("const val Space2xl: Int = 40") && kotlin.contains("const val ExtraWide: Int = 60"), kotlin)
        val typeScript = files.content("tokens.ts")
        assertTrue(typeScript.contains("    4: 4,\n    '2xl': 40,\n    extraWide: 60,\n"), typeScript)
        assertTrue(typeScript.contains("    brand900: '#0B3D3A',\n    brandSoftTint: '#DCEFEC',\n    ink: "), typeScript)
    }

    @Test
    fun aFontFamily_quotesOnlyTheNamesThatNeedIt(@TempDir base: Path) {
        base.resolve("tokens.json").writeText(
            """{ "font": { "family": { "D@type": "fontFamily", "D@value": ["Inter", "system-ui", "-apple-system", "Segoe UI", "sans-serif"] } } }"""
                .replace("D@", "$"),
        )
        val files = GenerateDesignTokens.render(config(base))
        val family = """Inter, system-ui, -apple-system, "Segoe UI", sans-serif"""
        assertTrue(files.content("tokens.css").contains("--books-font-family: $family;"), files.content("tokens.css"))
        assertTrue(files.content("tokens.ts").contains("family: '$family',"), files.content("tokens.ts"))
    }

    @Test
    fun tokensThatWouldShareAName_orHaveNoGroup_orNoValue_areRefused(@TempDir base: Path) {
        fun refusalOf(json: String): String? {
            base.resolve("tokens.json").writeText(json.replace("D@", "$"))
            return assertFailsWith<IllegalStateException> { GenerateDesignTokens.render(config(base)) }.message
        }
        assertEquals(
            "Tokens with one name, brand900: [color.brand.900, color.brand900]",
            refusalOf("""{ "color": { "D@type": "color", "brand": { "900": { "D@value": "#0B3D3A" } }, "brand900": { "D@value": "#0B3D3A" } } }"""),
        )
        for ((first, second) in listOf("\"softTint\"" to "\"soft-tint\"", "\"ink\"" to "\"Ink\"", "\"4\"" to "\"color4\"")) {
            val refused = refusalOf("""{ "color": { "D@type": "color", $first: { "D@value": "#0B3D3A" }, $second: { "D@value": "#0B3D3A" } } }""")!!
            assertTrue(refused.startsWith("Tokens with one name, "), refused)
        }
        assertEquals(
            "Tokens with one name, color-brand-x: [color.brand.x, colorBrand.x]",
            refusalOf("""{ "color": { "D@type": "color", "brand": { "x": { "D@value": "#0B3D3A" } } }, "colorBrand": { "D@type": "color", "x": { "D@value": "#0B3D3A" } } }"""),
        )
        assertEquals(
            "A group named list would hide a type its tokens have in Kotlin",
            refusalOf("""{ "list": { "D@type": "color", "x": { "D@value": "#0B3D3A" } } }"""),
        )
        assertEquals(
            "Groups with one name, FontSize: [font-size, fontSize]",
            refusalOf("""{ "font-size": { "a": { "D@type": "color", "D@value": "#0B3D3A" } }, "fontSize": { "b": { "D@type": "color", "D@value": "#0B3D3A" } } }"""),
        )
        assertEquals(
            "A token's name has letters, digits and single hyphens: color.a b",
            refusalOf("""{ "color": { "D@type": "color", "a b": { "D@value": "#0B3D3A" } } }"""),
        )
        assertEquals("A token outside a group: ink", refusalOf("""{ "ink": { "D@type": "color", "D@value": "#0B3D3A" } }"""))
        assertEquals("A token without a value: color.ink", refusalOf("""{ "color": { "D@type": "color", "ink": {} } }"""))
    }
}
