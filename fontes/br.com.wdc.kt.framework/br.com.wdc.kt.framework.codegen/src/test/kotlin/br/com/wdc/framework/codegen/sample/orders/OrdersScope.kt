package br.com.wdc.framework.codegen.sample.orders

import br.com.wdc.framework.codegen.sample.campaign.CampaignText
import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.framework.cube.ScopeStruct
import br.com.wdc.framework.cube.ScopeValue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** A sample application, whose structures hold a value of each kind, and three of them write themselves wrong. */
class OrdersApp

enum class OrderField { NUMBER, TOTAL }

/** One of each kind of value a structure holds. */
@ScopeStruct
data class Order(
    val number: Long,
    val title: String?,
    val lines: Int,
    val total: Double?,
    val paid: Boolean,
    val field: OrderField,
    val day: LocalDate,
    val made: LocalDateTime?,
    val at: LocalTime,
    val order: List<SortTerm<OrderField>>,
    val receipt: Download?,
    val note: CampaignText,
    val tags: Set<String>,
    val more: Map<String, String>,
    val parts: List<Order>,
    val from: Order?,
) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) = OrderJson.write(json, this)
}

/** Forgets a field. */
data class Forgetful(val id: Long, val name: String) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id)
        json.endObject()
    }
}

/** Writes a number as a text, and a `null`. */
data class Careless(val id: Long, val name: String?) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id.toString())
        json.name("name")
        ScopeValue.write(json, name)
        json.endObject()
    }
}

/** Takes no value the check makes up. */
data class Code(val digits: String) : ScopeValue {
    init {
        require(digits.all { it.isDigit() }) { "digits only" }
    }

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("digits").value(digits)
        json.endObject()
    }
}

class OrdersScope : Scope() {
    companion object {
        const val CLASS_ID = "7b21d90c4e6a"
    }

    var error: ScopeError<CampaignText>? by prop(null)
    var orders: List<Order> by prop(emptyList())
    var forgetful: Forgetful? by prop(null)
    var careless: Careless? by prop(null)
    var code: Code? by prop(null)
}
