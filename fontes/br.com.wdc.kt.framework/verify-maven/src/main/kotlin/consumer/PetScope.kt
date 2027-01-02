package consumer

import br.com.wdc.framework.cube.Scope

/** A piece of a screen, of an application that takes the framework from its repository. */
class PetScope : Scope() {
    companion object {
        const val CLASS_ID = "5e1f0a7c93b2"
    }

    var name: String? by prop(null)

    val onSave = event(1)
}
