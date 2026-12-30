// Generated from src/test/catalog-shelf/<language>/*.json by the test module catalog's generation (PluralSelectRuntimesTest.shelfConfig): do not edit.
package br.com.wdc.framework.codegen.books.shelf

import br.com.wdc.framework.codegen.books.MessageCatalog
import br.com.wdc.framework.codegen.books.Messages

/** The keys of the module shelf's catalogs. */
object ShelfMessageKeys {
    const val ShelfCount = "shelf.count"
    const val ShelfHolds = "shelf.holds"
    const val ShelfTitle = "shelf.title"
}

/** {n, plural, one {# shelf} other {# shelves}} */
fun Messages.shelfCount(n: Number): String = text(ShelfMessageKeys.ShelfCount, "n" to n)

/** {name} holds {n, plural, one {# book} other {# books}} */
fun Messages.shelfHolds(name: Any?, n: Number): String = text(ShelfMessageKeys.ShelfHolds, "name" to name, "n" to n)

/** Shelves */
fun Messages.shelfTitle(): String = text(ShelfMessageKeys.ShelfTitle)

/**
 * The texts of the module shelf, which [Messages] finds once this is added to it at start
 * (`Messages.add(ShelfCatalog)`): each language's in blocks of at most 256 keys, in key order, each loaded the first
 * time a key of it is asked.
 */
object ShelfCatalog : MessageCatalog {

    override val namespace: String = "shelf"

    override val languages: List<String> = listOf("en-US", "pt-BR")

    override fun text(tag: String, key: String): String? = when (tag) {
        "en-US" -> EnUs.text(key)
        "pt-BR" -> PtBr.text(key)
        else -> null
    }

    /** The first key of each block: a key is in the last block whose first key is not after it. */
    private val FIRST_KEYS: Array<String> = arrayOf("shelf.count")

    /** The block [key] would be in, by the first keys. */
    private fun blockOf(key: String): Int {
        var low = 0
        var high = FIRST_KEYS.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (FIRST_KEYS[middle] <= key) low = middle else high = middle - 1
        }
        return low
    }

    /** The texts of en-US. */
    private object EnUs {
        fun text(key: String): String? = when (blockOf(key)) {
            0 -> EnUs0.TEXTS[key]
            else -> null
        }

        private object EnUs0 {
            val TEXTS: Map<String, String> = mapOf(
                "shelf.count" to "{n, plural, one {# shelf} other {# shelves}}",
                "shelf.holds" to "{name} holds {n, plural, one {# book} other {# books}}",
                "shelf.title" to "Shelves",
            )
        }
    }

    /** The texts of pt-BR. */
    private object PtBr {
        fun text(key: String): String? = when (blockOf(key)) {
            0 -> PtBr0.TEXTS[key]
            else -> null
        }

        private object PtBr0 {
            val TEXTS: Map<String, String> = mapOf(
                "shelf.count" to "{n, plural, one {# estante} other {# estantes}}",
                "shelf.holds" to "{name} guarda {n, plural, one {# livro} other {# livros}}",
                "shelf.title" to "Estantes",
            )
        }
    }
}
