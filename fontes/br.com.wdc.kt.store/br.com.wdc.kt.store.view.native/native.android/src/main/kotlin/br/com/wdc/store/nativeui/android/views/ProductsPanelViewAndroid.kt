package br.com.wdc.store.nativeui.android.views

import br.com.wdc.store.i18n.commonItemCountOne
import br.com.wdc.store.i18n.commonItemCountOther
import br.com.wdc.store.i18n.productsEmpty
import br.com.wdc.store.i18n.productsLoading
import br.com.wdc.store.i18n.productsTitle
import br.com.wdc.store.design.StoreTokens
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import br.com.wdc.store.nativeui.android.toolkit.FlowLayout
import coil.imageLoader
import coil.request.ImageRequest
import br.com.wdc.store.nativeui.android.theme.*
import br.com.wdc.store.nativeui.android.toolkit.AbstractViewAndroid
import br.com.wdc.store.nativeui.android.toolkit.AndroidDom
import br.com.wdc.store.nativeui.android.toolkit.ViewUtils
import br.com.wdc.store.nativeui.android.AndroidNativeStoreApplication
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo

class ProductsPanelViewAndroid(app: AndroidNativeStoreApplication, scope: ProductsPanelScope) : AbstractViewAndroid<ProductsPanelScope>("products-panel-view", app, scope) {

    private lateinit var scrollView: ScrollView
    private lateinit var stackView: FlowLayout
    private lateinit var emptyLabel: TextView
    private lateinit var headerBadge: TextView
    private lateinit var productsSlot: ListSlot<ProductInfo, ProductCardView>

    private var lastProducts: List<ProductInfo>? = null
    private var lastCount: Int = -1

    override fun createView(): View {
        val ctx = RootViewAndroid.appContext
        val density = ctx.resources.displayMetrics.density

        return AndroidDom.build(ctx) {
            val root = parent()
            root.setBackgroundColor(StoreColors.Background)

            vStack {
                // Section header
                hStack(configure = {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((Dimens.spacingLg * density).toInt(), (Dimens.spacingMd * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingXs * density).toInt())
                }) {
                    textView {
                        text = messages.productsTitle()
                        textSize = 17f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(StoreColors.OnSurface)
                        (layoutParams as LinearLayout.LayoutParams).apply {
                            weight = 1f
                            width = 0
                        }
                    }
                    headerBadge = textView {
                        textSize = StoreTokens.FontSize.Caption.toFloat()
                        setTextColor(StoreColors.OnPrimaryContainer)
                        gravity = Gravity.CENTER
                        background = StoreStyles.roundedBackground(StoreColors.SecondaryContainer, Dimens.radiusSm * density)
                        val padH = (Dimens.spacingLg * density).toInt()
                        val padV = (6 * density).toInt()
                        setPadding(padH, padV, padH, padV)
                        (layoutParams as LinearLayout.LayoutParams).apply {
                            width = ViewGroup.LayoutParams.WRAP_CONTENT
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                            gravity = Gravity.CENTER_VERTICAL
                        }
                    }
                }

                // Separator
                frame(configure = {
                    setBackgroundColor(StoreColors.SurfaceVariant)
                    (layoutParams as LinearLayout.LayoutParams).apply {
                        height = (1 * density).toInt().coerceAtLeast(1)
                        topMargin = (Dimens.spacingSm * density).toInt()
                        bottomMargin = (Dimens.spacingMd * density).toInt()
                        marginStart = (Dimens.spacingLg * density).toInt()
                        marginEnd = (Dimens.spacingLg * density).toInt()
                    }
                })

                // Scroll + stack for items
                scrollView = scrollView(configure = {
                    (layoutParams as LinearLayout.LayoutParams).apply {
                        width = ViewGroup.LayoutParams.MATCH_PARENT
                        height = 0
                        weight = 1f
                    }
                }) {
                    stackView = flowLayout(
                        minChildWidth = (160 * density).toInt(),
                        horizontalSpacing = (Dimens.spacingMd * density).toInt(),
                        verticalSpacing = (Dimens.spacingMd * density).toInt(),
                        configure = {
                            setPadding((Dimens.spacingMd * density).toInt(), (Dimens.spacingSm * density).toInt(), (Dimens.spacingMd * density).toInt(), (Dimens.spacingSm * density).toInt())
                        }
                    ) {}
                }
            }

            // Empty label (centered)
            emptyLabel = textView {
                text = messages.productsEmpty()
                textSize = StoreTokens.FontSize.BodyLarge.toFloat()
                setTextColor(StoreColors.OnSurfaceVariant)
                gravity = Gravity.CENTER
                visibility = View.GONE
                (layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER
            }

            productsSlot = newListSlot(
                stackView,
                factory = { ProductCardView(app, scope).also { it.initialize() } },
                updater = { view, item -> view.setState(item); view.redraw() }
            )
        }
    }

    override fun doUpdate() {
        val products = scope.products
        if (products === lastProducts) return
        lastProducts = products

        if (products.isNullOrEmpty()) {
            // no list yet: the products are still coming
            emptyLabel.text = if (products == null) messages.productsLoading() else messages.productsEmpty()
            emptyLabel.visibility = View.VISIBLE
            scrollView.visibility = View.GONE
            productsSlot.sync(emptyList())
            if (lastCount != 0) {
                lastCount = 0
                headerBadge.text = messages.commonItemCountOther(0)
            }
        } else {
            emptyLabel.visibility = View.GONE
            scrollView.visibility = View.VISIBLE

            // Prefetch all product images in parallel
            val ctx = RootViewAndroid.appContext
            val loader = ctx.imageLoader
            for (p in products) {
                val url = ViewUtils.productImageUrl(p.id)
                val req = ImageRequest.Builder(ctx).data(url).build()
                loader.enqueue(req)
            }

            productsSlot.sync(products)
            val count = products.size
            if (count != lastCount) {
                lastCount = count
                headerBadge.text = if (count == 1) messages.commonItemCountOne(count) else messages.commonItemCountOther(count)
            }
        }
    }
}

// --- Product Card sub-view ---

private class ProductCardView(app: AndroidNativeStoreApplication, scope: ProductsPanelScope) : AbstractViewAndroid<ProductsPanelScope>("product-card", app, scope) {

