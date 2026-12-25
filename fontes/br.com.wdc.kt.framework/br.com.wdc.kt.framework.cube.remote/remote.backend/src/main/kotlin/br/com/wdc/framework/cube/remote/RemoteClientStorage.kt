package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.storage.ClientStorage
import java.util.concurrent.ConcurrentHashMap

/**
 * What a remote session keeps in the user's browser: the [session] storage (the tab's) and the [persistent] one (the
 * site's, with its [ClientStorage.secure] view ciphered at rest by the client). The host keeps a copy of them; what
 * the application writes is the copy at once and, as a change, goes to the client in the next message (`"storage"`),
 * each value ciphered with the connection's key. The client gives them back in the first message after each of its
 * handshakes ([loadFromClient]): a session being made takes them; a session the host still has keeps its own copy, and
 * sends the client what differs from it — a change written to a socket that was going away is not lost.
 *
 * The plain and the secure view of the persistent storage read the same values: what differs is where the client
 * keeps them. Keys starting with [SECURE_KEY_PREFIX] are reserved: the browser clients keep their secure values under
 * that prefix, next to the plain ones, so the plain scopes refuse them — written by the application or sent by the
 * client.
 */
class RemoteClientStorage internal constructor(private val security: RemoteDataSecurity) {

    private val sessionData = ConcurrentHashMap<String, String>()
    private val persistentData = ConcurrentHashMap<String, String>()

    /** Where the client keeps each persistent value: [PERSISTENT] or [PERSISTENT_SECURE]. */
    private val persistentScopes = ConcurrentHashMap<String, String>()

    /** The changes not sent yet, by scope. */
    private val changes: Map<String, ConcurrentHashMap<String, Change>> =
        SCOPES.associateWith { ConcurrentHashMap<String, Change>() }

    /** A change to send: a value, or `null` for a removal. Compared by identity: one taken is the one written. */
    private class Change(val value: String?)

    /** Told when a change waits to be sent: the session asks for a flush. */
    @Volatile
    internal var onChange: (() -> Unit)? = null

    private val session = View(sessionData, SESSION, secure = null)
    private val persistentSecure = View(persistentData, PERSISTENT_SECURE, secure = null)
    private val persistent = View(persistentData, PERSISTENT, secure = persistentSecure)

    /** The tab's storage: gone when the user's tab closes. */
    fun session(): ClientStorage = session

    /** The site's storage: kept across visits; its secure view, ciphered by the client where it is kept. */
    fun persistent(): ClientStorage = persistent

    private var loaded = false

    /**
     * Takes what the client kept, from the `storage` of its first message after a handshake. The first time, the
     * session takes it as its own; after that, the session's copy wins, and what the client has differently goes to it
     * as changes: a value it lacks or has otherwise, and the removal of one the session does not have. A value that does
     * not decipher with the connection's key is left out the first time, and replaced after.
     */
    @Synchronized
    internal fun loadFromClient(raw: Any?) {
        val scopes = raw as? Map<*, *>
        if (loaded) {
            reconcile(scopes ?: emptyMap<String, Any?>()) // a storage that is no object holds nothing
            return
        }
        loaded = true
        if (scopes == null) return
        load(scopes[SESSION], sessionData, SESSION)
        load(scopes[PERSISTENT], persistentData, PERSISTENT)
        load(scopes[PERSISTENT_SECURE], persistentData, PERSISTENT_SECURE)
    }

    /**
     * The session's first message after its handshake came without a storage: the client keeps nothing. It is
     * reconciled as a client that holds nothing, so what the session keeps goes to it (a value written on a socket that
     * dropped before it went); a session being made keeps nothing yet, and sends nothing.
     */
    @Synchronized
    internal fun noneFromClient() {
        loaded = true
        reconcile(emptyMap<String, Any?>())
    }

    private fun load(raw: Any?, into: MutableMap<String, String>, scope: String) {
        for ((key, plain) in deciphered(raw, scope)) {
            if (plain == null) continue
            // a change the application made and not sent yet, a removal too, already says it
            if (pendingFor(into, key)) continue
            // a change the application made already wins over what the client kept
            if (into.putIfAbsent(key, plain) == null && into === persistentData) persistentScopes.putIfAbsent(key, scope)
        }
    }

