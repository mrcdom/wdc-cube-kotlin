package br.com.wdc.framework.codegen.sample.ids.archive

import br.com.wdc.framework.cube.Scope

/** The campaigns already sent, a row each: a scope of the same simple name as the other package's. */
class CampaignScope : Scope() {
    companion object {
        const val CLASS_ID = "c0ffee00e004"
    }

    var rows: List<EntryRowScope> by scopes()

    val onClose = event(1)
}

/** One row of the archive, in the source file of its list. */
class EntryRowScope : Scope() {
    companion object {
        const val CLASS_ID = "c0ffee00e005"
    }

    var name: String? by prop(null)
}
