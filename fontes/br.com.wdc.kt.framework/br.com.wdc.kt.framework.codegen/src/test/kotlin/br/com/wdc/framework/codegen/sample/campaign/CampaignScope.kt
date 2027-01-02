package br.com.wdc.framework.codegen.sample.campaign

import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeStruct
import br.com.wdc.framework.cube.ScopeValue

/** A sample application: its package holds the scopes of the contract [CampaignScope] is tested with. */
class CampaignApp

/** A text as the sample's scopes carry it. */
@ScopeStruct
data class CampaignText(val key: String) : ScopeValue {
    override fun writeJson(json: ExtensibleObjectOutput) = CampaignTextJson.write(json, this)
}

/** Where a campaign stands. */
enum class CampaignStatus {
    /** Still being written. */
    DRAFT,

    /** On its way to the readers. */
    IN_PROGRESS,
    SENT,
}

/** A campaign as a row shows it. */
@ScopeStruct
data class CampaignRow(val name: String, val status: CampaignStatus?, val channel: Channel?) : ScopeValue {

    /** How a campaign reaches its readers. */
    enum class Channel {
        /** By mail. */
        MAIL,
        SMS,
    }

    override fun writeJson(json: ExtensibleObjectOutput) = CampaignRowJson.write(json, this)
}

/** The campaigns, filtered by their status. */
class CampaignScope : Scope() {
    companion object {
        const val CLASS_ID = "5a3c0e7f19b2"
    }

    /** The status the list shows; none for every one. */
    var status: CampaignStatus? by prop(null)

    /** The statuses the filter offers, in order. */
    var choices: List<CampaignStatus> by prop(emptyList())

    var rows: List<CampaignRow> by prop(emptyList())

    /** Shows the campaigns of a status, or of every one. */
    val onFilter = eventOf(1, FormParam.asEnum<CampaignStatus>("p.status"))
}
