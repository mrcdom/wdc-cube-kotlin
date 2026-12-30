package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.books.Language
import br.com.wdc.framework.codegen.books.Messages
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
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
        /** The generator's configuration for the test catalog, from the module's folder (where the tests run). */
        fun config(base: Path = Path.of("")): GenerateMessages.Config = GenerateMessages.Config(base)
            .withCatalog(Path.of("src/test/catalog"))
            .withPrefix("Books")
            .withKotlin(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/books"), "br.com.wdc.framework.codegen.books")
            .withCommand("the test catalog's generation (PluralSelectRuntimesTest.config)")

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
    }

    @Test
    fun kotlin_showsEachCase() {
        assertShown(CASES.map { Messages(Language.match(it.language)).text(it.key, it.args) })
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
        GeneratedFiles.write(dir.resolve("messages.ts"), GenerateMessages.render(config().withTypeScript(dir.resolve("messages.ts"))).content("messages.ts"))
        Files.writeString(dir.resolve("cases.json"), Gson().toJson(CASES))
        Files.writeString(
            dir.resolve("run.ts"),
            """
            import { readFileSync } from "node:fs"
            import { Messages, languageOf } from "./messages.ts"
            const cases = JSON.parse(readFileSync(process.argv[2], "utf8"))
            console.log(JSON.stringify(cases.map((c: any) => new Messages(languageOf(c.language)).text(c.key, c.args))))
            """.trimIndent(),
        )
        assertShown(run(node!!, "--disable-warning=MODULE_TYPELESS_PACKAGE_JSON", dir.resolve("run.ts").toString(), dir.resolve("cases.json").toString()))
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
        val messages = dir.resolve("messages.ts")
        val generated = GenerateMessages.render(config().withTypeScript(messages)).content("messages.ts")
        GeneratedFiles.write(messages, generated)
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
