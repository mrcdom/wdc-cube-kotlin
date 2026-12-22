package br.com.wdc.store.nativeui.ios.views

import br.com.wdc.store.i18n.*
import br.com.wdc.store.design.StoreTokens.FontSize
import br.com.wdc.store.design.StoreTokens.Radius
import br.com.wdc.store.design.StoreTokens.Spacing
import br.com.wdc.store.nativeui.ios.theme.pt
import br.com.wdc.store.nativeui.ios.toolkit.AbstractViewIos
import br.com.wdc.store.nativeui.ios.toolkit.UIKitDom
import br.com.wdc.store.nativeui.ios.theme.StoreColors
import br.com.wdc.store.nativeui.ios.theme.StoreIcons
import br.com.wdc.store.nativeui.ios.theme.UIK
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.nativeui.ios.IosNativeStoreApplication
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.useContents
import platform.UIKit.*
import platform.CoreGraphics.CGRectMake
import platform.objc.sel_registerName
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNotification
import platform.UIKit.UIDeviceOrientationDidChangeNotification
import platform.UIKit.UIDevice

private const val WIDE_BREAKPOINT = 700.0
private const val MAX_CONTENT_WIDTH = 1200.0
private const val MAX_DETAIL_WIDTH = 560.0

/**
 * Home view — responsive layout:
 * - Compact (<700pt): 2-row header + tabs + single panel
 * - Wide (>=700pt): 1-row header + side-by-side panels
 */
@OptIn(ExperimentalForeignApi::class)
class HomeViewIos(app: IosNativeStoreApplication, scope: HomeScope) : AbstractViewIos<HomeScope>("home-view", app, scope) {

    // Compact header UI
    private lateinit var compactHeaderContent: UIView
    private lateinit var nicknameLabel: UILabel
    private lateinit var cartBadgeLabel: UILabel
    private lateinit var cartButton: UIButton
    private lateinit var exitButton: UIButton

    // Wide header UI
    private lateinit var wideHeaderContent: UIView
    private lateinit var wideNicknameLabel: UILabel
    private lateinit var wideCartButton: UIButton
    private lateinit var wideCartBadgeLabel: UILabel
    private lateinit var wideExitButton: UIButton

    // Tabs (compact only)
    private lateinit var tabsContainer: UIView
    private lateinit var productsTab: UIButton
    private lateinit var purchasesTab: UIButton

    // Content areas
    private lateinit var headerBar: UIView
    private lateinit var compactPanelsContainer: UIView
    private lateinit var widePanelsContainer: UIView
    private lateinit var wideProductsPanel: UIView
    private lateinit var widePurchasesPanel: UIView
    private lateinit var detailContainer: UIView
    private lateinit var errorLabel: UILabel

    private lateinit var detailSlot: ViewSlot
    private var mountedProductsPanel: AbstractViewIos<*>? = null
    private var mountedPurchasesPanel: AbstractViewIos<*>? = null
    private var selectedTab = 0
    private var lastTab = -1
    private var lastNick: String? = null
    private var lastCartCount = -1
    private var isWide = false
    private var orientationObserver: Any? = null
    private lateinit var headerHeightConstraint: NSLayoutConstraint
    private val actions = HomeActions(this).also { retainForGC(it) }

