package br.com.wdc.store.scripts.codegen

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.io.TempDir

/**
 * Every language has the same keys, with the same placeholders, and the generated files are what the catalogs say:
 * run `./gradlew :store-scripts:generateMessages` if not.
 */
class MessagesCatalogTest {

    private val storeDir = Path.of("").toAbsolutePath().parent

    @Test
    fun everyLanguage_hasTheSameKeys_andPlaceholders() {
        assertEquals(emptyList(), GenerateMessages.check(GenerateMessages.catalogs(storeDir)))
    }

    @Test
    fun twoKeys_thatMakeTheSameKotlinName_areRefused() {
        val catalogs = mapOf(GenerateMessages.DEFAULT to mapOf("a.bC" to "one", "aB.c" to "two"))
        assertEquals(listOf("a.bC and aB.c both make aBC"), GenerateMessages.check(catalogs))
    }

    @Test
    fun aKeyThatIsNotDottedCamelCaseWords_isRefused() {
        val catalogs = mapOf(GenerateMessages.DEFAULT to mapOf("cart.title" to "Cart", "Cart.Title" to "x", "cart..x" to "y", "cart-x" to "z"))
        assertEquals(
            listOf("Cart.Title is not dotted camelCase words", "cart-x is not dotted camelCase words", "cart..x is not dotted camelCase words").sorted(),
            GenerateMessages.check(catalogs).sorted(),
        )
    }

    @Test
    fun aPlaceholderOfTwoTypesInOneText_isRefused() {
        val catalogs = mapOf(GenerateMessages.DEFAULT to mapOf("cart.total" to "{n,number} items, {n} left"))
        assertEquals(listOf("en-US: cart.total has {n} as number and as a text"), GenerateMessages.check(catalogs))
    }

    @Test
    fun aPlaceholder_ofATypeNotKnown_orOfAnotherTypeInALanguage_isRefused() {
        val catalogs = mapOf(
            GenerateMessages.DEFAULT to mapOf(
                "a.one" to "{n,number} and {when,time}",
                "a.two" to "{n,number}",
                // written wrong: a capital, a space, nothing after the comma
                "a.three" to "{at,dateTime} {max, number} {x,}",
            ),
            "pt-BR" to mapOf("a.one" to "{n,number} e {when,time}", "a.two" to "{n}", "a.three" to "{at,dateTime} {max, number} {x,}"),
        )
        assertEquals(
            listOf(
                "en-US: a.one has {when,time}, a type not known",
                "en-US: a.three has {at,dateTime}, a type not known",
                "en-US: a.three has {max, number}, a type not known",
                "en-US: a.three has {x,}, a type not known",
                "pt-BR: a.one has {when,time}, a type not known",
                "pt-BR: a.three has {at,dateTime}, a type not known",
                "pt-BR: a.three has {max, number}, a type not known",
                "pt-BR: a.three has {x,}, a type not known",
                "pt-BR: a.two has {n=}, en-US has {n=number}",
            ),
            GenerateMessages.check(catalogs).sorted(),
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
    fun theFilesOfALanguage_mergeIntoOneCatalog(@TempDir dir: Path) {
        Files.createDirectories(dir.resolve("en-US"))
        Files.writeString(dir.resolve("en-US/common.json"), """{"b.one": "One"}""")
        Files.writeString(dir.resolve("en-US/kotlin.json"), """{"a.two": "Two"}""")
        assertEquals(mapOf("en-US" to mapOf("a.two" to "Two", "b.one" to "One")), GenerateMessages.read(dir))
    }

    @Test
    fun theGeneratedFiles_matchTheCatalogs() {
        for (output in GenerateMessages.generate(storeDir)) {
            val committed = if (Files.exists(output.path)) Files.readString(output.path) else ""
            assertEquals(
                output.text,
                committed,
                "${storeDir.relativize(output.path)} is out of date: run ./gradlew :store-scripts:generateMessages",
            )
        }
    }
}
