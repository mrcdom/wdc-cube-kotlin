package br.com.wdc.framework.codegen.sample.badpresenter

import br.com.wdc.framework.cube.PresenterBase
import br.com.wdc.framework.cube.Scope

/** A sample application whose scope holds presenters, which the contract refuses. */
class TabsApp

/** A tab. */
interface Tab : PresenterBase

/** A prop that holds presenters, inside a map of lists. */
class TabsScope : Scope() {
    companion object {
        const val CLASS_ID = "c0ffee00e006"
    }

    /** The live tabs. */
    var tabs: Map<String, List<Tab>> by prop(emptyMap())
}