    private fun reconcile(scopes: Map<*, *>) {
        val client = SCOPES.associateWith { deciphered(scopes[it], it) }
        var changed = false
        fun due(scope: String, key: String, value: String?) {
            // a change not sent yet already says it
            if (changes.getValue(scope).putIfAbsent(key, Change(value)) == null) changed = true
        }
        for ((scope, entries) in client) {
            for ((key, plain) in entries) {
                val own = if (scope == SESSION) sessionData[key] else persistentData[key]?.takeIf { persistentScopes[key] == scope }
                // one the client holds unreadable is replaced, or removed when the session has none
                if (own != plain || plain == null) due(scope, key, own)
            }
        }
        for ((key, value) in sessionData) if (key !in client.getValue(SESSION)) due(SESSION, key, value)
        for ((key, value) in persistentData) {
            val scope = persistentScopes[key] ?: PERSISTENT
            if (key !in client.getValue(scope)) due(scope, key, value)
        }
        if (changed) onChange?.invoke()
    }

    /**
     * The entries of [scope] as the client sent them, deciphered; `null` for a value that does not decipher. A reserved
     * key in a plain scope is left out.
     */
    private fun deciphered(raw: Any?, scope: String): Map<String, String?> {
        val entries = raw as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, String?>()
        for ((key, value) in entries) {
            if (key !is String) continue
            if (scope != PERSISTENT_SECURE && key.startsWith(SECURE_KEY_PREFIX)) continue
            // a value the client cannot have written is kept as one it does not hold: the session's own goes to it
            if (value !is String || value.isBlank()) {
                out[key] = null
                continue
            }
            out[key] = try {
                security.b64Decipher(value)
            } catch (_: Exception) {
                null
            }
        }
        return out
    }

    private fun pendingFor(into: MutableMap<String, String>, key: String): Boolean =
        if (into === sessionData) {
            changes.getValue(SESSION).containsKey(key)
        } else {
            changes.getValue(PERSISTENT).containsKey(key) || changes.getValue(PERSISTENT_SECURE).containsKey(key)
        }

    internal fun hasChanges(): Boolean = changes.values.any { it.isNotEmpty() }

    /** Takes the changes to send, by scope (a value, or `null` for a removal); `null` when there are none. */
    internal fun takeChanges(): Map<String, Map<String, String?>>? {
        var taken: MutableMap<String, Map<String, String?>>? = null
        for ((scope, pending) in changes) {
            val out = LinkedHashMap<String, String?>()
            for ((key, change) in pending) {
                // a change made meanwhile stays to be sent
                if (pending.remove(key, change)) out[key] = change.value
            }
            if (out.isNotEmpty()) (taken ?: LinkedHashMap<String, Map<String, String?>>().also { taken = it })[scope] = out
        }
        return taken
    }

    /** Puts back changes that did not go: a change made since wins. */
    internal fun putBack(taken: Map<String, Map<String, String?>>) {
        for ((scope, entries) in taken) {
            val pending = changes.getValue(scope)
            for ((key, value) in entries) pending.putIfAbsent(key, Change(value))
        }
    }

    /** A change as it goes to the client: the value ciphered with the connection's key, or `null` for a removal. */
    internal fun wireValue(value: String?): String? = value?.let(security::b64Cipher)

    private inner class View(
        private val data: MutableMap<String, String>,
        private val scope: String,
        private val secure: ClientStorage?,
    ) : ClientStorage {

        override fun get(key: String): String? = data[key]

        override fun set(key: String, value: String?) {
            // a removal goes through: the plain and the secure view of the persistent storage share their values
            require(value == null || scope == PERSISTENT_SECURE || !key.startsWith(SECURE_KEY_PREFIX)) {
                "A plain scope's key may not start with $SECURE_KEY_PREFIX: $key"
            }
            if (data === persistentData) {
                // a value moving between the plain and the secure view leaves the one it was in
                val before = persistentScopes[key]
                if (before != null && before != scope) changes.getValue(before)[key] = Change(null)
                if (value == null) persistentScopes.remove(key) else persistentScopes[key] = scope
            }
            if (value == null) data.remove(key) else data[key] = value
            changes.getValue(scope)[key] = Change(value)
            onChange?.invoke()
        }

        override fun secure(): ClientStorage = secure ?: this
    }

    internal companion object {
        const val SESSION = "session"
        const val PERSISTENT = "persistent"
        const val PERSISTENT_SECURE = "persistent-secure"

        /** The prefix the plain scopes refuse: the browser clients keep their secure values under it. */
        const val SECURE_KEY_PREFIX = "sec."
        val SCOPES = listOf(SESSION, PERSISTENT, PERSISTENT_SECURE)
    }
}
