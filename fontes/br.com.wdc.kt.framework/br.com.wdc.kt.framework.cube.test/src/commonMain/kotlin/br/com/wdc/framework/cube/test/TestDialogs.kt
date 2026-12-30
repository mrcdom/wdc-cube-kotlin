package br.com.wdc.framework.cube.test

import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.framework.cube.Dialogs

/** The dialog on screen, answered or closed as the user would. */
object TestDialogs {

    /**
     * The confirmation on screen.
     *
     * @throws AssertionError when another dialog, or none, is on screen
     */
    fun confirm(dialogs: Dialogs<*>): ConfirmScope<*> =
        dialogs.current as? ConfirmScope<*> ?: throw AssertionError("No confirmation on screen, but ${dialogs.current}")

    /**
     * The alert on screen.
     *
     * @throws AssertionError when another dialog, or none, is on screen
     */
    fun alert(dialogs: Dialogs<*>): AlertScope<*> =
        dialogs.current as? AlertScope<*> ?: throw AssertionError("No alert on screen, but ${dialogs.current}")

    /** Answers the confirmation on screen, yes or no. */
    suspend fun answer(dialogs: Dialogs<*>, yes: Boolean) {
        val confirm = confirm(dialogs)
        if (yes) confirm.onYes() else confirm.onNo()
    }

    /** Closes the alert on screen, and gives what it said. */
    suspend fun closeAlert(dialogs: Dialogs<*>): AlertScope<*> = alert(dialogs).also { it.onClose() }
}
