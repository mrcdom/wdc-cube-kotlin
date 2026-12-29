package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.storage.ClientStorage

/**
 * Where an application's client is, for what only its host knows: where a load runs, how a file the user chose is
 * read, how a ciphered value is read, what the client keeps, the address published and the client's network address.
 * An application whose host is one object installs it once ([CubeApplication.useHost]); without one, each hook of the
 * application does what a local host does, and a host may still override the hook itself.
 */
interface ClientHost {
    /** Starts a delivery's call off the turn of the actions ([CubeApplication.startOffTurn]). */
    fun startOffTurn(call: suspend () -> Unit)

    /** Reads a file the user chose from the client ([CubeApplication.requestClientFile]). */
    fun requestClientFile(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray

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
