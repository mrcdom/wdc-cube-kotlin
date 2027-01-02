package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.sample.nested.NestedApp
import br.com.wdc.framework.codegen.sample.nested.ShelfMark
import br.com.wdc.framework.codegen.sample.nested.TableScope
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A scope declared inside another one: it goes in the file of its source, with its own KDoc. */
class ViewContractNestedTest {

    private val files = GenerateViewContract.render(
        GenerateViewContract.Config(Path.of(""))
            .withApplication(NestedApp::class)
            .withMessageType(String::class)
            .withSources(Path.of("src/test/kotlin"))
            .withTypeScript(Path.of("ts")),
    )

    /** The emitters, or the ids, of a file, in its order. */
    private fun names(file: String, pattern: String) =
        Regex(pattern).findAll(files.content(file)).map { it.groupValues[1] }.toList()

    @Test
    fun aNestedScope_isInTheFileOfItsSource_inTheSourcesOrder() {
        assertEquals(listOf("Shelf", "Row", "Side"), names("ts/ShelfScope.ts", "export class (\\w+)Emitter"))
        assertEquals(listOf("Shelf", "Row", "Side"), names("ts/ShelfScope.id.ts", "export const (\\w+)Id\\b"))
        assertTrue(files.files.keys.none { it.fileName.toString().startsWith("RowScope") })
    }

    @Test
    fun twoNestedScopesOfOneName_inTwoSources_haveTheirOwnFileAndKDoc() {
        assertEquals(listOf("Table", "Row"), names("ts/TableScope.ts", "export class (\\w+)Emitter"))
        assertTrue("2b7c41d09e55" in files.content("ts/TableScope.id.ts"))
        val shelf = files.content("ts/ShelfScope.ts")
        val table = files.content("ts/TableScope.ts")
        assertTrue("A book on the shelf." in shelf && "The book's title." in shelf, shelf)
        assertTrue("A reader at the table." in table && "The reader's name." in table, table)
    }

    @Test
    fun theSources_knowAClassAtTheTopLevel_whateverItsModifiers_andANestedOneByItsTop() {
        val docs = GenerateViewContract.Docs.read(listOf(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample/nested")))
        assertEquals("A mark of a shelf.", docs.of(ShelfMark::class))
        assertEquals("ShelfScope", docs.fileOf(ShelfMark::class))
        assertEquals("A reader at the table.", docs.of(TableScope.RowScope::class))
        assertEquals("TableScope", docs.fileOf(TableScope.RowScope::class))
    }

    @Test
    fun aProperty_hasItsOwnKDoc_afterANestedClassToo() {
        val docs = GenerateViewContract.Docs.read(listOf(Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample/nested")))
        assertEquals("The reader's name.", docs.of(TableScope.RowScope::class, "title"))
        assertEquals(null, docs.of(TableScope.RowScope::class, "note"))
        assertEquals("The table's own title.", docs.of(TableScope::class, "title"))
        assertEquals("The table's own note.", docs.of(TableScope::class, "note"))
    }
}
