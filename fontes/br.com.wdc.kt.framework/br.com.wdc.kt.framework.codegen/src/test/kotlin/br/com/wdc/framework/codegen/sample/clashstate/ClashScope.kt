package br.com.wdc.framework.codegen.sample.clashstate

import br.com.wdc.framework.cube.Scope

/** A sample whose enum is named like the state the contract writes for its scope. */
class ClashStateApp

enum class ClashState { ON, OFF }

class ClashScope : Scope() {
    companion object {
        const val CLASS_ID = "7c2e3f9a1b42"
    }

    var state: ClashState? by prop(null)
}
