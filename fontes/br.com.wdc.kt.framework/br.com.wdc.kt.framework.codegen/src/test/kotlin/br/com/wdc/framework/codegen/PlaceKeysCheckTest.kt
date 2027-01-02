package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.sample.keys.ShelfKeys
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

/** What counts as a keys class: the ones of the places, not every class whose name ends in `Keys`. */
class PlaceKeysCheckTest {

    private val sources = Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample/keys")

    @Test
    fun aClassThatOnlyEndsInKeys_isNoKeysClass() {
        assertEquals(emptyList(), PlaceKeysCheck.problems(sources, listOf(ShelfKeys.PLACE)))
    }

    @Test
    fun aFolderWithNoKeysClassOfAPlace_isAProblem() {
        val only = Path.of("src/test/kotlin/br/com/wdc/framework/codegen/sample/ids")
        assertEquals(listOf("No keys class under $only"), PlaceKeysCheck.problems(only, emptyList()))
    }
}
