package br.com.wdc.framework.rest.transaction

import br.com.wdc.framework.commons.serialization.SerializationToken
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.persistence.transaction.RemoteTransactionCoordinator
import br.com.wdc.framework.rest.RawJson
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.RestCall
import br.com.wdc.framework.rest.openapi.OperationDoc

/**
 * The routes of the client-driven remote transaction, over the coordinator of [transactions]:
 *
 * - `POST <base>/begin` with `{"txId", "parentTxId"?}` → `{"txId"}`: the client names the transaction it begins, so
 *   that a begin whose answer is lost can be rolled back by that id; `parentTxId` names the open transaction a
 *   `requiresNew` is opened beside;
 * - `POST <base>/commit`, `POST <base>/rollback` → `{"status": "committed" | "rolledback"}`;
 * - `GET <base>/status` → `{"status": "open" | "committed" | "rolledback" | "unknown"}`.
 *
 * On commit, rollback and status the `txId` comes in the `txHeader` header; without it, 400 (malformed request). The
 * owner is the `ownerKey` of [transactions], checked by the coordinator on every operation. Without a coordinator,
 * the routes answer 500.
 */
object RemoteTransactionRoutes {

    fun register(
        routes: RestApi.Routes,
        transactions: RestTransactions,
        basePath: String = "/api/tx",
        doc: (operation: String) -> (OperationDoc.() -> Unit)? = { null },
    ) {
        fun coordinator(): RemoteTransactionCoordinator =
            transactions.coordinator ?: throw IllegalStateException("Remote transaction coordinator not initialized")

        fun txId(call: RestCall): String =
            call.header(transactions.txHeader)?.takeIf { it.isNotBlank() } ?: throw InvalidRequestException("Missing ${transactions.txHeader} header")

        routes.post("$basePath/begin", doc = doc("begin")) { call ->
            val (txId, parentTxId) = beginRequest(call)
            val begun = coordinator().begin(
                txId = txId,
                ownerKey = transactions.ownerKey(call.request),
                quotaKey = transactions.quotaKey(call.request),
                parentTxId = parentTxId,
            )
            RawJson.field("txId", begun)
        }
        routes.post("$basePath/commit", doc = doc("commit")) { call ->
            coordinator().commit(txId(call), transactions.ownerKey(call.request))
            RawJson.field("status", "committed")
        }
        routes.post("$basePath/rollback", doc = doc("rollback")) { call ->
            coordinator().rollback(txId(call), transactions.ownerKey(call.request))
            RawJson.field("status", "rolledback")
        }
        routes.get("$basePath/status", doc = doc("status")) { call ->
            RawJson.field("status", coordinator().status(txId(call), transactions.ownerKey(call.request)))
        }
    }

    /** `{"txId": "<the client's id>", "parentTxId": "<the open one, for a requiresNew>"}`. */
    private fun beginRequest(call: RestCall): Pair<String, String?> {
        var txId: String? = null
        var parentTxId: String? = null
        call.readingBody {
            val input = call.bodyInput()
            input.beginObject()
            while (input.hasNext()) {
                when (input.nextName()) {
                    "txId" -> txId = input.nextString()
                    "parentTxId" -> parentTxId = if (input.peek() == SerializationToken.NULL) input.nextNull() else input.nextString()
                    else -> input.skipValue()
                }
            }
            input.endObject()
        }
        val named = txId ?: throw InvalidRequestException("Missing txId: the client names the transaction it begins")
        return named to parentTxId
    }
}
