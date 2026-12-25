package br.com.wdc.framework.api

/**
 * The session the actions of one application are called with: it carries the access token of a sign-in, which every
 * action that is not public goes with. When the server refuses it as expired (`api.SESSION_EXPIRED`), the runner asks
 * [renew] once for another one and makes the call again with what [accessToken] gives then — over REST
 * ([HttpActionRunner]) and in the server's process (`LocalActionRunner`) alike.
 */
interface ApiSession {

    /** The access token, sent as `Authorization: Bearer`; `null` for no session. */
    val accessToken: String?

    /**
     * Renews the access token the server refused as expired.
     *
     * @param refused the access token that was refused
     * @return `true` when the session now has another access token — renewed here, or by another call refused at the
     *   same time — so the call is made again with it; `false` when the session is over
     */
    suspend fun renew(refused: String): Boolean = false

    companion object {
        /** No session: for the public actions, and for whoever has not signed in. */
        val ANONYMOUS: ApiSession = bearer(null)

        /** A session that holds one access token and cannot renew it. */
        fun bearer(accessToken: String?): ApiSession = object : ApiSession {
            override val accessToken: String? = accessToken
        }
    }
}
