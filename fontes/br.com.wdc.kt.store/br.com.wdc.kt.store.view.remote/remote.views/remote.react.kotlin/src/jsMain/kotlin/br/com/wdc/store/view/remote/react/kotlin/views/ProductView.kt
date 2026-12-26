package br.com.wdc.store.view.remote.react.kotlin.views

import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewProps
import br.com.wdc.framework.cube.remote.bridge.react.useView
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.i18n.*
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.products.useProductScope
import br.com.wdc.store.view.remote.react.kotlin.theme.StoreColors
import br.com.wdc.store.view.remote.react.kotlin.util.formatPrice
import br.com.wdc.store.view.remote.react.kotlin.util.messages
import br.com.wdc.store.view.remote.react.kotlin.util.productImagePath
import br.com.wdc.store.view.remote.react.kotlin.util.stripHtml
import br.com.wdc.store.view.remote.react.kotlin.util.text
import mui.icons.material.Image
import mui.icons.material.Add
import mui.icons.material.AddShoppingCart
import mui.icons.material.ArrowBack
import mui.icons.material.Remove
import mui.material.Alert
import mui.material.Box
import mui.material.Button
import mui.material.ButtonVariant
import mui.material.CircularProgress
import mui.material.Divider
import mui.material.IconButton
import mui.material.Paper
import mui.material.Size
import mui.material.Stack
import mui.material.StackDirection
import mui.material.TextField
import mui.material.Typography
import mui.material.styles.TypographyVariant
import mui.system.responsive
import mui.system.sx
import react.FC
import react.ReactNode
import react.create
import react.dom.html.ReactHTML.img
import react.dom.html.ReactHTML.input
import react.useEffect
import react.useRef
import react.useState
import web.cssom.*
import web.html.HTMLInputElement
import web.dom.ElementId

/**
 * A product: name, description, price and image, with a quantity chosen here (client-side state, starting at 1) that
 * goes as `p.quantity` with "Add to Cart". A user who may change prices (`priceEditable`) also gets a price editor,
 * whose text goes as `p.price` with "Change price"; the server checks the role again.
 */
