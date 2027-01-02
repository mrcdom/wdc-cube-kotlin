package br.com.wdc.framework.codegen.sample.traps

import br.com.wdc.framework.cube.Scope

/** A library, as class Shelf { holds it; see `class Nowhere`. */
class LibraryScope : Scope() {
    companion object {
        const val CLASS_ID = "4d1e7a90b3c1"
        const val BRACES = "}; class Ghost { /** Not a doc. */ val title"
    }

    /** A shelf: class LibraryScope { has many. */
    class ShelfScope : Scope() {
        companion object {
            const val CLASS_ID = "4d1e7a90b3c2"
        }

        /** The shelf's title; class Row { is not here. */
        var title: String by prop("}; /** Not this. */ val note")

        /** The shelf's note. */
        var note: String by prop("")

        /** What the shelf is for. */
        val onOpen = event(1)
    }

    // class Comment { of a line, and /** not a doc either */
    /** The library's title. */
    var title: String by prop("{")

    // the nested one has a doc for it, this one has not
    var note: String by prop("")

    /** Opens the library: class Door { closes it. */
    val onOpen = event(1)

    /** The count, after an event. */
    var count: Int by prop(0)
}
