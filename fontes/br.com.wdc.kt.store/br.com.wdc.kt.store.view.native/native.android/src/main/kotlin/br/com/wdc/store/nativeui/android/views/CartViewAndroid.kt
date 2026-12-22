package br.com.wdc.store.nativeui.android.views

import br.com.wdc.store.i18n.cartBuy
import br.com.wdc.store.i18n.cartEmpty
import br.com.wdc.store.i18n.cartEmptyHint
import br.com.wdc.store.i18n.cartTitle
import br.com.wdc.store.i18n.commonContinueShopping
import br.com.wdc.store.i18n.commonTotal
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.design.StoreTokens
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import br.com.wdc.store.nativeui.android.theme.*
import br.com.wdc.store.nativeui.android.toolkit.AbstractViewAndroid
import br.com.wdc.store.nativeui.android.toolkit.AndroidDom
import br.com.wdc.store.nativeui.android.toolkit.ViewUtils
import br.com.wdc.store.nativeui.android.AndroidNativeStoreApplication
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartItemScope

class CartViewAndroid(app: AndroidNativeStoreApplication, scope: CartScope) : AbstractViewAndroid<CartScope>("cart-view", app, scope) {

    private lateinit var scrollView: ScrollView
    private lateinit var stackView: LinearLayout
    private lateinit var emptyContainer: LinearLayout
    private lateinit var totalLabel: TextView
    private lateinit var footerContainer: LinearLayout
    private lateinit var errorLabel: TextView
    private lateinit var backButtonEmpty: Button

    /** The row views on screen, in order; each one is the catalog's view of a [CartItemScope]. */
    private var rowViews: List<AbstractViewAndroid<*>> = emptyList()

    private var lastRows: List<CartItemScope>? = null
    private var lastTotal: Double = -1.0
    private var lastError: Message? = null

