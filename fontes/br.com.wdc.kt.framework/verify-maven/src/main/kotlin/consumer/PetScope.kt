package consumer

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeStruct
import br.com.wdc.framework.cube.ScopeValue

/** A visit of the pet, as the screen lists it. */
@ScopeStruct
data class PetVisit(val id: Long, val reason: String?) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) = PetVisitJson.write(json, this)
}

/** A piece of a screen, of an application that takes the framework from its repository. */
class PetScope : Scope() {
    companion object {
        const val CLASS_ID = "5e1f0a7c93b2"
    }

    var name: String? by prop(null)

    var visits: List<PetVisit> by prop(emptyList())

    val onSave = event(1)
}
