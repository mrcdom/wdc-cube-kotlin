package br.com.wdc.store.nativeui.android.views

import br.com.wdc.store.i18n.productChangeImage
import br.com.wdc.store.i18n.productAddToCart
import br.com.wdc.store.i18n.productBack
import br.com.wdc.store.i18n.productChangePrice
import br.com.wdc.store.i18n.productNewPrice
import br.com.wdc.store.i18n.cartQuantity
import br.com.wdc.store.design.StoreTokens
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import br.com.wdc.store.nativeui.android.theme.*
import br.com.wdc.store.nativeui.android.toolkit.AbstractViewAndroid
import br.com.wdc.store.nativeui.android.toolkit.AndroidDom
import br.com.wdc.store.nativeui.android.toolkit.ViewUtils
import br.com.wdc.store.nativeui.android.AndroidNativeStoreApplication
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.nativeui.android.toolkit.AndroidFiles

class ProductViewAndroid(app: AndroidNativeStoreApplication, scope: ProductScope) : AbstractViewAndroid<ProductScope>("product-view", app, scope) {

    private lateinit var imageView: ImageView
    private lateinit var nameLabel: TextView
    private lateinit var descriptionLabel: TextView
    private lateinit var priceLabel: TextView
    private lateinit var quantityLabel: TextView
    private lateinit var addButton: Button
    private lateinit var backButton: Button
    private lateinit var errorLabel: TextView
    private lateinit var priceEditor: LinearLayout
    private lateinit var newPriceField: EditText
    private lateinit var imageProgressLabel: TextView
    private lateinit var changeImageButton: Button

    private var lastProductId: Long = -1
    private var lastPrice: Double? = null
    private var lastError: Message? = null
    private var quantity = 1
    private var imageVersion = 0

