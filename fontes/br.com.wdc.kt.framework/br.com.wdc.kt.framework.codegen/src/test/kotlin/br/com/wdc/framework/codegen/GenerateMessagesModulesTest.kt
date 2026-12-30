package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.books.Language
import br.com.wdc.framework.codegen.books.MessageCatalog
import br.com.wdc.framework.codegen.books.Messages
import br.com.wdc.framework.codegen.books.booksCount
import br.com.wdc.framework.codegen.books.shelf.ShelfCatalog
import br.com.wdc.framework.codegen.books.shelf.shelfCount
import br.com.wdc.framework.codegen.books.shelf.shelfHolds
import br.com.wdc.framework.codegen.books.shelf.shelfTitle
import com.google.gson.Gson
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/**
 * A catalog's size and its modules: the limit of keys, the blocks a language's texts are kept in, and a module's
 * catalog (`shelf`, committed in the `books.shelf` package), which the test catalog's `Messages` finds once it is added.
 */
class GenerateMessagesModulesTest {

    companion object {
        init {
            // once for the whole run, as an application does at start
            Messages.add(ShelfCatalog)
        }

        private val format = mapOf(
            "format.groupSeparator" to ",", "format.decimalSeparator" to ".", "format.date" to "MM/dd/yyyy",
            "format.dateTime" to "MM/dd/yyyy h:mm a",
        )
    }

    /** A catalog in [dir]/catalog with the format keys and [texts], in en-US. */
    private fun catalog(dir: Path, texts: Map<String, String>, withFormat: Boolean = true): Path {
        Files.createDirectories(dir.resolve("catalog/en-US"))
        Files.writeString(dir.resolve("catalog/en-US/texts.json"), Gson().toJson(if (withFormat) format + texts else texts))
        return Path.of("catalog")
    }

    @Test
    fun aModulesTexts_areFoundOnceItIsAdded_inTheApplicationsLanguages() {
        assertEquals("Estantes", Messages(Language.PT_BR).shelfTitle())
        assertEquals("2 estantes", Messages(Language.PT_BR).shelfCount(2))
        assertEquals("Ana guarda 1.234 livros", Messages(Language.PT_BR).shelfHolds("Ana", 1234))
        assertEquals("1 shelf", Messages(Language.EN_US).shelfCount(1))
        // a language the module lacks shows its default language's text, formatted in the language asked
        assertEquals("Ana holds 1.234 books", Messages(Language.IT_IT).shelfHolds("Ana", 1234))
        // the application's own texts stay as they were
        assertEquals("2 livros", Messages(Language.PT_BR).booksCount(2))
    }

    @Test
    fun aModuleAddedTwice_aNamespaceOfTheApplication_orALanguageItLacks_isRefused() {
        assertFailsWith<IllegalArgumentException> { Messages.add(ShelfCatalog) }
        assertFailsWith<IllegalArgumentException> { Messages.add(catalogOf("books", "en-US")) }
        val refused = assertFailsWith<IllegalArgumentException> { Messages.add(catalogOf("maps", "ja-JP")) }
        assertEquals("The module maps has the language ja-JP, which the application's catalog has not", refused.message)
        assertEquals("maps.title", Messages(Language.EN_US).text("maps.title"), "a refused module is not added")
    }

    private fun catalogOf(namespace: String, vararg tags: String) = object : MessageCatalog {
        override val namespace = namespace
        override val languages = tags.toList()
        override fun text(tag: String, key: String): String? = "$namespace in $tag"
    }

    @Test
    fun aCatalogOfMoreKeysThanItTakes_isRefused(@TempDir dir: Path) {
        val texts = (0..GenerateMessages.MAX_KEYS).associate { "many.key$it" to "Text $it" }
        val config = GenerateMessages.Config(dir).withCatalog(catalog(dir, texts)).withTypeScript(Path.of("messages.ts"))
        val refused = assertFailsWith<IllegalArgumentException> { GenerateMessages.render(config) }
        assertTrue(refused.message!!.contains("at most ${GenerateMessages.MAX_KEYS}"), refused.message)
        assertTrue(refused.message!!.contains("Config.withModuleOf"), refused.message)
    }