    override fun createView(): View {
        val ctx = RootViewAndroid.appContext
        val density = ctx.resources.displayMetrics.density

        return AndroidDom.build(ctx) {
            val root = parent()
            root.setBackgroundColor(StoreColors.Background)

            vStack {
                // Title
                textView {
                    text = messages.cartTitle()
                    textSize = StoreTokens.FontSize.Headline.toFloat()
                    setTextColor(StoreColors.OnSurface)
                    setPadding((Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingMd * density).toInt())
                }

                // Separator
                frame(configure = {
                    setBackgroundColor(StoreColors.SurfaceVariant)
                    (layoutParams as LinearLayout.LayoutParams).apply {
                        height = 1
                        marginStart = (Dimens.spacingLg * density).toInt()
                        marginEnd = (Dimens.spacingLg * density).toInt()
                    }
                })

                // Error label
                errorLabel = textView {
                    setTextColor(StoreColors.Error)
                    textSize = StoreTokens.FontSize.Body.toFloat()
                    gravity = Gravity.CENTER
                    visibility = View.GONE
                    setPadding((Dimens.spacingLg * density).toInt(), (Dimens.spacingSm * density).toInt(), (Dimens.spacingLg * density).toInt(), 0)
                }

                // Scroll area (items + footer)
                scrollView = scrollView(configure = {
                    (layoutParams as LinearLayout.LayoutParams).apply {
                        width = ViewGroup.LayoutParams.MATCH_PARENT
                        height = 0
                        weight = 1f
                    }
                }) {
                    vStack {
                        // Items stack
                        stackView = vStack(spacing = (10 * density).toInt(), configure = {
                            setPadding((Dimens.spacingLg * density).toInt(), (Dimens.spacingSm * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingSm * density).toInt())
                        }) {}

                        // Footer: separator + total + buttons
                        footerContainer = vStack(configure = {
                            setPadding((Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingLg * density).toInt(), (Dimens.spacingSm * density).toInt())
                        }) {
                            // Separator
                            frame(configure = {
                                setBackgroundColor(StoreColors.SurfaceVariant)
                                (layoutParams as LinearLayout.LayoutParams).height = 1
                            })

                            // Total row
                            hStack(configure = {
                                gravity = Gravity.CENTER_VERTICAL
                                (layoutParams as LinearLayout.LayoutParams).topMargin = (Dimens.spacingLg * density).toInt()
                            }) {
                                textView {
                                    text = messages.commonTotal()
                                    textSize = StoreTokens.FontSize.BodyLarge.toFloat()
                                    setTextColor(StoreColors.OnSurfaceVariant)
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = ViewGroup.LayoutParams.WRAP_CONTENT
                                        marginEnd = (Dimens.spacingMd * density).toInt()
                                    }
                                }
                                flexSpacer()
                                frame(configure = {
                                    background = StoreStyles.roundedBackground(StoreColors.PriceBackground, 10 * density)
                                    setPadding((Dimens.spacingMd * density).toInt(), (Dimens.spacingSm * density).toInt(), (Dimens.spacingMd * density).toInt(), (Dimens.spacingSm * density).toInt())
                                    (layoutParams as LinearLayout.LayoutParams).width = ViewGroup.LayoutParams.WRAP_CONTENT
                                }) {
                                    totalLabel = textView {
                                        textSize = 18f
                                        setTypeface(null, Typeface.BOLD)
                                        setTextColor(StoreColors.PriceColor)
                                        (layoutParams as FrameLayout.LayoutParams).width = ViewGroup.LayoutParams.WRAP_CONTENT
                                    }
                                }
                            }

                            // Buttons row
                            hStack(configure = {
                                gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                                (layoutParams as LinearLayout.LayoutParams).apply {
                                    topMargin = (Dimens.spacingLg * density).toInt()
                                    height = (48 * density).toInt()
                                }
                            }) {
                                // Continue shopping
                                button(messages.commonContinueShopping()) {
                                    textSize = StoreTokens.FontSize.Body.toFloat()
                                    setTextColor(StoreColors.Primary)
                                    background = StoreStyles.borderPill(StoreColors.Primary, Dimens.radiusMd * density)
                                    val padH = (20 * density).toInt()
                                    val padV = (Dimens.spacingSm * density).toInt()
                                    setPadding(padH, padV, padH, padV)
                                    setCompoundDrawablesRelativeWithIntrinsicBounds(
                                        StoreIcons.arrowBack(ctx, 16, StoreColors.Primary), null, null, null
                                    )
                                    compoundDrawablePadding = (6 * density).toInt()
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = ViewGroup.LayoutParams.WRAP_CONTENT
                                        height = (48 * density).toInt()
                                        marginEnd = (Dimens.spacingLg * density).toInt()
                                    }
                                    setOnClickListener { safeAction("back") { scope.onOpenProducts() } }
                                }
                                // Buy button
                                button(messages.cartBuy()) {
                                    textSize = StoreTokens.FontSize.BodyLarge.toFloat()
                                    setTypeface(null, Typeface.BOLD)
                                    setTextColor(Color.WHITE)
                                    background = StoreStyles.roundedBackground(StoreColors.PriceColor, Dimens.radiusMd * density)
                                    val padH = (Dimens.spacingXxl * density).toInt()
                                    val padV = (Dimens.spacingSm * density).toInt()
                                    setPadding(padH, padV, padH, padV)
                                    (layoutParams as LinearLayout.LayoutParams).apply {
                                        width = ViewGroup.LayoutParams.WRAP_CONTENT
                                        height = (48 * density).toInt()
                                    }
                                    setOnClickListener { safeAction("buy") { scope.onBuy() } }
                                }
                            }
                        }
                    }
                }

                // Empty state (centered in the remaining space)
                emptyContainer = vStack(configure = {
                    gravity = Gravity.CENTER_HORIZONTAL
                    visibility = View.GONE
                    (layoutParams as LinearLayout.LayoutParams).apply {
                        width = ViewGroup.LayoutParams.MATCH_PARENT
                        height = 0
                        weight = 1f
                    }
                    setPadding(0, (48 * density).toInt(), 0, (Dimens.spacingXl * density).toInt())
                }) {
                    imageView {
                        setImageDrawable(StoreIcons.shoppingCart(ctx, 48, StoreColors.OnSurfaceVariant))
                        (layoutParams as LinearLayout.LayoutParams).apply {
                            width = (48 * density).toInt()
                            height = (48 * density).toInt()
                            gravity = Gravity.CENTER_HORIZONTAL
                        }
                    }
                    textView {
                        text = messages.cartEmpty()
                        textSize = 18f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(StoreColors.OnSurface)
                        gravity = Gravity.CENTER
                        (layoutParams as LinearLayout.LayoutParams).topMargin = (Dimens.spacingLg * density).toInt()
                    }
                    textView {
                        text = messages.cartEmptyHint()
                        textSize = StoreTokens.FontSize.Body.toFloat()
                        setTextColor(StoreColors.OnSurfaceVariant)
                        gravity = Gravity.CENTER
                        (layoutParams as LinearLayout.LayoutParams).topMargin = (Dimens.spacingSm * density).toInt()
                    }
                    backButtonEmpty = button(messages.commonContinueShopping()) {
                        textSize = StoreTokens.FontSize.Body.toFloat()
                        setTextColor(StoreColors.Primary)
                        background = StoreStyles.borderPill(StoreColors.Primary, Dimens.radiusMd * density)
                        val padH = (20 * density).toInt()
                        val padV = (Dimens.spacingSm * density).toInt()
                        setPadding(padH, padV, padH, padV)
                        setCompoundDrawablesRelativeWithIntrinsicBounds(
                            StoreIcons.arrowBack(ctx, 16, StoreColors.Primary), null, null, null
                        )
                        compoundDrawablePadding = (6 * density).toInt()
                        (layoutParams as LinearLayout.LayoutParams).apply {
                            width = ViewGroup.LayoutParams.WRAP_CONTENT
                            height = (48 * density).toInt()
                            topMargin = (Dimens.spacingXxl * density).toInt()
                            gravity = Gravity.CENTER_HORIZONTAL
                        }
                        setOnClickListener { safeAction("back") { scope.onOpenProducts() } }
                    }
                }
            }
        }
    }

    override fun doUpdate() {
        val rows = scope.rows
        // Asked for on every drawing: a row view not asked for is released
        val views = rows.map(::viewOf)

        if (rows !== lastRows) {
            lastRows = rows

            if (rows.isEmpty()) {
                emptyContainer.visibility = View.VISIBLE
                scrollView.visibility = View.GONE
            } else {
                emptyContainer.visibility = View.GONE
                scrollView.visibility = View.VISIBLE
            }
            syncRows(views)
        }

        val total = scope.total
        if (total != lastTotal) {
            lastTotal = total
            totalLabel.text = "\$${ViewUtils.formatPrice(total)}"
        }

        val errorMessage = scope.error?.message
        if (errorMessage != lastError) {
            lastError = errorMessage
            if (errorMessage != null) {
                errorLabel.text = translate(errorMessage)
                errorLabel.visibility = View.VISIBLE
            } else {
                errorLabel.visibility = View.GONE
            }
        }
    }

    /**
     * Hosts the view of each row, in order. A row that stays keeps its view (the application creates one per scope);
     * the views of rows that left are released when this drawing ends (they were not asked for).
     */
    private fun syncRows(next: List<AbstractViewAndroid<*>>) {
        if (next.size == rowViews.size && next.indices.all { next[it] === rowViews[it] }) return
        rowViews = next
        stackView.removeAllViews()
        for (view in next) {
            (view.rootView.parent as? ViewGroup)?.removeView(view.rootView)
            stackView.addView(
                view.rootView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        }
    }
}
