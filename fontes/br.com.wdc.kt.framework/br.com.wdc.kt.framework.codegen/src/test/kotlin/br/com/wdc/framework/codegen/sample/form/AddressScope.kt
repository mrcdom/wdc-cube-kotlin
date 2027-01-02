package br.com.wdc.framework.codegen.sample.form

import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** A sample application: its package holds a form with fields. */
class AddressApp

/** How an address is delivered to. */
enum class Delivery {
    /** At the door. */
    DOOR,

    /** At a locker. */
    LOCKER,
}

/** An address being written. */
class AddressScope : Scope() {
    companion object {
        const val CLASS_ID = "0f5e7a2c91e5"
    }

    /** Saves the address. */
    val onSave = event(1)

    /** The street, read when the address is saved. */
    var street: String? by field(FormParam.asString("street"), "")

    /** The postal code, which the presenter looks up as it is typed. */
    var postalCode: String? by liveField(2, FormParam.asString("postalCode"), "")

    /** Shown under the field. */
    var postalCodeError: String? by markOf(::postalCode)

    /** The building's number. */
    var number: Long? by field(FormParam.asLong("number"), null)

    /** How it is delivered to. */
    var delivery: Delivery? by field(FormParam.asEnum<Delivery>("delivery"), null)

    /** The day the address holds from, read when it is saved. */
    var movesOn: LocalDate? by field(FormParam.asDate("movesOn"), null)

    /** When the address was written down. */
    var madeAt: LocalDateTime? by prop(null)

    /** The time of day its door opens. */
    var opensAt: LocalTime? by prop(null)

    /** Moves the delivery to a day. */
    val onMoveTo = eventOf(3, FormParam.asDate("p.day"))
}