    override fun createView(): UIView = UIKitDom.build {
        val root = parent()
        root.backgroundColor = StoreColors.Background

        // === HEADER BAR ===
        headerBar = view(configure = {
            backgroundColor = StoreColors.Primary
            headerHeightConstraint = heightAnchor.constraintEqualToConstant(88.0)
            NSLayoutConstraint.activateConstraints(listOf(
                topAnchor.constraintEqualToAnchor(root.topAnchor),
                leadingAnchor.constraintEqualToAnchor(root.leadingAnchor),
                trailingAnchor.constraintEqualToAnchor(root.trailingAnchor),
                headerHeightConstraint
            ))
        }) {
            // --- COMPACT header (2 rows) ---
            compactHeaderContent = view(configure = {
                NSLayoutConstraint.activateConstraints(listOf(
                    topAnchor.constraintEqualToAnchor(parent().topAnchor),
                    leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor),
                    trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor)
                ))
            }) {
                val topRow = view(configure = {
                    NSLayoutConstraint.activateConstraints(listOf(
                        topAnchor.constraintEqualToAnchor(parent().topAnchor, Spacing.Sm.pt),
                        leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor, Spacing.Md.pt),
                        trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor, -Spacing.Md.pt),
                        heightAnchor.constraintEqualToConstant(32.0)
                    ))
                }) {
                    val logoAvatar = view(configure = {
                        backgroundColor = StoreColors.WhiteOverlay20
                        layer.cornerRadius = Radius.Sm.pt
                        NSLayoutConstraint.activateConstraints(listOf(
                            leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor),
                            centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor),
                            widthAnchor.constraintEqualToConstant(32.0),
                            heightAnchor.constraintEqualToConstant(32.0)
                        ))
                    }) {
                        val logoIv = imageView {
                            image = StoreIcons.localMall(20.0, UIColor.whiteColor)
                            contentMode = UIK.ContentModeScaleAspectFit
                        }
                        center(logoIv)
                        size(logoIv, width = 20.0, height = 20.0)
                    }
                    val compactBrandLabel = label {
                        text = messages.commonAppName()
                        font = UIFont.boldSystemFontOfSize(FontSize.Title.pt)
                        textColor = UIColor.whiteColor
                        NSLayoutConstraint.activateConstraints(listOf(
                            leadingAnchor.constraintEqualToAnchor(logoAvatar.trailingAnchor, Spacing.Sm.pt),
                            centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor)
                        ))
                    }
                    val compactPlatformLabel = label {
                        text = "native"
                        font = UIFont.systemFontOfSize(9.0)
                        textColor = UIColor.whiteColor
                        alpha = 0.45
                        NSLayoutConstraint.activateConstraints(listOf(
                            trailingAnchor.constraintEqualToAnchor(compactBrandLabel.trailingAnchor),
                            topAnchor.constraintEqualToAnchor(compactBrandLabel.bottomAnchor, -2.0)
                        ))
                    }
                    // Logout icon (subtle, near brand)
                    exitButton = button("") {
                        backgroundColor = StoreColors.WhiteOverlay10
                        layer.cornerRadius = 14.0
                        setImage(StoreIcons.logout(16.0, UIColor.whiteColor), forState = UIControlStateNormal)
                        alpha = 0.7
                        accessibilityLabel = messages.homeSignOut()
                        addTarget(actions, action = sel_registerName("onExitTapped"), forControlEvents = UIControlEventTouchUpInside)
                        NSLayoutConstraint.activateConstraints(listOf(
                            leadingAnchor.constraintEqualToAnchor(compactBrandLabel.trailingAnchor, Spacing.Lg.pt),
                            centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor),
                            widthAnchor.constraintEqualToConstant(28.0),
                            heightAnchor.constraintEqualToConstant(28.0)
                        ))
                    }
                }
                val bottomRow = view(configure = {
                    NSLayoutConstraint.activateConstraints(listOf(
                        topAnchor.constraintEqualToAnchor(topRow.bottomAnchor, Spacing.Sm.pt),
                        leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor, Spacing.Md.pt),
                        trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor, -Spacing.Md.pt),
                        heightAnchor.constraintEqualToConstant(32.0),
                        bottomAnchor.constraintEqualToAnchor(parent().bottomAnchor, -Spacing.Sm.pt)
                    ))
                }) {
                    nicknameLabel = label {
                        font = UIFont.systemFontOfSize(FontSize.Body.pt)
                        textColor = StoreColors.WhiteOverlay85
                        NSLayoutConstraint.activateConstraints(listOf(
                            leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor),
                            centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor)
                        ))
                    }
                    cartButton = button(messages.homeCart()) {
                        setTitleColor(UIColor.whiteColor, forState = UIControlStateNormal)
                        titleLabel?.font = UIFont.systemFontOfSize(13.0)
                        backgroundColor = StoreColors.WhiteOverlay20
                        layer.cornerRadius = 10.0
                        contentEdgeInsets = UIEdgeInsetsMake(Spacing.Xs.pt, Spacing.Md.pt, Spacing.Xs.pt, Spacing.Md.pt)
                        setImage(StoreIcons.shoppingCart(16.0, UIColor.whiteColor), forState = UIControlStateNormal)
                        imageEdgeInsets = UIEdgeInsetsMake(0.0, -Spacing.Xs.pt, 0.0, Spacing.Xs.pt)
                        addTarget(actions, action = sel_registerName("onCartTapped"), forControlEvents = UIControlEventTouchUpInside)
                        NSLayoutConstraint.activateConstraints(listOf(
                            trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor),
                            centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor),
                            heightAnchor.constraintEqualToConstant(30.0)
                        ))
                    }
                    cartBadgeLabel = label {
                        font = UIFont.boldSystemFontOfSize(11.0)
                        textColor = UIColor.whiteColor
                        backgroundColor = StoreColors.Error
                        textAlignment = UIK.TextAlignCenter
                        layer.cornerRadius = 9.0
                        clipsToBounds = true
                        hidden = true
                        NSLayoutConstraint.activateConstraints(listOf(
                            topAnchor.constraintEqualToAnchor(cartButton.topAnchor, -4.0),
                            trailingAnchor.constraintEqualToAnchor(cartButton.trailingAnchor, 4.0),
                            widthAnchor.constraintEqualToConstant(18.0),
                            heightAnchor.constraintEqualToConstant(18.0)
                        ))
                    }
                }
            }

            // --- WIDE header (single row) ---
            wideHeaderContent = view(configure = {
                hidden = true
                NSLayoutConstraint.activateConstraints(listOf(
                    topAnchor.constraintEqualToAnchor(parent().topAnchor),
                    leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor),
                    trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor),
                    heightAnchor.constraintEqualToConstant(56.0)
                ))
            }) {
                val wideLogo = view(configure = {
                    backgroundColor = StoreColors.WhiteOverlay20
                    layer.cornerRadius = 10.0
                    NSLayoutConstraint.activateConstraints(listOf(
                        leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor, Spacing.Xl.pt),
                        centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor),
                        widthAnchor.constraintEqualToConstant(36.0),
                        heightAnchor.constraintEqualToConstant(36.0)
                    ))
                }) {
                    val logoIv = imageView {
                        image = StoreIcons.localMall(22.0, UIColor.whiteColor)
                        contentMode = UIK.ContentModeScaleAspectFit
                    }
                    center(logoIv)
                    size(logoIv, width = 22.0, height = 22.0)
                }
                val wideBrandLabel = label {
                    text = messages.commonAppName()
                    font = UIFont.boldSystemFontOfSize(18.0)
                    textColor = UIColor.whiteColor
                    NSLayoutConstraint.activateConstraints(listOf(
                        leadingAnchor.constraintEqualToAnchor(wideLogo.trailingAnchor, Spacing.Md.pt),
                        centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor)
                    ))
                }
                val widePlatformLabel = label {
                    text = "native"
                    font = UIFont.systemFontOfSize(9.0)
                    textColor = UIColor.whiteColor
                    alpha = 0.45
                    NSLayoutConstraint.activateConstraints(listOf(
                        trailingAnchor.constraintEqualToAnchor(wideBrandLabel.trailingAnchor),
                        topAnchor.constraintEqualToAnchor(wideBrandLabel.bottomAnchor, -2.0)
                    ))
                }

                // Logout icon (subtle, after brand)
                wideExitButton = button("") {
                    backgroundColor = StoreColors.WhiteOverlay10
                    layer.cornerRadius = 16.0
                    setImage(StoreIcons.logout(18.0, UIColor.whiteColor), forState = UIControlStateNormal)
                    alpha = 0.7
                    accessibilityLabel = messages.homeSignOut()
                    addTarget(actions, action = sel_registerName("onExitTapped"), forControlEvents = UIControlEventTouchUpInside)
                    NSLayoutConstraint.activateConstraints(listOf(
                        leadingAnchor.constraintEqualToAnchor(wideBrandLabel.trailingAnchor, Spacing.Lg.pt),
                        centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor),
                        widthAnchor.constraintEqualToConstant(32.0),
                        heightAnchor.constraintEqualToConstant(32.0)
                    ))
                }

                wideCartButton = button(messages.homeCart()) {
                    setTitleColor(UIColor.whiteColor, forState = UIControlStateNormal)
                    titleLabel?.font = UIFont.systemFontOfSize(FontSize.Body.pt)
                    backgroundColor = StoreColors.WhiteOverlay20
                    layer.cornerRadius = Radius.Md.pt
                    contentEdgeInsets = UIEdgeInsetsMake(6.0, 14.0, 6.0, 14.0)
                    setImage(StoreIcons.shoppingCart(18.0, UIColor.whiteColor), forState = UIControlStateNormal)
                    imageEdgeInsets = UIEdgeInsetsMake(0.0, -Spacing.Xs.pt, 0.0, Spacing.Xs.pt)
                    addTarget(actions, action = sel_registerName("onCartTapped"), forControlEvents = UIControlEventTouchUpInside)
                    NSLayoutConstraint.activateConstraints(listOf(
                        trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor, -Spacing.Xl.pt),
                        centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor)
                    ))
                }
                wideCartBadgeLabel = label {
                    font = UIFont.boldSystemFontOfSize(11.0)
                    textColor = UIColor.whiteColor
                    backgroundColor = StoreColors.Error
                    textAlignment = UIK.TextAlignCenter
                    layer.cornerRadius = 9.0
                    clipsToBounds = true
                    hidden = true
                    NSLayoutConstraint.activateConstraints(listOf(
                        topAnchor.constraintEqualToAnchor(wideCartButton.topAnchor, -4.0),
                        trailingAnchor.constraintEqualToAnchor(wideCartButton.trailingAnchor, 4.0),
                        widthAnchor.constraintEqualToConstant(18.0),
                        heightAnchor.constraintEqualToConstant(18.0)
                    ))
                }

                val greetingPill = view(configure = {
                    backgroundColor = StoreColors.WhiteOverlay15
                    layer.cornerRadius = Radius.Xl.pt
                    NSLayoutConstraint.activateConstraints(listOf(
                        trailingAnchor.constraintEqualToAnchor(wideCartButton.leadingAnchor, -Spacing.Lg.pt),
                        centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor)
                    ))
                }) {
                    wideNicknameLabel = label {
                        font = UIFont.systemFontOfSize(FontSize.Body.pt)
                        textColor = UIColor.whiteColor
                        NSLayoutConstraint.activateConstraints(listOf(
                            topAnchor.constraintEqualToAnchor(parent().topAnchor, Spacing.Sm.pt),
                            bottomAnchor.constraintEqualToAnchor(parent().bottomAnchor, -Spacing.Sm.pt),
                            leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor, Spacing.Lg.pt),
                            trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor, -Spacing.Lg.pt)
                        ))
                    }
                }
            }
        }

        // === COMPACT: Tabs row ===
        tabsContainer = view(configure = {
            backgroundColor = StoreColors.Background
            NSLayoutConstraint.activateConstraints(listOf(
                topAnchor.constraintEqualToAnchor(headerBar.bottomAnchor),
                leadingAnchor.constraintEqualToAnchor(root.leadingAnchor),
                trailingAnchor.constraintEqualToAnchor(root.trailingAnchor),
                heightAnchor.constraintEqualToConstant(48.0)
            ))
        }) {
            productsTab = button(messages.homeTabProducts().uppercase()) {
                setTitleColor(StoreColors.Primary, forState = UIControlStateNormal)
                titleLabel?.font = UIFont.boldSystemFontOfSize(FontSize.Body.pt)
                setImage(StoreIcons.shoppingBag(22.0, StoreColors.Primary), forState = UIControlStateNormal)
                imageEdgeInsets = UIEdgeInsetsMake(0.0, -6.0, 0.0, 6.0)
                addTarget(actions, action = sel_registerName("onProductsTab"), forControlEvents = UIControlEventTouchUpInside)
                NSLayoutConstraint.activateConstraints(listOf(
                    leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor, Spacing.Lg.pt),
                    centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor)
                ))
            }
            purchasesTab = button(messages.homeTabPurchases().uppercase()) {
                setTitleColor(StoreColors.OnSurfaceVariant, forState = UIControlStateNormal)
                titleLabel?.font = UIFont.systemFontOfSize(FontSize.Body.pt)
                setImage(StoreIcons.inventory(22.0, StoreColors.OnSurfaceVariant), forState = UIControlStateNormal)
                imageEdgeInsets = UIEdgeInsetsMake(0.0, -6.0, 0.0, 6.0)
                addTarget(actions, action = sel_registerName("onPurchasesTab"), forControlEvents = UIControlEventTouchUpInside)
                NSLayoutConstraint.activateConstraints(listOf(
                    leadingAnchor.constraintEqualToAnchor(productsTab.trailingAnchor, Spacing.Xl.pt),
                    centerYAnchor.constraintEqualToAnchor(parent().centerYAnchor)
                ))
            }
            view(configure = {
                backgroundColor = StoreColors.SurfaceVariant
                NSLayoutConstraint.activateConstraints(listOf(
                    leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor),
                    trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor),
                    bottomAnchor.constraintEqualToAnchor(parent().bottomAnchor),
                    heightAnchor.constraintEqualToConstant(1.0)
                ))
            })
        }

        // === COMPACT: Single panel container (tabbed) ===
        compactPanelsContainer = view(configure = {
            backgroundColor = StoreColors.Background
            NSLayoutConstraint.activateConstraints(listOf(
                topAnchor.constraintEqualToAnchor(tabsContainer.bottomAnchor),
                leadingAnchor.constraintEqualToAnchor(root.leadingAnchor),
                trailingAnchor.constraintEqualToAnchor(root.trailingAnchor),
                bottomAnchor.constraintEqualToAnchor(root.bottomAnchor)
            ))
        })

        // === WIDE: Side-by-side panels ===
        widePanelsContainer = view(configure = {
            backgroundColor = StoreColors.Background
            hidden = true
            NSLayoutConstraint.activateConstraints(listOf(
                topAnchor.constraintEqualToAnchor(headerBar.bottomAnchor, Spacing.Lg.pt),
                centerXAnchor.constraintEqualToAnchor(root.centerXAnchor),
                bottomAnchor.constraintEqualToAnchor(root.bottomAnchor, -Spacing.Lg.pt),
                widthAnchor.constraintLessThanOrEqualToConstant(MAX_CONTENT_WIDTH),
                leadingAnchor.constraintGreaterThanOrEqualToAnchor(root.leadingAnchor, Spacing.Lg.pt),
                trailingAnchor.constraintLessThanOrEqualToAnchor(root.trailingAnchor, -Spacing.Lg.pt)
            ))
            // Prefer stretching to fill available width (lower priority than max)
            val fillWidth = widthAnchor.constraintEqualToAnchor(root.widthAnchor, constant = -32.0)
            fillWidth.priority = 750.0f
            fillWidth.active = true
        }) {
            wideProductsPanel = view(configure = {
                backgroundColor = UIColor.whiteColor
                layer.cornerRadius = Radius.Sm.pt
                clipsToBounds = true
                NSLayoutConstraint.activateConstraints(listOf(
                    topAnchor.constraintEqualToAnchor(parent().topAnchor),
                    leadingAnchor.constraintEqualToAnchor(parent().leadingAnchor),
                    bottomAnchor.constraintEqualToAnchor(parent().bottomAnchor),
                    widthAnchor.constraintEqualToAnchor(parent().widthAnchor, 0.6, -8.0)
                ))
            })
            widePurchasesPanel = view(configure = {
                backgroundColor = UIColor.whiteColor
                layer.cornerRadius = Radius.Sm.pt
                clipsToBounds = true
                NSLayoutConstraint.activateConstraints(listOf(
                    topAnchor.constraintEqualToAnchor(parent().topAnchor),
                    trailingAnchor.constraintEqualToAnchor(parent().trailingAnchor),
                    bottomAnchor.constraintEqualToAnchor(parent().bottomAnchor),
                    leadingAnchor.constraintEqualToAnchor(wideProductsPanel.trailingAnchor, Spacing.Lg.pt)
                ))
            })
        }

        // === Detail container (overlay) ===
        detailContainer = view(configure = {
            backgroundColor = StoreColors.Background
            hidden = true
            NSLayoutConstraint.activateConstraints(listOf(
                topAnchor.constraintEqualToAnchor(headerBar.bottomAnchor),
                centerXAnchor.constraintEqualToAnchor(root.centerXAnchor),
                bottomAnchor.constraintEqualToAnchor(root.bottomAnchor),
                widthAnchor.constraintLessThanOrEqualToConstant(MAX_DETAIL_WIDTH),
                leadingAnchor.constraintGreaterThanOrEqualToAnchor(root.leadingAnchor),
                trailingAnchor.constraintLessThanOrEqualToAnchor(root.trailingAnchor)
            ))
            // Prefer stretching to fill available width (lower priority than max)
            val fillWidth = widthAnchor.constraintEqualToAnchor(root.widthAnchor)
            fillWidth.priority = 750.0f
            fillWidth.active = true
        })

        // Error label
        errorLabel = label {
            textColor = StoreColors.Error
            font = UIFont.systemFontOfSize(FontSize.Body.pt)
            numberOfLines = 0
            textAlignment = UIK.TextAlignCenter
            hidden = true
            NSLayoutConstraint.activateConstraints(listOf(
                topAnchor.constraintEqualToAnchor(headerBar.bottomAnchor, Spacing.Sm.pt),
                leadingAnchor.constraintEqualToAnchor(root.leadingAnchor, Spacing.Lg.pt),
                trailingAnchor.constraintEqualToAnchor(root.trailingAnchor, -Spacing.Lg.pt)
            ))
        }

        detailSlot = newViewSlot(detailContainer)

        // Observe orientation/size changes to re-detect layout
        UIDevice.currentDevice.beginGeneratingDeviceOrientationNotifications()
        orientationObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = UIDeviceOrientationDidChangeNotification,
            `object` = null,
            queue = null
        ) { _ ->
            dispatch_async(dispatch_get_main_queue()) {
                this@HomeViewIos.detectLayout()
            }
        }
    }

    override fun onRelease() {
        orientationObserver?.let {
            NSNotificationCenter.defaultCenter.removeObserver(it)
        }
        orientationObserver = null
    }

    // --- Responsive layout ---

    private var layoutCheckScheduled = false

    private fun detectLayout() {
        val width = rootView.bounds.useContents { size.width }
        if (width == 0.0) {
            // View not yet in hierarchy; re-check after layout pass
            if (!layoutCheckScheduled) {
                layoutCheckScheduled = true
                dispatch_async(dispatch_get_main_queue()) {
                    layoutCheckScheduled = false
                    detectLayout()
                }
            }
            return
        }
        val shouldBeWide = width >= WIDE_BREAKPOINT
        if (shouldBeWide != isWide) {
            isWide = shouldBeWide
            applyLayout()
        }
        // After any orientation/size change, let panels relayout
        rootView.setNeedsLayout()
    }

    private fun applyLayout() {
        val hasDetail = !detailContainer.hidden
        if (isWide) {
            headerHeightConstraint.constant = 56.0
            compactHeaderContent.hidden = true
            wideHeaderContent.hidden = false
            tabsContainer.hidden = true
            compactPanelsContainer.hidden = true
            widePanelsContainer.hidden = hasDetail
            remountPanelsForWide()
        } else {
            headerHeightConstraint.constant = 88.0
            compactHeaderContent.hidden = false
            wideHeaderContent.hidden = true
            tabsContainer.hidden = hasDetail
            compactPanelsContainer.hidden = hasDetail
            widePanelsContainer.hidden = true
            remountPanelsForCompact()
        }
    }

    private fun remountPanelsForWide() {
        val prodView = (mountedProductsPanel as? AbstractViewIos<*>)?.rootView ?: return
        val purchView = (mountedPurchasesPanel as? AbstractViewIos<*>)?.rootView ?: return

        prodView.removeFromSuperview()
        purchView.removeFromSuperview()
        prodView.hidden = false
        purchView.hidden = false

        wideProductsPanel.addSubview(prodView)
        NSLayoutConstraint.activateConstraints(listOf(
            prodView.topAnchor.constraintEqualToAnchor(wideProductsPanel.topAnchor),
            prodView.leadingAnchor.constraintEqualToAnchor(wideProductsPanel.leadingAnchor),
            prodView.trailingAnchor.constraintEqualToAnchor(wideProductsPanel.trailingAnchor),
            prodView.bottomAnchor.constraintEqualToAnchor(wideProductsPanel.bottomAnchor)
        ))

        widePurchasesPanel.addSubview(purchView)
        NSLayoutConstraint.activateConstraints(listOf(
            purchView.topAnchor.constraintEqualToAnchor(widePurchasesPanel.topAnchor),
            purchView.leadingAnchor.constraintEqualToAnchor(widePurchasesPanel.leadingAnchor),
            purchView.trailingAnchor.constraintEqualToAnchor(widePurchasesPanel.trailingAnchor),
            purchView.bottomAnchor.constraintEqualToAnchor(widePurchasesPanel.bottomAnchor)
        ))
    }

    private fun remountPanelsForCompact() {
        val prodView = (mountedProductsPanel as? AbstractViewIos<*>)?.rootView ?: return
        val purchView = (mountedPurchasesPanel as? AbstractViewIos<*>)?.rootView ?: return

        prodView.removeFromSuperview()
        purchView.removeFromSuperview()

        compactPanelsContainer.addSubview(prodView)
        NSLayoutConstraint.activateConstraints(listOf(
            prodView.topAnchor.constraintEqualToAnchor(compactPanelsContainer.topAnchor),
            prodView.leadingAnchor.constraintEqualToAnchor(compactPanelsContainer.leadingAnchor),
            prodView.trailingAnchor.constraintEqualToAnchor(compactPanelsContainer.trailingAnchor),
            prodView.bottomAnchor.constraintEqualToAnchor(compactPanelsContainer.bottomAnchor)
        ))

        compactPanelsContainer.addSubview(purchView)
        NSLayoutConstraint.activateConstraints(listOf(
            purchView.topAnchor.constraintEqualToAnchor(compactPanelsContainer.topAnchor),
            purchView.leadingAnchor.constraintEqualToAnchor(compactPanelsContainer.leadingAnchor),
            purchView.trailingAnchor.constraintEqualToAnchor(compactPanelsContainer.trailingAnchor),
            purchView.bottomAnchor.constraintEqualToAnchor(compactPanelsContainer.bottomAnchor)
        ))

        prodView.hidden = (selectedTab != 0)
        purchView.hidden = (selectedTab != 1)
    }

    private fun mountPanel(panel: AbstractViewIos<*>, isProducts: Boolean): UIView {
        val childView = (panel as AbstractViewIos<*>).rootView
        childView.translatesAutoresizingMaskIntoConstraints = false

        val container = if (isWide) {
            if (isProducts) wideProductsPanel else widePurchasesPanel
        } else {
            compactPanelsContainer
        }

        container.addSubview(childView)
        NSLayoutConstraint.activateConstraints(listOf(
            childView.topAnchor.constraintEqualToAnchor(container.topAnchor),
            childView.leadingAnchor.constraintEqualToAnchor(container.leadingAnchor),
            childView.trailingAnchor.constraintEqualToAnchor(container.trailingAnchor),
            childView.bottomAnchor.constraintEqualToAnchor(container.bottomAnchor)
        ))
        return childView
    }

    override fun doUpdate() {
        detectLayout()


        // Nickname
        val nick = scope.nickName
        if (nick != lastNick) {
            lastNick = nick
            val greeting = if (!nick.isNullOrBlank()) messages.homeGreeting(name = nick) else ""
            nicknameLabel.text = greeting
            wideNicknameLabel.text = greeting
        }

        // Cart badge
        val cartCount = scope.cartItemCount
        if (cartCount != lastCartCount) {
            lastCartCount = cartCount
            val show = cartCount > 0
            val text = cartCount.toString()
            cartBadgeLabel.text = text
            cartBadgeLabel.hidden = !show
            wideCartBadgeLabel.text = text
            wideCartBadgeLabel.hidden = !show
        }

        // Mount panels
        val productsPanel = scope.productsPanel?.let(::viewOf)
        val purchasesPanel = scope.purchasesPanel?.let(::viewOf)

        if (productsPanel != null && mountedProductsPanel !== productsPanel) {
            mountedProductsPanel = productsPanel
            val view = mountPanel(productsPanel, isProducts = true)
            if (!isWide) view.hidden = (selectedTab != 0)
        }
        if (purchasesPanel != null && mountedPurchasesPanel !== purchasesPanel) {
            mountedPurchasesPanel = purchasesPanel
            val view = mountPanel(purchasesPanel, isProducts = false)
            if (!isWide) view.hidden = (selectedTab != 1)
        }

        // Tab visibility (compact only)
        if (!isWide && selectedTab != lastTab) {
            lastTab = selectedTab
            (mountedProductsPanel as? AbstractViewIos<*>)?.rootView?.hidden = (selectedTab != 0)
            (mountedPurchasesPanel as? AbstractViewIos<*>)?.rootView?.hidden = (selectedTab != 1)
            updateTabAppearance()
        }

        // Detail overlay
        val newContentView = scope.content?.let(::viewOf)
        detailSlot.sync(newContentView)
        val hasDetail = (newContentView != null)
        detailContainer.hidden = !hasDetail

        // When detail is showing, hide the panels underneath
        if (hasDetail) {
            widePanelsContainer.hidden = true
            compactPanelsContainer.hidden = true
            tabsContainer.hidden = true
        } else {
            // Restore panels visibility based on current layout
            if (isWide) {
                widePanelsContainer.hidden = false
                compactPanelsContainer.hidden = true
                tabsContainer.hidden = true
            } else {
                widePanelsContainer.hidden = true
                compactPanelsContainer.hidden = false
                tabsContainer.hidden = false
            }
        }

        // Error
        val errorMessage = scope.error?.message
        if (errorMessage != null) {
            errorLabel.text = textOf(errorMessage)
            errorLabel.hidden = false
        } else {
            errorLabel.hidden = true
        }
    }

    private fun updateTabAppearance() {
        val prodColor = if (selectedTab == 0) StoreColors.Primary else StoreColors.OnSurfaceVariant
        productsTab.setTitleColor(prodColor, forState = UIControlStateNormal)
        productsTab.titleLabel?.font = if (selectedTab == 0) UIFont.boldSystemFontOfSize(FontSize.Body.pt) else UIFont.systemFontOfSize(FontSize.Body.pt)
        productsTab.setImage(StoreIcons.shoppingBag(22.0, prodColor), forState = UIControlStateNormal)

        val purchColor = if (selectedTab == 1) StoreColors.Primary else StoreColors.OnSurfaceVariant
        purchasesTab.setTitleColor(purchColor, forState = UIControlStateNormal)
        purchasesTab.titleLabel?.font = if (selectedTab == 1) UIFont.boldSystemFontOfSize(FontSize.Body.pt) else UIFont.systemFontOfSize(FontSize.Body.pt)
        purchasesTab.setImage(StoreIcons.inventory(22.0, purchColor), forState = UIControlStateNormal)
    }

    internal fun switchToProducts() {
        if (selectedTab != 0) {
            selectedTab = 0
            lastTab = 0
            (mountedProductsPanel as? AbstractViewIos<*>)?.rootView?.hidden = false
            (mountedPurchasesPanel as? AbstractViewIos<*>)?.rootView?.hidden = true
            updateTabAppearance()
        }
    }

    internal fun switchToPurchases() {
        if (selectedTab != 1) {
            selectedTab = 1
            lastTab = 1
            (mountedProductsPanel as? AbstractViewIos<*>)?.rootView?.hidden = true
            (mountedPurchasesPanel as? AbstractViewIos<*>)?.rootView?.hidden = false
            updateTabAppearance()
        }
    }

    internal fun openCart() {
        safeAction("openCart") { scope.onOpenCart() }
    }

    internal fun exit() {
        safeAction("exit") { scope.onExit() }
    }
}

@OptIn(ExperimentalForeignApi::class)
private class HomeActions(private val view: HomeViewIos) : NSObject() {

    @ObjCAction
    fun onProductsTab() {
        view.switchToProducts()
    }

    @ObjCAction
    fun onPurchasesTab() {
        view.switchToPurchases()
    }

    @ObjCAction
    fun onCartTapped() {
        view.openCart()
    }

    @ObjCAction
    fun onExitTapped() {
        view.exit()
    }
}
