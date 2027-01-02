package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.sample.traps.LibraryScope
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.io.TempDir

/** The KDoc of a class and of its properties, among comments and texts that look like declarations. */
class ViewContractDocTest {

    private val docs = GenerateViewContract.Docs.read(listOf(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample/traps")))
    private val library = LibraryScope::class
    private val shelf = LibraryScope.ShelfScope::class

    @Test
    fun aClass_hasItsOwnKDoc_whateverItSays() {
        assertEquals("A library, as class Shelf { holds it; see `class Nowhere`.", docs.of(library))
        assertEquals("A shelf: class LibraryScope { has many.", docs.of(shelf))
        assertEquals(listOf("LibraryScope", "LibraryScope"), listOf(docs.fileOf(library), docs.fileOf(shelf)))
    }

    @Test
    fun aProperty_hasItsOwnKDoc_whateverIsAroundIt() {
        assertEquals("The shelf's title; class Row { is not here.", docs.of(shelf, "title"))
        assertEquals("The shelf's note.", docs.of(shelf, "note"))
        assertEquals("What the shelf is for.", docs.of(shelf, "onOpen"))
        assertEquals("The library's title.", docs.of(library, "title"))
        assertEquals("Opens the library: class Door { closes it.", docs.of(library, "onOpen"))
        assertEquals("The count, after an event.", docs.of(library, "count"))
    }

    @Test
    fun aPropertyWithNoKDoc_takesNoneOfANestedOnesOrOfAText() {
        assertEquals(null, docs.of(library, "note"))
        assertEquals(null, docs.of(library, "CLASS_ID"))
    }

    @Test
    fun aLongTextOrKDoc_isReadToo(@TempDir dir: Path) {
        val long = "x ".repeat(50_000)
        Files.writeString(
            dir.resolve("LibraryScope.kt"),
            "package ${library.java.packageName}\n\n/** $long */\nclass LibraryScope {\n" +
                "    val text = \"$long\"\n\n    /** The title. */\n    val title = 1\n}\n",
        )
        val read = GenerateViewContract.Docs.read(listOf(dir))
        assertEquals(long.trim(), read.of(library))
        assertEquals("The title.", read.of(library, "title"))
    }
}
