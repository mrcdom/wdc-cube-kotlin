package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.cube.Scope
import br.com.wdc.store.presentation.i18n.Message

class RootScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "f2d345c4a610"
    }

    /** The scope of the first level (login or home). */
    var content: Scope? by field(null)

    /**
     * The confirmation or alert on screen, over the content: a `ConfirmScope<Message>` or an `AlertScope<Message>`
     * ([StoreApplication.dialogs]). Kept: the dialogs are not part of what a failed navigation gives back.
     */
    var dialog: Scope? by keptField(null)
    /**
     * The last unexpected error, in the user's language: shown as a passing notice over the screen. Kept, as
     * [errorSeq]: a navigation that fails leaves the notice it gave.
     */
    var errorMessage: Message? by keptField(null)

    /**
     * How many unexpected errors there were: each view shows [errorMessage] as a toast when this changes, and ignores
     * the root drawn again for another reason. The same message twice is two toasts. The screen stays as it was: the
     * action failed and nothing changed.
     */
    var errorSeq: Int by keptField(0)
}