    override fun createView(): View {
        val ctx = RootViewAndroid.appContext
        val density = ctx.resources.displayMetrics.density

        return AndroidDom.build(ctx) {
            val root = parent()
            root.setBackgroundColor(StoreColors.Background)

            scrollView {
                vStack(spacing = (Dimens.spacingLg * density).toInt(), configure = {
                    setPadding((Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt())
                }) {
                    // Error label
                    errorLabel = textView {
                        setTextColor(StoreColors.Error)
                        textSize = StoreTokens.FontSize.Body.toFloat()
                        visibility = View.GONE
                    }

                    // Title
                    nameLabel = textView {
                        textSize = 26f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(StoreColors.OnSurface)
                    }

                    // Separator
                    frame(configure = {
                        setBackgroundColor(StoreColors.SurfaceVariant)
                        (layoutParams as LinearLayout.LayoutParams).height = 1
                    })

                    // Description card
                    frame(configure = {
                        background = StoreStyles.roundedBackground(StoreColors.Surface, Dimens.radiusSm * density)
                        StoreStyles.applyCardStyle(this, Dimens.radiusSm.toFloat())
                        setPadding((Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt())
                    }) {
                        descriptionLabel = textView {
                            textSize = StoreTokens.FontSize.Body.toFloat()
                            setTextColor(StoreColors.OnSurfaceVariant)
                            (layoutParams as FrameLayout.LayoutParams).width = ViewGroup.LayoutParams.MATCH_PARENT
                        }
                    }

                    // Price + Image row
                    hStack(configure = {
                        gravity = Gravity.TOP
                    }) {
                        // Left side: price + quantity
                        vStack(spacing = (Dimens.spacingMd * density).toInt(), configure = {
                            (layoutParams as LinearLayout.LayoutParams).apply {
                                width = 0
                                weight = 1f
                            }
                        }) {
                            // Price badge (wide)
                            frame(configure = {
                                background = StoreStyles.roundedBackground(StoreColors.PriceBackground, Dimens.radiusSm * density)
                                (layoutParams as LinearLayout.LayoutParams).apply {
                                    width = ViewGroup.LayoutParams.MATCH_PARENT
                                    height = (40 * density).toInt()
                                }
                            }) {
                                priceLabel = textView {
                                    textSize = 18f
                                    setTypeface(null, Typeface.BOLD)
                                    setTextColor(StoreColors.PriceColor)
                                    gravity = Gravity.CENTER
                                    (layoutParams as FrameLayout.LayoutParams).apply {
                                        width = ViewGroup.LayoutParams.MATCH_PARENT
                                        height = ViewGroup.LayoutParams.MATCH_PARENT
                                        gravity = Gravity.CENTER
                                    }
                                }
                            }

                            // Price editor: offered only to a user who may change prices; the server checks it again
                            priceEditor = hStack(configure = {
                                gravity = Gravity.CENTER_VERTICAL
                                visibility = View.GONE
                            }) {
                                newPriceField = editText(messages.productNewPrice()) {
                                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                                    textSize = StoreTokens.FontSize.Body.toFloat()
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = 0
                                        weight = 1f
                                    }
                                }
                                button(messages.productChangePrice()) {
                                    textSize = 14f
                                    setTextColor(StoreColors.Primary)
                                    background = StoreStyles.borderPill(StoreColors.Primary, Dimens.radiusMd * density)
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = ViewGroup.LayoutParams.WRAP_CONTENT
                                        marginStart = (Dimens.spacingSm * density).toInt()
                                    }
                                    setOnClickListener {
                                        val typed = newPriceField.text.toString()
                                        safeAction("changePrice") { scope.onChangePrice(typed) }
                                    }
                                }
                            }

                            // Quantity selector
                            hStack(configure = {
                                gravity = Gravity.CENTER_VERTICAL
                            }) {
                                textView {
                                    text = messages.cartQuantity()
                                    textSize = StoreTokens.FontSize.Body.toFloat()
                                    setTypeface(null, Typeface.BOLD)
                                    setTextColor(StoreColors.OnSurface)
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = ViewGroup.LayoutParams.WRAP_CONTENT
                                        marginEnd = (Dimens.spacingMd * density).toInt()
                                    }
                                }
                                // Minus button
                                button("−") {
                                    textSize = 18f
                                    setTextColor(StoreColors.OnSurfaceVariant)
                                    background = StoreStyles.roundedBackground(StoreColors.SurfaceVariant, 6 * density)
                                    gravity = Gravity.CENTER
                                    setPadding(0, 0, 0, 0)
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = (36 * density).toInt()
                                        height = (36 * density).toInt()
                                    }
                                    setOnClickListener {
                                        if (quantity > 1) { quantity--; quantityLabel.text = quantity.toString() }
                                    }
                                }
                                // Quantity number
                                quantityLabel = textView {
                                    text = "1"
                                    textSize = 18f
                                    setTypeface(null, Typeface.BOLD)
                                    setTextColor(StoreColors.OnSurface)
                                    gravity = Gravity.CENTER
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = (40 * density).toInt()
                                    }
                                }
                                // Plus button
                                button("+") {
                                    textSize = 18f
                                    setTextColor(StoreColors.OnSurfaceVariant)
                                    background = StoreStyles.roundedBackground(StoreColors.SurfaceVariant, 6 * density)
                                    gravity = Gravity.CENTER
                                    setPadding(0, 0, 0, 0)
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = (36 * density).toInt()
                                        height = (36 * density).toInt()
                                    }
                                    setOnClickListener {
                                        quantity++; quantityLabel.text = quantity.toString()
                                    }
                                }
                            }
                        }

                        // Right side: product image, and its replacement (offered only to a user who may replace
                        // it; the server checks it again)
                        vStack(spacing = (Dimens.spacingSm * density).toInt(), configure = {
                            gravity = Gravity.CENTER_HORIZONTAL
                            (layoutParams as LinearLayout.LayoutParams).apply {
                                width = ViewGroup.LayoutParams.WRAP_CONTENT
                                marginStart = (Dimens.spacingLg * density).toInt()
                            }
                        }) {
                            imageView = imageView {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                setBackgroundColor(StoreColors.SurfaceVariant)
                                (layoutParams as LinearLayout.LayoutParams).apply {
                                    width = (160 * density).toInt()
                                    height = (160 * density).toInt()
                                }
                            }
                            imageProgressLabel = textView {
                                textSize = 13f
                                setTextColor(StoreColors.OnSurfaceVariant)
                                gravity = Gravity.CENTER
                                visibility = View.GONE
                            }
                            changeImageButton = button(messages.productChangeImage()) {
                                textSize = 13f
                                setTextColor(StoreColors.Primary)
                                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                visibility = View.GONE
                                (layoutParams as LinearLayout.LayoutParams).width = ViewGroup.LayoutParams.WRAP_CONTENT
                                setOnClickListener {
                                    AndroidFiles.pick(app, listOf("image/png", "image/jpeg")) { file ->
                                        safeAction("changeImage") { scope.onChangeImage(file) }
                                    }
                                }
                            }
                        }
                    }

