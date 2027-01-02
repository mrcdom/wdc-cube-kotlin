package br.com.wdc.framework.codegen.sample.ids.campaign

import br.com.wdc.framework.cube.Scope

/** A campaign being written. */
class CampaignScope : Scope() {
    companion object {
        const val CLASS_ID = "c0ffee00e001"
    }

    var name: String? by prop(null)
}
