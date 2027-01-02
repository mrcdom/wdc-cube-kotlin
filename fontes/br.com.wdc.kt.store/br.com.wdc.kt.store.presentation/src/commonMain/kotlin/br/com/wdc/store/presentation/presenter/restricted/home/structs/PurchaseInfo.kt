package br.com.wdc.store.presentation.presenter.restricted.home.structs

import br.com.wdc.store.api.purchase.PurchasesPageQuery.PurchaseSummary
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.lang.IsoText
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** A past purchase as the Home lists it. Equal by value: the same history loaded again is no change. */
data class PurchaseInfo(
    val id: Long = 0,
    /** The day it was made, in the client's time zone. */
    val date: LocalDate? = null,
    val total: Double = 0.0,
    val items: List<String> = emptyList(),
) : ScopeValue {

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id)
        date?.let { json.name("date").value(IsoText.of(it)!!) }
        json.name("total").value(total)
        json.name("items").beginArray()
        for (item in items) json.value(item)
        json.endArray()
        json.endObject()
    }

    companion object {
        /** [purchase] as the Home lists it, made on the day it was in [zone]. */
        fun of(purchase: PurchaseSummary, zone: TimeZone): PurchaseInfo = PurchaseInfo(
            id = purchase.id,
            date = Instant.fromEpochMilliseconds(purchase.purchasedAt).toLocalDateTime(zone).date,
            total = purchase.total,
            items = purchase.productNames,
        )
    }
}
