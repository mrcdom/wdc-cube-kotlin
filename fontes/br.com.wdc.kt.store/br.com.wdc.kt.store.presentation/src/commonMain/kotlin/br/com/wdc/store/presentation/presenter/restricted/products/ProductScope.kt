package br.com.wdc.store.presentation.presenter.restricted.products

import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.Event
import br.com.wdc.framework.cube.EventOf
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo

class ProductScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "48b693f67410"
    }

    var product: ProductInfo? by prop(null)
    var error: ScopeError<Message>? by prop(null)

    /** Whether the signed-in user may change the price: the screen offers it; the server checks it again. */
    var priceEditable: Boolean by prop(false)

    /** Whether the signed-in user may replace the image: the screen offers it; the server checks it again. */
    var imageEditable: Boolean by prop(false)

    /** The step the image being sent is at (reading it, saving it); `null` when none is being sent. */
    var imageProgress: Message? by prop(null)

    /**
     * How many times the image was replaced here: the image's address stays the same, so a view fetches it again
     * when this changes (`?v=` of its own, which the image route ignores).
     */
    var imageVersion: Int by prop(0)

    val onOpenProducts: Event = event(1)
    val onAddToCart: EventOf<Int?> = eventOf(2, FormParam.asInt("p.quantity"))

    /** Changes the price to what the user typed. */
    val onChangePrice: EventOf<String?> = eventOf(3, FormParam.asString("p.price"))

    /** Replaces the image with the file the user chose. */
    val onChangeImage: EventOf<ChosenFile> = eventOf(4, FormParam.file("p.image"))
}
