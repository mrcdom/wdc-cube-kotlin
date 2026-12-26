package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.pets.Language
import br.com.wdc.framework.codegen.pets.Messages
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
 * `src/test/catalog`, and committed in the `pets` package) and TypeScript (run by Node) — in en-US, pt-BR and it-IT,
 * from one catalog and one table of cases.
 */
class PluralSelectRuntimesTest {

    /** A case: the language, the key, the arguments as they travel, and the text it shows. */
    data class Case(val language: String, val key: String, val args: Map<String, String>, val expected: String)

    companion object {
        /** The generator's configuration for the test catalog, from the module's folder (where the tests run). */
        fun config(base: Path = Path.of("")): GenerateMessages.Config = GenerateMessages.Config(base)
            .withCatalog(Path.of("src/test/catalog"))
            .withPrefix("Pets")
            .withKotlin(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/pets"), "br.com.wdc.framework.codegen.pets")
            .withCommand("the test catalog's generation (PluralSelectRuntimesTest.config)")

        private val CASES = ArrayList<Case>()

        private fun expect(language: String, key: String, expected: String, vararg nameValue: String) {
            val args = nameValue.toList().chunked(2).associate { (name, value) -> name to value }
            CASES += Case(language, key, args, expected)
        }

        init {
            // an exact match comes before the category
            expect("en-US", "pets.count", "No pets", "n", "0")
            expect("pt-BR", "pets.count", "Nenhum pet", "n", "0")
            expect("it-IT", "pets.count", "Nessun animale", "n", "0")
            expect("en-US", "pets.exactOne", "Just one", "n", "1")
            expect("en-US", "pets.exactOne", "2 of them", "n", "2")

            // one: in en-US and it-IT only 1; in pt-BR 0 and 1, fractions of 1 included
            expect("en-US", "pets.count", "1 pet", "n", "1")
            expect("pt-BR", "pets.count", "1 pet", "n", "1")
            expect("it-IT", "pets.count", "1 animale", "n", "1")
            expect("en-US", "pets.plain", "0 pets", "n", "0")
            expect("pt-BR", "pets.plain", "0 pet", "n", "0")
            expect("it-IT", "pets.plain", "0 animali", "n", "0")
            expect("en-US", "pets.count", "1.5 pets", "n", "1.5")
            expect("pt-BR", "pets.count", "1,5 pet", "n", "1.5")
            expect("it-IT", "pets.count", "1,5 animali", "n", "1.5")

            // other, and # formatted like {n,number} in the language
            expect("en-US", "pets.count", "2 pets", "n", "2")
            expect("pt-BR", "pets.count", "1.234 pets", "n", "1234")
            expect("it-IT", "pets.count", "2 animali", "n", "2")

            // many: the millions, in pt-BR and it-IT; en-US has no such category
            expect("en-US", "pets.count", "1,000,000 pets", "n", "1000000")
            expect("pt-BR", "pets.count", "1.000.000 de pets", "n", "1000000")
            expect("it-IT", "pets.count", "1.000.000 di animali", "n", "1000000")

            // select: the branch the value names, else other
            expect("en-US", "pets.owner", "Her pets", "g", "female")
            expect("en-US", "pets.owner", "His pets", "g", "male")
            expect("en-US", "pets.owner", "Their pets", "g", "unknown")
            expect("pt-BR", "pets.owner", "Os pets dela", "g", "female")
            expect("it-IT", "pets.owner", "I loro animali", "g", "x")

            // nesting: a plural inside a select, with a placeholder of its own
            expect("en-US", "pets.summary", "She has 1 pet, Rex", "g", "female", "n", "1", "name", "Rex")
            expect("en-US", "pets.summary", "They have 3 pets, Rex", "g", "x", "n", "3", "name", "Rex")
            expect("pt-BR", "pets.summary", "Ela tem 0 pet, Rex", "g", "female", "n", "0", "name", "Rex")
            expect("it-IT", "pets.summary", "Hanno 1.000.000 di animali, Rex", "g", "x", "n", "1000000", "name", "Rex")
        }
    }

    @Test
    fun theCommittedKotlinRuntime_isWhatTheGeneratorWrites() {
        GenerateMessages.render(config()).assertFresh()
    }

    @Test
    fun kotlin_showsEachCase() {
        assertShown(CASES.map { Messages(Language.of(it.language)).text(it.key, it.args) })
    }

    @Test
    fun kotlin_takesANumber_asItsPlainDecimal() {
        val english = Messages(Language.of("en-US"))
        assertEquals("1.5 pets", english.text("pets.count", "n" to 1.5))
        assertEquals("1 pet", english.text("pets.count", "n" to 1.0))
        assertEquals("1,000,000 pets", english.text("pets.count", "n" to 1_000_000L))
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
        assertShown(run(node!!, "--experimental-transform-types", "--disable-warning=ExperimentalWarning", "--disable-warning=MODULE_TYPELESS_PACKAGE_JSON", dir.resolve("run.ts").toString(), dir.resolve("cases.json").toString()))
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
