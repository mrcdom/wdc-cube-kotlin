package br.com.wdc.framework.codegen

import com.google.gson.Gson
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** What the texts generator refuses in a catalog, and what it reads of one. */
class GenerateMessagesCatalogTest {

    private val format = mapOf(
        "format.groupSeparator" to ",", "format.decimalSeparator" to ".", "format.date" to "MM/dd/yyyy",
        "format.dateTime" to "MM/dd/yyyy h:mm a",
    )

    /** The problems of [catalogs], each language with the format keys. */
    private fun problems(vararg catalogs: Pair<String, Map<String, String>>): List<String> =
        GenerateMessages.check(catalogs.associate { (tag, texts) -> tag to format + texts })

    private fun assertMentions(problems: List<String>, vararg parts: String) {
        assertEquals(1, problems.size, "one problem: $problems")
        for (part in parts) assertTrue(problems.single().contains(part), "'${problems.single()}' should mention $part")
    }

    @Test
    fun aSoundCatalog_hasNoProblems() {
        assertEquals(emptyList(), problems("en-US" to mapOf("cart.title" to "Cart"), "pt-BR" to mapOf("cart.title" to "Carrinho")))
    }

    @Test
    fun twoKeys_thatMakeTheSameKotlinName_areRefused() {
        assertEquals(listOf("a.bC and aB.c both make aBC"), problems("en-US" to mapOf("a.bC" to "one", "aB.c" to "two")))
    }

    @Test
    fun aKeyThatIsNotDottedCamelCaseWords_isRefused() {
        assertEquals(
            listOf("Cart.Title is not dotted camelCase words", "cart-x is not dotted camelCase words", "cart..x is not dotted camelCase words").sorted(),
            problems("en-US" to mapOf("cart.title" to "Cart", "Cart.Title" to "x", "cart..x" to "y", "cart-x" to "z")).sorted(),
        )
    }

    @Test
    fun aPlaceholderOfTwoTypesInOneText_isRefused() {
        assertMentions(problems("en-US" to mapOf("cart.total" to "{n,number} items, {n} left")), "en-US", "cart.total", "{n}")
    }

    @Test
    fun aTypeNotKnown_isRefused() {
        for (text in listOf("{when,time}", "{at,dateTime}", "{x,}", "{n,count}")) {
            assertMentions(problems("en-US" to mapOf("a.one" to text)), "en-US", "a.one", "a type not in")
        }
    }

    @Test
    fun aPlaceholderOfAnotherTypeInALanguage_isRefused() {
        assertEquals(
            listOf("pt-BR: a.two has {n}, en-US has {n,number}"),
            problems("en-US" to mapOf("a.two" to "{n,number}"), "pt-BR" to mapOf("a.two" to "{n}")),
        )
    }

    @Test
    fun aKeyMissingOrExtraInALanguage_isRefused() {
        assertEquals(
            listOf("pt-BR: missing a.one", "pt-BR: a.two is not in en-US"),
            problems("en-US" to mapOf("a.one" to "One"), "pt-BR" to mapOf("a.two" to "Dois")),
        )
    }

    @Test
    fun aFormatKeyMissing_isRefused() {
        assertEquals(
            listOf("en-US: missing format.date, which the formatting reads"),
            GenerateMessages.check(mapOf("en-US" to format - "format.date" + ("a.one" to "One"))),
        )
    }

    @Test
    fun aPluralOrASelectWithoutOther_isRefused() {
        assertMentions(problems("en-US" to mapOf("books" to "{n, plural, one {# book}}")), "en-US", "books", "other")
        assertMentions(problems("en-US" to mapOf("owner" to "{g, select, female {Her} male {His}}")), "en-US", "owner", "other")
    }

    @Test
    fun branchesWhosePlaceholdersDifferAcrossLanguages_areRefused() {
        assertMentions(
            problems(
                "en-US" to mapOf("books" to "{n, plural, one {# book of {owner}} other {# books of {owner}}}"),
                "pt-BR" to mapOf("books" to "{n, plural, one {# book} other {# books}}"),
            ),
            "pt-BR", "books", "owner",
        )
    }

    @Test
    fun aPlaceholderOfAnotherTypeInABranch_isRefused() {
        assertMentions(
            problems(
                "en-US" to mapOf("books" to "{n, plural, one {# book, {d,date}} other {# books, {d,date}}}"),
                "pt-BR" to mapOf("books" to "{n, plural, one {# book, {d,number}} other {# books, {d,number}}}"),
            ),
            "pt-BR", "books",
        )
    }

