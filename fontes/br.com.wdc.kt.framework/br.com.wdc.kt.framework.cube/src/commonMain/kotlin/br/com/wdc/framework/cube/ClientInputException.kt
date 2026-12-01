package br.com.wdc.framework.cube

/**
 * What a remote client sent cannot be taken: an event code the scope does not handle, a form value that does not
 * convert to what the action reads, a secret that does not decipher. The client's mistake — the event is discarded,
 * with a line in the log — and not a failure of the application, nor anything its user did: no alert is shown.
 */
class ClientInputException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)