    private lateinit var imageView: ImageView
    private lateinit var nameLabel: TextView
    private lateinit var priceLabel: TextView

    var product: ProductInfo? = null
        private set

    private var lastProductId: Long = -1
    private var lastName: String? = null
    private var lastPrice: Double = -1.0

    fun setState(item: ProductInfo) {
        this.product = item
    }

    override fun createView(): View {
        val ctx = RootViewAndroid.appContext
        val density = ctx.resources.displayMetrics.density

        return AndroidDom.build(ctx) {
            val card = parent()
            val cornerPx = Dimens.radiusSm * density
            val normalBg = StoreStyles.roundedBackground(StoreColors.Surface, cornerPx)
            val pressedBg = StoreStyles.roundedBackground(StoreColors.SurfaceVariant, cornerPx)
            val statesBg = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressedBg)
                addState(intArrayOf(), normalBg)
            }
            card.background = statesBg
            card.isClickable = true
            card.isFocusable = true
            card.setOnClickListener {
                val id = product?.id ?: return@setOnClickListener
                safeAction("openProduct") { scope.onOpenProduct(id) }
            }
            (card as FrameLayout).clipChildren = true

            vStack {
                // Image
                imageView = imageView {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(StoreColors.SurfaceVariant)
                    (layoutParams as LinearLayout.LayoutParams).apply {
                        width = ViewGroup.LayoutParams.MATCH_PARENT
                        height = (Dimens.cardImageHeight * density).toInt()
                    }
                }

                // Content
                vStack(spacing = (6 * density).toInt(), configure = {
                    setPadding((Dimens.spacingMd * density).toInt(), (Dimens.spacingMd * density).toInt(), (Dimens.spacingMd * density).toInt(), (Dimens.spacingMd * density).toInt())
                }) {
                    nameLabel = textView {
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(StoreColors.OnSurface)
                        maxLines = 2
                    }

                    // Price badge
                    frame(configure = {
                        background = StoreStyles.roundedBackground(StoreColors.PriceBackground, Dimens.radiusSm * density)
                        (layoutParams as LinearLayout.LayoutParams).apply {
                            width = ViewGroup.LayoutParams.WRAP_CONTENT
                            height = (28 * density).toInt()
                        }
                        setPadding((Dimens.spacingMd * density).toInt(), 0, (Dimens.spacingMd * density).toInt(), 0)
                    }) {
                        priceLabel = textView {
                            textSize = StoreTokens.FontSize.Body.toFloat()
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(StoreColors.PriceColor)
                            (layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER
                        }
                    }
                }
            }
        }
    }

    override fun doUpdate() {
        val p = product ?: return

        if (p.id != lastProductId) {
            lastProductId = p.id
            ViewUtils.loadImageAsync(imageView, ViewUtils.productImageUrl(p.id))
        }
        if (p.name != lastName) {
            lastName = p.name
            nameLabel.text = p.name ?: ""
        }
        if (p.price != lastPrice) {
            lastPrice = p.price
            priceLabel.text = "\$${ViewUtils.formatPrice(p.price)}"
        }
    }
}