    @Test
    fun anUnknownCategory_aSelectorTwice_anUnclosedBrace_orBranchesOnAnotherType_areRefused() {
        assertMentions(problems("en-US" to mapOf("books" to "{n, plural, single {# book} other {# books}}")), "books", "single")
        assertMentions(problems("en-US" to mapOf("books" to "{n, plural, one {a} one {b} other {c}}")), "books", "twice")
        assertMentions(problems("en-US" to mapOf("books" to "{n, plural, one {# book} other {# books}")), "books", "does not close")
        assertMentions(problems("en-US" to mapOf("books" to "a } b")), "books", "closes no placeholder")
        assertMentions(problems("en-US" to mapOf("books" to "{n, number, one {a} other {b}}")), "books", "after its type")
    }

    @Test
    fun aLanguageWithoutPluralRules_isRefused() {
        assertEquals(
            listOf("ja-JP: no plural rules for the language: add its CLDR rules to PluralRules"),
            problems("en-US" to mapOf("hi" to "Hi"), "ja-JP" to mapOf("hi" to "Konnichiwa")),
        )
    }

    @Test
    fun aTagThatMakesNoConstant_orTwoTagsThatMakeTheSame_areRefused() {
        val portuguese = mapOf("hi" to "Oi")
        assertMentions(
            problems("en-US" to mapOf("hi" to "Hi"), "pt-BR" to portuguese, "pt_BR" to portuguese),
            "pt-BR and pt_BR",
            "PT_BR",
        )
        assertEquals(
            listOf("en US: not a language tag (en-US, pt-BR, pt)"),
            problems("en-US" to mapOf("hi" to "Hi"), "en US" to mapOf("hi" to "Hi")).filter { "plural" !in it },
        )
    }

    @Test
    fun eachLanguageMayHaveBranchesOfItsOwn() {
        assertEquals(
            emptyList(),
            problems(
                "en-US" to mapOf("books" to "{n, plural, one {# book} other {# books}}"),
                "pt-BR" to mapOf("books" to "{n, plural, =0 {Nenhum} one {# book} many {# de books} other {# books}}"),
            ),
        )
    }

    @Test
    fun thePlaceholdersOfAText_includeThoseInItsBranches() {
        assertEquals(
            mapOf("g" to "select", "n" to "plural", "name" to ""),
            GenerateMessages.placeholders("{g, select, female {She has {n, plural, one {# book} other {# books}}} other {They have}}, {name}"),
        )
    }

    @Test
    fun aKey_inTwoFilesOfALanguage_isRefused(@TempDir dir: Path) {
        Files.createDirectories(dir.resolve("en-US"))
        Files.writeString(dir.resolve("en-US/common.json"), """{"a.one": "One"}""")
        Files.writeString(dir.resolve("en-US/kotlin.json"), """{"a.one": "Uno", "a.two": "Two"}""")
        val refused = assertFailsWith<IllegalArgumentException> { GenerateMessages.read(dir) }
        assertEquals("a.one is in both en-US/common.json and en-US/kotlin.json", refused.message)
    }

    @Test
    fun theFilesOfALanguage_mergeIntoOneCatalog_theDefaultFirst(@TempDir dir: Path) {
        for (tag in listOf("pt-BR", "en-US")) {
            Files.createDirectories(dir.resolve(tag))
            Files.writeString(dir.resolve("$tag/common.json"), """{"b.one": "One"}""")
            Files.writeString(dir.resolve("$tag/kotlin.json"), """{"a.two": "Two"}""")
        }
        val catalogs = GenerateMessages.read(dir)
        assertEquals(listOf("en-US", "pt-BR"), catalogs.keys.toList())
        assertEquals(mapOf("a.two" to "Two", "b.one" to "One"), catalogs["en-US"])
    }

    @Test
    fun aCatalogWithProblems_isNotGenerated(@TempDir dir: Path) {
        Files.createDirectories(dir.resolve("catalog/en-US"))
        Files.writeString(dir.resolve("catalog/en-US/texts.json"), Gson().toJson(format + ("books" to "{n, plural, one {# book}}")))
        val refused = assertFailsWith<IllegalArgumentException> {
            GenerateMessages.render(GenerateMessages.Config(dir).withCatalog(Path.of("catalog")).withTypeScript(Path.of("messages.ts")))
        }
        assertTrue(refused.message!!.contains("has no other"), refused.message)
    }
}
