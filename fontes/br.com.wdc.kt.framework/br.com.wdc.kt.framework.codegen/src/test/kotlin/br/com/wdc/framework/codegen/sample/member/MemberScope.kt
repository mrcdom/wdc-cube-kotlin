package br.com.wdc.framework.codegen.sample.member

import br.com.wdc.framework.cube.Scope

/** A sample whose enum has a constant named like a member of the generated enum. */
class MemberApp

enum class Pick { of, ALL }

class MemberScope : Scope() {
    companion object {
        const val CLASS_ID = "af5b6c2d4e75"
    }

    var pick: Pick? by prop(null)
}
