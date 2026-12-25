package br.com.wdc.framework.commons.storage

import br.com.wdc.framework.commons.concurrent.concurrentMutableMapOf

/**
 * What an application keeps on the client's side, by key: text values, `null` for none.
 *
 * An application has two of them ([br.com.wdc.framework.cube.CubeApplication.clientSessionStore] and
 * [br.com.wdc.framework.cube.CubeApplication.clientPersistentStore]): the session's, gone when the client closes (the
 * browser's tab, the app's process), and the persistent one, kept across runs. Either has a [secure] view, for what
 * must not be readable where it is kept — a sign-in token —: on a platform with a vault (the Keychain, the Android
 * Keystore) or a key the page cannot export (Web Crypto), what is written through it is ciphered at rest. A storage
 * with nothing to protect, or already protected, is its own secure view.
 *
 * A remote view keeps them in the user's browser: the host writes them through to the client, and the client gives
 * them back when its session is made again.
 */
interface ClientStorage {

    /** The value kept under [key], or `null`. */
    fun get(key: String): String?

    /** Keeps [value] under [key]; `null` removes it. */
    fun set(key: String, value: String?)

    /** Removes what is kept under [key]. */
    fun remove(key: String) = set(key, null)

    /**
     * Every entry this storage keeps that it gives to a remote host (a bridge's storage: only the keys of its
     * namespace, without it). A storage that is not synchronized gives none.
     */
    fun all(): Map<String, String> = emptyMap()

    /** The view of this storage for what must be ciphered at rest; this storage, when it already is or need not be. */
    fun secure(): ClientStorage
}

/**
 * A storage kept in memory: gone with the application. It is its own [secure] view: nothing of it is at rest. It is
 * read and written from the turn of the actions and off it (a release, a sign-out): its map is concurrent.
 */
class InMemoryClientStorage : ClientStorage {

    private val map = concurrentMutableMapOf<String, String>()

    override fun get(key: String): String? = map[key]

    override fun set(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }

    override fun secure(): ClientStorage = this
}
