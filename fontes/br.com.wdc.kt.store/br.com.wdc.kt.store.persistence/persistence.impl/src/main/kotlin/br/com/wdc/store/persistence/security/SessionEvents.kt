package br.com.wdc.store.persistence.security

/**
 * How the backend instances tell each other what ended, so that none keeps answering from its memory:
 *
 * - **a session ended** — signed out, revoked, or replaced by a renewal. Each instance keeps the sessions it has read
 *   ([AccessContextCache]); without this, one ended on another instance stays valid here until its access token
 *   expires;
 * - **the sessions of a user were ended** — the user's password, roles or login changed, or the user was deleted.
 *   The user's sessions are told one by one, as above; this notice is for what is signed in as the user on an
 *   instance: a remote view, whose presenters run there and would only find their session ended at their next
 *   action. Told, it checks its session at once ([AuthenticationServiceImpl.onUserSessionsEnded]).
 *
 * [LOCAL] tells no one: right for one instance. [PostgresSessionEvents] tells every instance on the same PostgreSQL
 * database; the backend's mesh between instances (`StoreCluster`, with `cluster.peers`) tells the instances it
 * connects, on any database.
 */
interface SessionEvents {

    /**
     * Tells the other instances that [sessionId] ended; called once its end is stored. PostgreSQL's `NOTIFY` goes out
     * when the current transaction commits, if there is one; the mesh sends at once.
     */
    fun sessionEnded(sessionId: String)

    /**
     * Tells the other instances that the sessions of user [userId] were ended; called once the change that ended them
     * is committed.
     */
    fun userSessionsEnded(userId: Long)

    /**
     * What to do when another instance ends a session ([onEnded]) or a user's sessions ([onUserEnded]), and when some
     * notices may have been missed — the connection that listens was lost — so that nothing kept in memory can be
     * trusted ([onMissed]).
     */
    fun listen(onEnded: (sessionId: String) -> Unit, onUserEnded: (userId: Long) -> Unit, onMissed: () -> Unit)

    companion object {
        /** One instance: there is no one to tell. */
        val LOCAL: SessionEvents = object : SessionEvents {
            override fun sessionEnded(sessionId: String) {}

            override fun userSessionsEnded(userId: Long) {}

            override fun listen(onEnded: (sessionId: String) -> Unit, onUserEnded: (userId: Long) -> Unit, onMissed: () -> Unit) {}
        }
    }
}