    @Test
    fun aLanguagesTexts_goInBlocksOfAtMostTheKeysOfABlock(@TempDir dir: Path) {
        val texts = (1..GenerateMessages.BLOCK_KEYS * 2 + 1).associate { "many.key${"$it".padStart(4, '0')}" to "Text $it" }
        val config = GenerateMessages.Config(dir).withCatalog(catalog(dir, texts))
            .withKotlin(Path.of("i18n"), "com.example.i18n")
        val kotlin = GenerateMessages.render(config).content("AppMessages.kt")
        // the 4 format keys and 513 others: three blocks, the last of 5
        assertTrue("private object EnUs2 {" in kotlin)
        assertFalse("EnUs3" in kotlin)
        val blocks = Regex("mapOf\\(\\n((?:\\s+\".*\\n)*)").findAll(kotlin).map { it.groupValues[1].lines().count(String::isNotBlank) }.toList()
        assertEquals(listOf(GenerateMessages.BLOCK_KEYS, GenerateMessages.BLOCK_KEYS, 5), blocks)
    }

    @Test
    fun aModulesCatalog_keepsItsKeysUnderItsNamespace_andReachesTheTypeScriptThroughTheApplications(@TempDir dir: Path) {
        val module = { texts: Map<String, String> ->
            GenerateMessages.Config(dir).withCatalog(catalog(dir, texts, withFormat = false))
                .withKotlin(Path.of("shelf"), "com.example.shelf").withModuleOf("com.example.i18n", "shelf")
        }
        val outside = assertFailsWith<IllegalArgumentException> { GenerateMessages.render(module(mapOf("shelf.a" to "A", "desk.b" to "B"))) }
        assertTrue(outside.message!!.contains("desk.b"), outside.message)
        val typeScript = assertFailsWith<IllegalArgumentException> {
            GenerateMessages.render(module(mapOf("shelf.a" to "A")).withTypeScript(Path.of("messages.ts")))
        }
        assertTrue(typeScript.message!!.contains("Config.withModule"), typeScript.message)
        assertFailsWith<IllegalArgumentException> {
            GenerateMessages.render(GenerateMessages.Config(dir).withCatalog(Path.of("catalog")).withModuleOf("com.example.i18n", "Shelf"))
        }
        // a module's files are its texts alone: the runtime is the application's
        assertEquals(listOf(Path.of("shelf/AppMessages.kt")), GenerateMessages.render(module(mapOf("shelf.a" to "A"))).files.keys.toList())
    }

    @Test
    fun theTypeScript_carriesTheModulesTexts_withTheApplications(@TempDir dir: Path) {
        val config = PluralSelectRuntimesTest.config().withTypeScript(Path.of("web/messages.ts"))
            .withModule("shelf", Path.of("src/test/catalog-shelf"))
        val files = GenerateMessages.render(config).files
        val main = files.getValue(Path.of("web/messages.ts"))
        assertTrue("  | 'shelf.title'" in main)
        assertTrue("'shelf.title': 'Shelves'," in main)
        assertTrue("'shelf.title': 'Estantes'," in files.getValue(Path.of("web/messages.pt-BR.ts")))
        // it-IT, which the module lacks, shows the module's keys in the default language
        assertFalse("shelf.title" in files.getValue(Path.of("web/messages.it-IT.ts")))

        // a module under a namespace the application's keys use
        val books = dir.resolve("books").also { catalog(it, mapOf("books.more" to "More"), withFormat = false) }.resolve("catalog")
        val clash = PluralSelectRuntimesTest.config().withTypeScript(Path.of("web/messages.ts")).withModule("books", books)
        val refused = assertFailsWith<IllegalArgumentException> { GenerateMessages.render(clash) }
        assertTrue(refused.message!!.contains("is the application's catalog's too"), refused.message)
    }
}
