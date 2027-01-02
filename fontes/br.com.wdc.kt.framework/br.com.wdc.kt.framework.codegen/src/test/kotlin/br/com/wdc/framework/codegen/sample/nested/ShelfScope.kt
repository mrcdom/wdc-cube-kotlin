package br.com.wdc.framework.codegen.sample.nested

import br.com.wdc.framework.cube.Scope

/** What the contract is read from: two scopes, each with a row of its own, of the same name. */
class NestedApp

/** A shelf. */
class ShelfScope : Scope() {
    companion object {
        const val CLASS_ID = "2b7c41d09e51"
    }

    var first: RowScope? by prop(null)
    var side: SideScope? by prop(null)

    /** A book on the shelf. */
    class RowScope : Scope() {
        companion object {
            const val CLASS_ID = "2b7c41d09e52"
        }

        /** The book's title. */
        var title: String by prop("")
        val onOpen = event(1)
    }
}

/** What stands beside the shelf. */
class SideScope : Scope() {
    companion object {
        const val CLASS_ID = "2b7c41d09e53"
    }
}

/** A mark of a shelf. */
@JvmInline
value class ShelfMark(val code: Int)