val ProductView = FC<RemoteViewProps> { props ->
    val (state, send) = useProductScope(props)
    val product = state.product
    // as text: a Kotlin Long is a new object on each read, and the effect compares its keys by identity
    val productId = product?.id?.toString()

    var quantity by useState(1)
    val newPriceRef = useRef<HTMLInputElement>(null)
    // another product, a fresh quantity
    useEffect(productId) { quantity = 1 }

    if (product == null) {
        Stack {
            direction = responsive(StackDirection.column)
            spacing = responsive(2)
            sx { alignItems = AlignItems.center; padding = 48.px }
            CircularProgress()
            Typography {
                variant = TypographyVariant.body2
                sx { color = StoreColors.OnSurfaceVariant.unsafeCast<Color>() }
                +messages.productLoading()
            }
        }
        return@FC
    }

    val name = product.name ?: ""
    val description = product.description?.let(::stripHtml) ?: ""

    Box {
        sx {
            display = Display.flex
            justifyContent = JustifyContent.center
            padding = Padding(StoreTokens.Spacing.Lg.px, 10.px, StoreTokens.Spacing.Lg.px, StoreTokens.Spacing.Lg.px)
        }
        Box {
            sx { maxWidth = 600.px; width = 100.pct }
            Stack {
                direction = responsive(StackDirection.column)
                spacing = responsive(2)

                val errorMessage = state.error?.text()
                if (!errorMessage.isNullOrEmpty()) {
                    Alert {
                        severity = "error"
                        sx { borderRadius = StoreTokens.Radius.Sm.px }
                        +errorMessage
                    }
                }

                Typography {
                    variant = TypographyVariant.h4
                    sx { fontWeight = FontWeight.bold }
                    +name
                }

                Divider()

                if (description.isNotEmpty()) {
                    Paper {
                        elevation = 0
                        sx {
                            padding = StoreTokens.Spacing.Lg.px
                            borderRadius = StoreTokens.Radius.Sm.px
                            backgroundColor = StoreColors.SurfaceVariant50.unsafeCast<BackgroundColor>()
                        }
                        Typography {
                            variant = TypographyVariant.body1
                            sx {
                                color = StoreColors.OnSurfaceVariant.unsafeCast<Color>()
                                lineHeight = 24.px.unsafeCast<LineHeight>()
                                whiteSpace = WhiteSpace.preWrap
                            }
                            +description
                        }
                    }
                }

                // Price and quantity, then the image
                Stack {
                    direction = responsive(StackDirection.row)
                    spacing = responsive(3)
                    sx { alignItems = AlignItems.center }

                    Stack {
                        direction = responsive(StackDirection.column)
                        spacing = responsive(2)
                        sx { flex = Flex(number(1.0), number(1.0), 0.px) }

                        Box {
                            sx {
                                backgroundColor = StoreColors.PriceBackground.unsafeCast<BackgroundColor>()
                                borderRadius = StoreTokens.Radius.Md.px
                                paddingTop = StoreTokens.Spacing.Md.px
                                paddingBottom = StoreTokens.Spacing.Md.px
                                textAlign = TextAlign.center
                            }
                            Typography {
                                variant = TypographyVariant.body1
                                sx {
                                    color = StoreColors.PriceColor.unsafeCast<Color>()
                                    fontWeight = integer(StoreTokens.FontWeight.Medium).unsafeCast<FontWeight>()
                                    fontSize = StoreTokens.FontSize.BodyLarge.px
                                }
                                +"\$${formatPrice(product.price)}"
                            }
                        }

                        if (state.priceEditable) {
                            Stack {
                                direction = responsive(StackDirection.row)
                                spacing = responsive(1)
                                sx { alignItems = AlignItems.center }
                                TextField {
                                    label = ReactNode(messages.productNewPrice())
                                    this.name = "product-new-price"
                                    inputRef = newPriceRef
                                    size = Size.small
                                    asDynamic().inputMode = "decimal"
                                }
                                Button {
                                    variant = ButtonVariant.outlined
                                    sx { borderRadius = StoreTokens.Radius.Md.px; textTransform = None.none }
                                    onClick = { send.onChangePrice(newPriceRef.current?.value ?: "") }
                                    +messages.productChangePrice()
                                }
                            }
                        }

                        Stack {
                            direction = responsive(StackDirection.row)
                            spacing = responsive(1)
                            sx { alignItems = AlignItems.center }
                            Typography {
                                variant = TypographyVariant.body1
                                sx { fontWeight = FontWeight.bold }
                                +messages.cartQuantity()
                            }
                            Paper {
                                elevation = 0
                                sx {
                                    borderRadius = StoreTokens.Radius.Md.px
                                    backgroundColor = StoreColors.SurfaceVariant.unsafeCast<BackgroundColor>()
                                    display = Display.flex
                                    alignItems = AlignItems.center
                                    paddingLeft = StoreTokens.Spacing.Xs.px
                                    paddingRight = StoreTokens.Spacing.Xs.px
                                }
                                IconButton {
                                    size = Size.small
                                    disabled = quantity <= 1
                                    onClick = { if (quantity > 1) quantity -= 1 }
                                    Remove()
                                }
                                Typography {
                                    variant = TypographyVariant.h6
                                    sx { fontWeight = FontWeight.bold; paddingLeft = 20.px; paddingRight = 20.px }
                                    +"$quantity"
                                }
                                IconButton {
                                    size = Size.small
                                    onClick = { quantity += 1 }
                                    Add()
                                }
                            }
                        }
                    }

                    // the image, and its replacement: offered only to a user who may replace it
                    Stack {
                        direction = responsive(StackDirection.column)
                        spacing = responsive(1)
                        sx { alignItems = AlignItems.center }
                        Box {
                            sx {
                                width = 120.px
                                height = 120.px
                                borderRadius = StoreTokens.Radius.Md.px
                                overflow = Overflow.hidden
                                backgroundColor = StoreColors.SurfaceVariant.unsafeCast<BackgroundColor>()
                            }
                            img {
                                val path = productImagePath(productId)
                                // an image replaced here is fetched again: its address stays the same
                                val version = state.imageVersion ?: 0
                                src = if (version > 0) "$path?v=$version" else path
                                alt = name
                                style = js("({width: '120px', height: '120px', objectFit: 'contain'})")
                                    .unsafeCast<react.CSSProperties>()
                            }
                        }
                        val step = state.imageProgress?.text()
                        if (step != null) {
                            Typography {
                                id = ElementId("product-image-progress")
                                variant = TypographyVariant.body2
                                sx { color = StoreColors.OnSurfaceVariant.unsafeCast<Color>() }
                                +step
                            }
                        } else if (state.imageEditable) {
                            Button {
                                asDynamic().component = "label"
                                size = Size.small
                                startIcon = Image.create()
                                sx { textTransform = None.none }
                                +messages.productChangeImage()
                                input {
                                    id = ElementId("product-change-image")
                                    asDynamic().type = "file"
                                    asDynamic().hidden = true
                                    accept = "image/png,image/jpeg"
                                    onChange = { event ->
                                        val chosen = event.target.files?.item(0)
                                        event.target.value = "" // the same file may be chosen again
                                        if (chosen != null) send.onChangeImage(chosen.unsafeCast<org.w3c.files.Blob>())
                                    }
                                }
                            }
                        }
                    }
                }

                Stack {
                    direction = responsive(StackDirection.row)
                    spacing = responsive(2)
                    sx { justifyContent = JustifyContent.center }
                    Button {
                        variant = ButtonVariant.outlined
                        startIcon = ArrowBack.create()
                        onClick = { send.onOpenProducts() }
                        sx { borderRadius = StoreTokens.Radius.Md.px; height = 48.px; textTransform = None.none }
                        +messages.productBack()
                    }
                    Button {
                        variant = ButtonVariant.contained
                        startIcon = AddShoppingCart.create()
                        onClick = { send.onAddToCart(quantity) }
                        sx { borderRadius = StoreTokens.Radius.Md.px; height = 48.px; textTransform = None.none }
                        +messages.productAddToCart()
                    }
                }
            }
        }
    }
}
