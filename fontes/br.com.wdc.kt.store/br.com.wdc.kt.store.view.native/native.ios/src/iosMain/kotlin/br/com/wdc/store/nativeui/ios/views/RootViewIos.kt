package br.com.wdc.store.nativeui.ios.views

import br.com.wdc.store.design.StoreTokens.FontSize
import br.com.wdc.store.design.StoreTokens.Radius
import br.com.wdc.store.design.StoreTokens.Spacing
import br.com.wdc.store.nativeui.ios.theme.StoreColors
import br.com.wdc.store.nativeui.ios.theme.pt
import br.com.wdc.store.nativeui.ios.IosNativeStoreApplication
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.presenter.RootScope
import br.com.wdc.store.nativeui.ios.toolkit.*
import br.com.wdc.store.nativeui.ios.theme.*
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.*

/**
 * Root view — full-screen container with a single content slot.
 * Swaps between LoginView and HomeView: shows the view of [RootScope.content], and over it the dialog of
 * [RootScope.dialog] ([DialogViewIos]).
 */
@OptIn(ExperimentalForeignApi::class)
class RootViewIos(app: IosNativeStoreApplication, scope: RootScope) : AbstractViewIos<RootScope>("root-view", app, scope) {

    private lateinit var contentSlot: ViewSlot

    /**
     * The count of unexpected errors already shown ([RootScope.errorSeq]): a toast when it changes, none when the root
     * is drawn again for another reason. Starts at the count when the view is made: an error from before is not shown.
     */
    private var shownSeq: Int = scope.errorSeq

    override fun createView(): UIView = UIKitDom.build {
        val root = parent()
        root.backgroundColor = StoreColors.Background

        val container = view()
        pin(container)

        contentSlot = newViewSlot(container)
    }

    override fun doUpdate() {

        // Sync content slot
        contentSlot.sync(scope.content?.let(::viewOf))

        // the dialog presents itself; asking for its view holds it, and the one no longer asked for is released
        scope.dialog?.let(::viewOf)

        // a toast for each unexpected error, the same message twice included; the view never writes to the scope
        val seq = scope.errorSeq
        if (seq != shownSeq) {
            shownSeq = seq
            scope.errorMessage?.let { alert -> showErrorToast(textOf(alert)) }
        }
    }

    private fun showErrorToast(message: String) {
        val wrapper = UIKitDom.build {
            val w = parent()
            w.backgroundColor = StoreColors.ToastBackground
            w.layer.cornerRadius = Radius.Sm.pt
            w.clipsToBounds = true

            val toast = label {
                text = message
                textColor = UIColor.whiteColor
                textAlignment = UIK.TextAlignCenter
                font = UIFont.systemFontOfSize(FontSize.Body.pt)
                numberOfLines = 0
            }
            pin(toast, insets = Spacing.Md.pt)
        }
        rootView.addSubview(wrapper)

        NSLayoutConstraint.activateConstraints(listOf(
            wrapper.bottomAnchor.constraintEqualToAnchor(rootView.bottomAnchor, -48.0),
            wrapper.leadingAnchor.constraintGreaterThanOrEqualToAnchor(rootView.leadingAnchor, Spacing.Xl.pt),
            wrapper.trailingAnchor.constraintLessThanOrEqualToAnchor(rootView.trailingAnchor, -Spacing.Xl.pt),
            wrapper.centerXAnchor.constraintEqualToAnchor(rootView.centerXAnchor)
        ))

        // Auto-dismiss after 4 seconds
        platform.darwin.dispatch_after(
            platform.darwin.dispatch_time(platform.darwin.DISPATCH_TIME_NOW, (4_000_000_000).toLong()),
            platform.darwin.dispatch_get_main_queue()
        ) {
            UIView.animateWithDuration(0.3, animations = {
                wrapper.alpha = 0.0
            }) { _ ->
                wrapper.removeFromSuperview()
            }
        }
    }
}