                    // Buttons row
                    hStack(configure = {
                        gravity = Gravity.CENTER_VERTICAL
                        (layoutParams as LinearLayout.LayoutParams).topMargin = (Dimens.spacingSm * density).toInt()
                    }) {
                        // Back button (outline)
                        backButton = button(messages.productBack()) {
                            textSize = 15f
                            setTextColor(StoreColors.Primary)
                            background = StoreStyles.borderPill(StoreColors.Primary, Dimens.radiusMd * density)
                            val padH = (20 * density).toInt()
                            val padV = (Dimens.spacingMd * density).toInt()
                            setPadding(padH, padV, padH, padV)
                            setCompoundDrawablesRelativeWithIntrinsicBounds(
                                StoreIcons.arrowBack(ctx, 18, StoreColors.Primary), null, null, null
                            )
                            compoundDrawablePadding = (6 * density).toInt()
                            (layoutParams as LinearLayout.LayoutParams).apply {
                                width = ViewGroup.LayoutParams.WRAP_CONTENT
                                height = (48 * density).toInt()
                                marginEnd = (Dimens.spacingMd * density).toInt()
                            }
                            setOnClickListener { safeAction("back") { scope.onOpenProducts() } }
                        }

                        // Add to Cart button (primary)
                        addButton = button(messages.productAddToCart()) {
                            textSize = 15f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(android.graphics.Color.WHITE)
                            background = StoreStyles.roundedBackground(StoreColors.Primary, Dimens.radiusMd * density)
                            val padH = (20 * density).toInt()
                            val padV = (Dimens.spacingMd * density).toInt()
                            setPadding(padH, padV, padH, padV)
                            setCompoundDrawablesRelativeWithIntrinsicBounds(
                                StoreIcons.addShoppingCart(ctx, 20, android.graphics.Color.WHITE), null, null, null
                            )
                            compoundDrawablePadding = (Dimens.spacingSm * density).toInt()
                            (layoutParams as LinearLayout.LayoutParams).apply {
                                width = 0
                                weight = 1f
                                height = (48 * density).toInt()
                            }
                            setOnClickListener {
                                safeAction("addToCart") { scope.onAddToCart(quantity) }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun doUpdate() {
        val errorMessage = scope.error?.message
        if (errorMessage != lastError) {
            lastError = errorMessage
            errorLabel.text = translate(errorMessage) ?: ""
            errorLabel.visibility = if (errorMessage != null) View.VISIBLE else View.GONE
        }
        priceEditor.visibility = if (scope.priceEditable) View.VISIBLE else View.GONE

        val step = scope.imageProgress
        imageProgressLabel.text = translate(step) ?: ""
        imageProgressLabel.visibility = if (step != null) View.VISIBLE else View.GONE
        changeImageButton.visibility = if (step == null && scope.imageEditable) View.VISIBLE else View.GONE
        // an image replaced here is fetched again: its address stays the same
        val replaced = scope.imageVersion != imageVersion
        imageVersion = scope.imageVersion

        val product = scope.product ?: return
        if (product.price != lastPrice) {
            // a price changed here keeps the product: painted on its own
            lastPrice = product.price
            priceLabel.text = "\$${ViewUtils.formatPrice(product.price)}"
        }
        if (replaced) {
            ViewUtils.loadImageAsync(imageView, ViewUtils.productImageUrl(product.id) + "?v=$imageVersion")
        }
        if (product.id == lastProductId) return
        lastProductId = product.id

        nameLabel.text = product.name ?: ""
        descriptionLabel.text = ViewUtils.stripHtml(product.description)
        ViewUtils.loadImageAsync(imageView, ViewUtils.productImageUrl(product.id))

        // Reset quantity and the price being typed
        quantity = 1
        quantityLabel.text = "1"
        newPriceField.setText("")
    }
}
