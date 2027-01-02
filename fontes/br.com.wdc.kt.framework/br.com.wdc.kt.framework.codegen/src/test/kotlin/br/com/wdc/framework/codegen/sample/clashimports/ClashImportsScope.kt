package br.com.wdc.framework.codegen.sample.clashimports

import br.com.wdc.framework.cube.Scope

/** A sample whose scope carries two enums of one name, from two packages. */
class ClashImportsApp

class ClashImportsScope : Scope() {
    companion object {
        const val CLASS_ID = "8d3f4a0b2c53"
    }

    var first: br.com.wdc.framework.codegen.sample.clashimports.a.Level? by prop(null)
    var second: br.com.wdc.framework.codegen.sample.clashimports.b.Level? by prop(null)
}
