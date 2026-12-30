package br.com.wdc.framework.codegen.sample.clashpath

import br.com.wdc.framework.cube.Scope

/** A sample whose two nested enums of one name would be written to one file. */
class ClashPathApp

class First {
    enum class Status { ON }
}

class Second {
    enum class Status { OFF }
}

class ClashPathScope : Scope() {
    companion object {
        const val CLASS_ID = "6b1d2e8f0a31"
    }

    var first: First.Status? by prop(null)
    var second: Second.Status? by prop(null)
}
