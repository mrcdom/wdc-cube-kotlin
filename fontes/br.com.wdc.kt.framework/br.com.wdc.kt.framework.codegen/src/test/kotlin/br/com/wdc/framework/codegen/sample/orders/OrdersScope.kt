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

/** Writes an empty list whatever it holds, and an empty text for a `null`. */
data class Hollow(val items: List<String>, val note: String?) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("items").beginArray().endArray()
        json.name("note").value(note ?: "")
        json.endObject()
    }
}

/** A right one that is no data class, with a `var` its constructor does not take. */
class Late(val id: Long) : ScopeValue {
    var note: String? = null

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id)
        note?.let { json.name("note").value(it) }
        json.endObject()
    }

    override fun equals(other: Any?) = other is Late && other.id == id && other.note == note

    override fun hashCode() = id.hashCode()
}

/** What a [Drawing] holds: each class of it writes itself. */
sealed interface Shape : ScopeValue

@ScopeStruct
data class Circle(val radius: Int) : Shape {
    override fun writeJson(json: ExtensibleObjectOutput) = CircleJson.write(json, this)
}

@ScopeStruct
data class Drawing(val shape: Shape) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) = DrawingJson.write(json, this)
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
    var hollow: Hollow? by prop(null)
    var late: Late? by prop(null)
    var drawing: Drawing? by prop(null)
}
