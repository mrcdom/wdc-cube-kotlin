package br.com.wdc.framework.codegen.sample.reserved

import br.com.wdc.framework.cube.Scope

/** A sample whose enum has a constant named by a word TypeScript reserves. */
class ReservedApp

enum class Action { KEEP, delete }

class ReservedScope : Scope() {
    companion object {
        const val CLASS_ID = "9e4a5b1c3d64"
    }

    var action: Action? by prop(null)
}
