package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.storage.ClientStorage
import kotlinx.coroutines.CoroutineScope

/**
 * Where an application's client is, for what only its host knows: where a load runs, how a file the user chose is
 * read, how a ciphered value is read, what the client keeps, the address published and the client's network address.
 * An application whose host is one object installs it once ([CubeApplication.useHost]); without one, each hook of the
 * application does what a local host does, and a host may still override the hook itself.
 */
interface ClientHost {
    /** Starts a delivery's call off the turn of the actions ([CubeApplication.startOffTurn]). */
    fun startOffTurn(call: suspend () -> Unit)

    /**
     * Where the actions asked from outside a coroutine run ([CubeApplication.launchAction]); `null`, the default, for
     * the application's own.
     */
    val launchScope: CoroutineScope? get() = null

    /** Reads a file the user chose from the client ([CubeApplication.requestClientFile]). */
    fun requestClientFile(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray

    /**
     * An action got its turn ([CubeApplication.runAction]), or has it again after it waited ([CubeApplication.await]):
     * [turnGivenBack] is called once for each. Called inside the turn; it throws nothing. Nothing by default. The
     * application has no hook of its own for the two.
     */
    fun turnTaken() {}

    /**
     * An action gave its turn back ([CubeApplication.runAction]), or lent it while it waits
     * ([CubeApplication.await]): the answers that waited for the turn may have run by now, on this same thread when
     * the host runs them at once. Called without the turn, in the coroutine that ran the action: what this throws is
     * thrown to the action's caller, past its guard, or, for an action that waits, out of its `await`. Nothing by
     * default; a test host throws here the failure of an answer.
     */
    fun turnGivenBack() {}

    /** Every delivery started has had its answer applied ([CubeApplication.deliveriesSettled]). */
    fun deliveriesSettled()

    /** Deciphers a value the client ciphered ([CubeApplication.decipherClientValue]). */
    fun decipherClientValue(text: String): String

    /** What the client keeps for the session ([CubeApplication.clientSessionStore]). */
    fun sessionStore(): ClientStorage

    /** What the client keeps across runs ([CubeApplication.clientPersistentStore]). */
    fun persistentStore(): ClientStorage

    /** Publishes the address of what the application shows ([CubeApplication.updateHistory]). */
    fun updateHistory()

    /** The client's network address ([CubeApplication.clientAddress]); `null` when none. */
    fun clientAddress(): String?
}
