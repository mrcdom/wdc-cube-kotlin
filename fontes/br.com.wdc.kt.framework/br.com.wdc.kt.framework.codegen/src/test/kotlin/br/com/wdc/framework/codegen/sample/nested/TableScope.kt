package br.com.wdc.framework.codegen.sample.nested

import br.com.wdc.framework.cube.Scope

/** A table. */
class TableScope : Scope() {
    companion object {
        const val CLASS_ID = "2b7c41d09e54"
    }

    var first: RowScope? by prop(null)

    /** A reader at the table. */
    class RowScope : Scope() {
        companion object {
            const val CLASS_ID = "2b7c41d09e55"
        }

        /** The reader's name. */
        var title: String by prop("")
        var note: String by prop("")
    }

    /** The table's own title. */
    var title: String by prop("")

    /** The table's own note. */
    var note: String by prop("")
}
