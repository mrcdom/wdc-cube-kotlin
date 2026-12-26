package br.com.wdc.store.view.remote.react.kotlin.views

import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewProps
import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewsContext
import br.com.wdc.framework.cube.remote.bridge.react.useView
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.i18n.*
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.receipt.useReceiptScope
import br.com.wdc.store.view.remote.react.kotlin.theme.StoreColors
import br.com.wdc.store.view.remote.react.kotlin.util.formatDate
import br.com.wdc.store.view.remote.react.kotlin.util.formatPrice
import br.com.wdc.store.view.remote.react.kotlin.util.messages
import mui.icons.material.ArrowBack
import mui.icons.material.CheckCircle
import mui.icons.material.Download
import mui.icons.material.Receipt
import mui.material.Box
import mui.material.Button
import mui.material.ButtonVariant
import mui.material.Chip
import mui.material.CircularProgress
import mui.material.Divider
import mui.material.Paper
import mui.material.Size
import mui.material.Stack
import mui.material.StackDirection
import mui.material.Typography
import mui.material.styles.TypographyVariant
import mui.system.responsive
import mui.system.sx
import react.FC
import react.Key
import react.ReactNode
import react.create
import react.useRequired
import web.cssom.*
import web.dom.ElementId

/** A purchase's receipt; right after buying, with the success banner (`notifySuccess`). */
val ReceiptView = FC<RemoteViewProps> { props ->
    val (state, send) = useReceiptScope(props)
    val receipt = state.receipt
    // once per file: a receipt asked for is saved
    useRequired(RemoteViewsContext).bridge.saveDownload(state.download?.scope)
    val muted = StoreColors.OnSurfaceVariant.unsafeCast<Color>()
    val priceColor = StoreColors.PriceColor.unsafeCast<Color>()
    val medium = integer(StoreTokens.FontWeight.Medium).unsafeCast<FontWeight>()

    if (receipt == null) {
        Box {
            sx { display = Display.flex; justifyContent = JustifyContent.center; padding = 48.px }
            CircularProgress()
        }
        return@FC
    }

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

                if (state.notifySuccess) {
                    Paper {
                        elevation = 0
                        sx {
                            padding = 20.px
                            borderRadius = StoreTokens.Radius.Md.px
                            backgroundColor = StoreColors.SuccessContainer.unsafeCast<BackgroundColor>()
                            textAlign = TextAlign.center
                        }
                        Stack {
                            direction = responsive(StackDirection.column)
                            spacing = responsive(1)
                            sx { alignItems = AlignItems.center }
                            CheckCircle {
                                sx { fontSize = 32.px; color = StoreColors.SuccessColor.unsafeCast<Color>() }
                            }
                            Typography {
                                variant = TypographyVariant.subtitle1
                                sx { fontWeight = medium; color = StoreColors.SuccessColor.unsafeCast<Color>() }
                                +messages.receiptCompleted()
                            }
                        }
                    }
                }

                // Header
                Stack {
                    direction = responsive(StackDirection.row)
                    sx { justifyContent = JustifyContent.spaceBetween; alignItems = AlignItems.center }
                    Stack {
                        direction = responsive(StackDirection.row)
                        spacing = responsive(1)
                        sx { alignItems = AlignItems.center }
                        Receipt { sx { fontSize = 28.px } }
                        Typography {
                            variant = TypographyVariant.h5
                            sx { fontWeight = medium; fontSize = StoreTokens.FontSize.Display.px }
                            +messages.receiptTitle()
                        }
                    }
                    receipt.date?.let { date ->
                        Chip {
                            label = ReactNode(formatDate(date.toDouble()))
                            size = Size.small
                            sx { backgroundColor = StoreColors.SurfaceVariant.unsafeCast<BackgroundColor>() }
                        }
                    }
                }

                Divider()

                // Column titles
                Stack {
                    direction = responsive(StackDirection.row)
                    sx { justifyContent = JustifyContent.spaceBetween; paddingLeft = StoreTokens.Spacing.Xs.px; paddingRight = StoreTokens.Spacing.Xs.px }
                    Typography {
                        variant = TypographyVariant.caption
                        sx { flex = Flex(number(1.0), number(1.0), 0.px); color = muted }
                        +messages.receiptItem()
                    }
                    Typography {
                        variant = TypographyVariant.caption
                        sx { width = 50.px; textAlign = TextAlign.center; color = muted }
                        +messages.receiptQuantity()
                    }
                    Typography {
                        variant = TypographyVariant.caption
                        sx { width = 100.px; textAlign = TextAlign.right; color = muted }
                        +messages.receiptPrice()
                    }
                }

                // Items
                Stack {
                    direction = responsive(StackDirection.column)
                    spacing = responsive(1)
                    receipt.items.forEachIndexed { index, item ->
                        Paper {
                            key = Key("$index")
                            elevation = 0
                            sx {
                                padding = StoreTokens.Spacing.Md.px
                                borderRadius = StoreTokens.Radius.Sm.px
                                backgroundColor = StoreColors.SurfaceVariant40.unsafeCast<BackgroundColor>()
                            }
                            Stack {
                                direction = responsive(StackDirection.row)
                                sx { justifyContent = JustifyContent.spaceBetween; alignItems = AlignItems.center }
                                Typography {
                                    variant = TypographyVariant.body2
                                    sx { flex = Flex(number(1.0), number(1.0), 0.px); fontWeight = medium }
                                    +(item.description ?: "")
                                }
                                Typography {
                                    variant = TypographyVariant.body2
                                    sx { width = 50.px; textAlign = TextAlign.center; color = muted }
                                    +messages.receiptQuantityTimes(item.quantity)
                                }
                                Typography {
                                    variant = TypographyVariant.body2
                                    sx {
                                        width = 100.px
                                        textAlign = TextAlign.right
                                        color = priceColor
                                        fontWeight = medium
                                    }
                                    +"\$${formatPrice(item.value)}"
                                }
                            }
                        }
                    }
                }

                // Total
                Divider()
                Stack {
                    direction = responsive(StackDirection.row)
                    spacing = responsive(1)
                    sx { justifyContent = JustifyContent.flexEnd; alignItems = AlignItems.center }
                    Typography {
                        variant = TypographyVariant.subtitle1
                        sx { color = muted }
                        +messages.cartTotal()
                    }
                    Box {
                        sx {
                            backgroundColor = StoreColors.PriceBackground.unsafeCast<BackgroundColor>()
                            borderRadius = 10.px
                            padding = Padding(6.px, 14.px)
                        }
                        Typography {
                            variant = TypographyVariant.h6
                            sx { fontWeight = FontWeight.bold; fontSize = 22.px; color = priceColor }
                            +"\$${formatPrice(receipt.total)}"
                        }
                    }
                }

                Stack {
                    direction = responsive(StackDirection.row)
                    sx { justifyContent = JustifyContent.spaceBetween }
                    Button {
                        id = ElementId("receipt-download")
                        variant = ButtonVariant.outlined
                        startIcon = Download.create()
                        onClick = { send.onDownload() }
                        sx { borderRadius = StoreTokens.Radius.Md.px; height = 48.px; textTransform = None.none }
                        +messages.receiptDownload()
                    }
                    Button {
                        variant = ButtonVariant.contained
                        startIcon = ArrowBack.create()
                        onClick = { send.onOpenProducts() }
                        sx { borderRadius = StoreTokens.Radius.Md.px; height = 48.px; textTransform = None.none; fontWeight = medium }
                        +messages.cartContinueShopping()
                    }
                }
            }
        }
    }
}
