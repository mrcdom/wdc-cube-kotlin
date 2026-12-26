package br.com.wdc.store.presentation.presenter.restricted.receipt

import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.Event
import br.com.wdc.framework.cube.Scope
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm

class ReceiptScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "e8d0bd8ae3bc"
    }

    var notifySuccess: Boolean by prop(false)
    var receipt: ReceiptForm? by prop(null)

    /** The receipt as a file, once the user asks for it: a one-time notice the view saves (see [downloadProp]). */
    var download: Download? by downloadProp()

    val onOpenProducts: Event = event(1)

    /** Offers the receipt on screen as a text file, in the user's language. */
    val onDownload: Event = event(2)
}
