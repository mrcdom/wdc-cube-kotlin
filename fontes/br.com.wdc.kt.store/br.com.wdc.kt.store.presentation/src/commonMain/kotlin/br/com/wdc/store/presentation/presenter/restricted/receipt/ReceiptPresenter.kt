package br.com.wdc.store.presentation.presenter.restricted.receipt

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.exception.PurchaseNotFoundException
import br.com.wdc.framework.api.ApiException
import br.com.wdc.store.api.purchase.PurchaseStructs
import br.com.wdc.store.api.purchase.ReceiptQuery
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm
import kotlinx.coroutines.CancellationException

class ReceiptPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, ReceiptScope>(app, ReceiptScope()) {

    companion object {
        private val LOG = Log.getLogger("ReceiptPresenter")
    }

    // :: Public Instance Fields


    // :: Internal Instance Fields

    init {
        scope.onOpenProducts.bind { onOpenProducts() }
        scope.onDownload.bind { onDownload() }
    }

    // :: Cube API

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        val keys = ReceiptKeys(app, intent)
        // the purchase shown is the receipt's, in the scope: a navigation that fails gives it back with the receipt
        val pPurchaseId = keys.purchaseId ?: scope.receipt?.purchaseId ?: run {
            // no usable id in the address: nothing to show; go to the home, with the intent in transit
            HomeKeys(app, intent).flip()
            return false
        }
        scope.notifySuccess = keys.purchaseMade

        if (scope.receipt?.purchaseId != pPurchaseId) {
            scope.receipt = loadReceipt(pPurchaseId)
        }

        if (initialization) {
            if (scope.receipt == null) {
                throw AssertionError("Missing receipt")
            }

        }

        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        keys.showInParent(scope)

        return true
    }

    override fun publishParameters(intent: CubeIntent) {
        ReceiptKeys(app, intent).purchaseId = scope.receipt?.purchaseId
    }

    // :: User Actions

    private suspend fun onOpenProducts() {
        HomeKeys(app).flip()
    }

    /** The receipt on screen as a text file, in the user's language. */
    private fun onDownload() {
        val receipt = scope.receipt ?: return
        scope.download = ReceiptFile.of(receipt, app.clientLocale.language)
    }

    /**
     * The client's time zone changed: the receipt's day is made in it, so the receipt is read again. One that cannot
     * be read now stays as it was, and the log says why.
     */
    internal suspend fun timeZoneChanged() {
        val purchaseId = scope.receipt?.purchaseId ?: return
        scope.receipt = try {
            loadReceipt(purchaseId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The receipt {} was not read again in the new time zone: {}", purchaseId, e.message)
            return
        }
    }

    // :: Data Loaders

    /**
     * The receipt of one of the user's purchases, its day the one it was in the client's time zone. Someone else's is
     * the same as one that does not exist: [PurchaseNotFoundException], which fails the navigation.
     */
    private suspend fun loadReceipt(purchaseId: Long): ReceiptForm {
        val receipt = try {
            app.actions.run(ReceiptQuery(purchaseId)).receipt
        } catch (caught: ApiException) {
            if (caught.error == PurchaseStructs.Error.NOT_FOUND) throw PurchaseNotFoundException()
            throw caught
        }
        return ReceiptForm.of(receipt, app.timeZone)
    }
}
