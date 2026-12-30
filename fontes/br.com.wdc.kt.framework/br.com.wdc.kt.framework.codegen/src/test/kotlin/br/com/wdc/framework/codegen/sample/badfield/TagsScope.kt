package br.com.wdc.framework.codegen.sample.badfield

import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope

/** A sample application whose form has a field of a list, which the contract refuses. */
class TagsApp

/** A form with a field of a list. */
class TagsScope : Scope() {
    companion object {
        const val CLASS_ID = "0f5e7a2c91f6"
    }

    /** The tags, as a list. */
    var tags: List<String> by field(FormParam.of("tags") { listOf(it.toString()) }, emptyList())
}
