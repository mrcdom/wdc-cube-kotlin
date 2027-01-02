package br.com.wdc.framework.codegen.sample.badstructure

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.PresenterBase
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeValue

/** A sample application whose scope holds presenters inside a structure, which the contract refuses. */
class CellsApp

/** A tab. */
interface Tab : PresenterBase

/** A structure that holds a presenter. */
data class Cell(val tab: Tab) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject().endObject()
    }
}

/** A prop that holds presenters, inside the structures of a map. */
class CellsScope : Scope() {
    companion object {
        const val CLASS_ID = "c0ffee00e008"
    }

    /** The cells, by name. */
    var cells: Map<String, Cell> by prop(emptyMap())
}
