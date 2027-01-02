package br.com.wdc.framework.auth

/**
 * What the sign-in and the sessions count, for a host to put in its metrics: the framework takes no metrics library.
 * Each call is cheap and must not throw. [NONE] counts nothing.
 */
interface AuthMeters {

    /** A sign-in succeeded. */
    fun signedIn() {}

    /** A sign-in was refused: a wrong password, an unknown user, a bad nonce, or a user that changed meanwhile. */
    fun refused() {}

    /** A sign-in was refused before checking, while its account must wait after too many failures. */
    fun throttled() {}

    /** A session was renewed by its refresh token. */
    fun renewed() {}

    /** A copy of a session held here was dropped because another instance changed it. */
    fun changedElsewhere() {}

    companion object {
        /** Counts nothing. */
        val NONE: AuthMeters = object : AuthMeters {}
    }
}
