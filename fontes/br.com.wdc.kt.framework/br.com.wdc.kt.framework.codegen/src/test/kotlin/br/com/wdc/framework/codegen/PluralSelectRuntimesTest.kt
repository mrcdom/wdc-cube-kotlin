package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.books.Language
import br.com.wdc.framework.codegen.books.MessageArgs
import br.com.wdc.framework.codegen.books.Messages
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.math.BigDecimal
import java.math.BigInteger
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir

/**
 * Plural and select as each runtime the texts generator writes shows them — Kotlin (generated for the test catalog,
 * `src/test/catalog`, and committed in the `books` package) and TypeScript (run by Node) — in en-US, pt-BR and it-IT,
 * from one catalog and one table of cases.
 */
class PluralSelectRuntimesTest {

    /** A case: the language, the key, the arguments as they travel, and the text it shows. */
    data class Case(val language: String, val key: String, val args: Map<String, String>, val expected: String)

    companion object {
        /**
         * The generator's configuration for the test catalog, from the module's folder (where the tests run): blocks of
         * four keys, so its nine keys span three blocks in each language.
         */
        fun config(base: Path = Path.of("")): GenerateMessages.Config = GenerateMessages.Config(base)
            .withCatalog(Path.of("src/test/catalog"))
            .withPrefix("Books")
            .withKotlin(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/books"), "br.com.wdc.framework.codegen.books")
            .withBlockKeys(4)
            .withCommand("the test catalog's generation (PluralSelectRuntimesTest.config)")

        /** The generator's configuration for the test catalog's module, `shelf` (`src/test/catalog-shelf`). */
        fun shelfConfig(base: Path = Path.of("")): GenerateMessages.Config = GenerateMessages.Config(base)
            .withCatalog(Path.of("src/test/catalog-shelf"))
            .withPrefix("Shelf")
            .withKotlin(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/books/shelf"), "br.com.wdc.framework.codegen.books.shelf")
            .withModuleOf("br.com.wdc.framework.codegen.books", "shelf")
            .withCommand("the test module catalog's generation (PluralSelectRuntimesTest.shelfConfig)")

        private val CASES = ArrayList<Case>()

        private fun expect(language: String, key: String, expected: String, vararg nameValue: String) {
            val args = nameValue.toList().chunked(2).associate { (name, value) -> name to value }
            CASES += Case(language, key, args, expected)
        }

        init {
            // an exact match comes before the category
            expect("en-US", "books.count", "No books", "n", "0")
            expect("pt-BR", "books.count", "Nenhum livro", "n", "0")
            expect("it-IT", "books.count", "Nessun libro", "n", "0")
            expect("en-US", "books.exactOne", "Just one", "n", "1")
            expect("en-US", "books.exactOne", "2 of them", "n", "2")

            // one: in en-US and it-IT only 1; in pt-BR 0 and 1, fractions of 1 included
            expect("en-US", "books.count", "1 book", "n", "1")
            expect("pt-BR", "books.count", "1 livro", "n", "1")
            expect("it-IT", "books.count", "1 libro", "n", "1")
            expect("en-US", "books.plain", "0 books", "n", "0")
            expect("pt-BR", "books.plain", "0 livro", "n", "0")
            expect("it-IT", "books.plain", "0 libri", "n", "0")
            expect("en-US", "books.count", "1.5 books", "n", "1.5")
            expect("pt-BR", "books.count", "1,5 livro", "n", "1.5")
            expect("it-IT", "books.count", "1,5 libri", "n", "1.5")

            // other, and # formatted like {n,number} in the language
            expect("en-US", "books.count", "2 books", "n", "2")
            expect("pt-BR", "books.count", "1.234 livros", "n", "1234")
            expect("it-IT", "books.count", "2 libri", "n", "2")

            // many: the millions, in pt-BR and it-IT; en-US has no such category
            expect("en-US", "books.count", "1,000,000 books", "n", "1000000")
            expect("pt-BR", "books.count", "1.000.000 de livros", "n", "1000000")
            expect("it-IT", "books.count", "1.000.000 di libri", "n", "1000000")

            // select: the branch the value names, else other
            expect("en-US", "books.owner", "Her books", "g", "female")
            expect("en-US", "books.owner", "His books", "g", "male")
            expect("en-US", "books.owner", "Their books", "g", "unknown")
            expect("pt-BR", "books.owner", "Os livros dela", "g", "female")
            expect("it-IT", "books.owner", "I loro libri", "g", "x")

            // nesting: a plural inside a select, with a placeholder of its own
            expect("en-US", "books.summary", "She has 1 book, Ana", "g", "female", "n", "1", "name", "Ana")
            expect("en-US", "books.summary", "They have 3 books, Ana", "g", "x", "n", "3", "name", "Ana")
            expect("pt-BR", "books.summary", "Ela tem 0 livro, Ana", "g", "female", "n", "0", "name", "Ana")
            expect("it-IT", "books.summary", "Hanno 1.000.000 di libri, Ana", "g", "x", "n", "1000000", "name", "Ana")
        }
    }

    @Test
    fun theCommittedKotlinRuntime_isWhatTheGeneratorWrites() {
        GenerateMessages.render(config()).assertFresh()
        GenerateMessages.render(shelfConfig()).assertFresh()
    }

    @Test
    fun kotlin_showsEachCase() {
        assertShown(CASES.map { Messages(Language.match(it.language)).text(it.key, it.args) })
    }

    @Test
    fun kotlin_writesAnyNumber_withoutAnExponent() {
        assertEquals("1000", MessageArgs.number(BigDecimal("1E+3")))
        assertEquals("0.0000001", MessageArgs.number(BigDecimal("0.0000001")))
        assertEquals("10.00", MessageArgs.number(BigDecimal("10.00")), "its scale")
        assertEquals("1,234.50", Messages(Language.EN_US).numberText(MessageArgs.number(BigDecimal("1234.50"))))
        assertEquals("0.0000000000", MessageArgs.number(BigDecimal("0E-10")))
        assertEquals("1E+9999", MessageArgs.number(BigDecimal("1E+9999")))
        assertEquals("3", MessageArgs.number(3.0))
        assertEquals("0", MessageArgs.number(-0.0))
        assertEquals("12345678901234567890", MessageArgs.number(BigInteger("12345678901234567890")))
        assertEquals("-1200", MessageArgs.number(-1200L))
        assertEquals("NaN", MessageArgs.number(Double.NaN))
    }

    @Test
    fun kotlin_takesANumber_asItsPlainDecimal() {
        val english = Messages(Language.EN_US)
        assertEquals("1.5 books", english.text("books.count", "n" to 1.5))
        assertEquals("1 book", english.text("books.count", "n" to 1.0))
        assertEquals("1,000,000 books", english.text("books.count", "n" to 1_000_000L))
    }

    @Test
    fun typeScript_showsEachCase(@TempDir dir: Path) {
        val node = tool("node", "/opt/homebrew/bin/node")
        assumeTrue(node != null, "node is not installed")
        writeTypeScript(dir)
        Files.writeString(dir.resolve("cases.json"), Gson().toJson(CASES))
        Files.writeString(
            dir.resolve("run.ts"),
            """
            import { readFileSync } from "node:fs"
            import { Messages, addTexts, isLoaded, languageOf } from "./messages.ts"
            import ptBR from "./messages.pt-BR.ts"
            import itIT from "./messages.it-IT.ts"
            // what a client loads before it draws
            if (!isLoaded("en-US") || isLoaded("pt-BR")) throw new Error("only the default language is there at first")
            addTexts("pt-BR", ptBR)
            addTexts("it-IT", itIT)
            const cases = JSON.parse(readFileSync(process.argv[2], "utf8"))
            console.log(JSON.stringify(cases.map((c: any) => new Messages(languageOf(c.language)).text(c.key, c.args))))
            """.trimIndent(),
        )
        assertShown(run(node!!, "--disable-warning=MODULE_TYPELESS_PACKAGE_JSON", dir.resolve("run.ts").toString(), dir.resolve("cases.json").toString()))
    }

    @Test
    fun typeScript_keepsEachLanguageButTheDefault_inAFileOfItsOwn() {
        val files = GenerateMessages.render(config().withTypeScript(Path.of("web/messages.ts"))).files
        assertEquals(
            listOf("web/messages.ts", "web/messages.it-IT.ts", "web/messages.pt-BR.ts").map(Path::of),
            files.keys.filter { it.startsWith("web") },
        )
        val main = files.getValue(Path.of("web/messages.ts"))
        assertTrue("'books.count': '{n, plural, =0 {No books}" in main)
        assertFalse("Nenhum livro" in main, "the other languages' texts are in their files")
        assertTrue("'pt-BR': () => import('./messages.pt-BR')" in main)
        assertTrue("Nenhum livro" in files.getValue(Path.of("web/messages.pt-BR.ts")))
    }

    /** The TypeScript of the test catalog in [dir]: `messages.ts` and a file for each language but the default. */
    private fun writeTypeScript(dir: Path) {
        val files = GenerateMessages.render(config().withTypeScript(dir.resolve("messages.ts"))).files
        for ((path, content) in files) if (path.startsWith(dir)) GeneratedFiles.write(path, content)
    }

    /** Tags as platforms and browsers give them, and the catalog's language each matches. */
    private val TAGS = listOf(
        "pt-BR" to "pt-BR", "PT-br" to "pt-BR", "pt_BR" to "pt-BR", "pt" to "pt-BR", "it_CH" to "it-IT",
        "en_US_POSIX" to "en-US", "it-CH, pt-BR;q=0.8" to "it-IT", "ja-JP" to "en-US", "*" to "en-US", "" to "en-US",
    )

    @Test
    fun kotlin_matchesATag_asTheTypeScriptDoes() {
        assertEquals(TAGS.map { it.second }, TAGS.map { Language.match(it.first).tag })
        assertEquals(Language.EN_US, Language.match(null))
    }

    @Test
    fun typeScript_matchesATag_asTheKotlinDoes(@TempDir dir: Path) {
        val node = tool("node", "/opt/homebrew/bin/node")
        assumeTrue(node != null, "node is not installed")
        writeTypeScript(dir)
        Files.writeString(dir.resolve("tags.json"), Gson().toJson(TAGS.map { it.first }))
        Files.writeString(
            dir.resolve("run.ts"),
            """
            import { readFileSync } from "node:fs"
            import { languageOf } from "./messages.ts"
            const tags = JSON.parse(readFileSync(process.argv[2], "utf8"))
            console.log(JSON.stringify([...tags.map((t: string) => languageOf(t)), languageOf(null)]))
            """.trimIndent(),
        )
        val script = dir.resolve("run.ts").toString()
        val tags = dir.resolve("tags.json").toString()
        val shown = run(node!!, "--disable-warning=MODULE_TYPELESS_PACKAGE_JSON", script, tags)
        assertEquals(TAGS.map { it.second } + "en-US", shown)
    }

    private fun assertShown(shown: List<String>) {
        val line = { c: Case, text: String -> "${c.language} ${c.key} ${c.args} → $text" }
        assertEquals(CASES.joinToString("\n") { line(it, it.expected) }, CASES.indices.joinToString("\n") { line(CASES[it], shown[it]) })
    }

    private fun run(vararg command: String): List<String> {
        val process = ProcessBuilder(*command).start()
        val out = process.inputStream.readBytes().decodeToString()
        val err = process.errorStream.readBytes().decodeToString()
        if (!process.waitFor(120, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw AssertionError("${command.joinToString(" ")} failed:\n$err$out")
        }
        return Gson().fromJson(out.trim().lines().last(), object : TypeToken<List<String>>() {}.type)
    }

    /** The tool on the PATH, else at [fallback]; null when neither is there. */
    private fun tool(name: String, fallback: String): String? =
        System.getenv("PATH").orEmpty().split(File.pathSeparator).map { Path.of(it, name) }.firstOrNull(Files::isExecutable)?.toString()
            ?: fallback.takeIf { Files.isExecutable(Path.of(it)) }
}
