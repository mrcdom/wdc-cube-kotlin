package consumer

import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.JsonRecord

/** A structure of an action: its codec is the one the published processor writes. */
@JsonRecord(what = "a new pet")
data class NewPet(val name: String, val weight: Int?) {
    companion object Codec : JsonCodec<NewPet> by NewPetCodec
}
