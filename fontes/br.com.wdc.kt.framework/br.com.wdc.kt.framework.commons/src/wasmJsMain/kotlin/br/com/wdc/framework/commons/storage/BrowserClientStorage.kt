package br.com.wdc.framework.commons.storage

import kotlinx.coroutines.await
import kotlin.js.Promise

/**
 * A storage in one of the browser's: the tab's ([session], `sessionStorage`, gone when the tab closes) or the site's
 * ([persistent], `localStorage`). Its keys are kept under [namespace], so that what the page keeps for itself stays
 * apart, and [all] gives only them.
 *
 * Its [secure] view keeps each value AES-256-GCM-ciphered, with a fresh IV, under a key made once per site and kept in
 * IndexedDB as a key the page cannot export: a script that runs in the page can still read the values through it, but
 * cannot take the key, nor read them where they are kept. Without Web Crypto or IndexedDB (a page over plain HTTP, some
 * private modes), the secure view keeps its values in memory only. A value that does not decipher reads as absent and
 * is dropped, unless another tab changed it meanwhile. The view is read when the storage is made, so the factories suspend until it is.
 */
class BrowserClientStorage private constructor(
    private val local: Boolean,
    private val namespace: String,
) : ClientStorage {

    private val secure = SecureBrowserStorage(local, namespace + SECURE_PREFIX)

    override fun get(key: String): String? = if (key.startsWith(SECURE_PREFIX)) null else storageGet(local, namespace + key)

    override fun set(key: String, value: String?) {
        require(!key.startsWith(SECURE_PREFIX)) { "A key may not start with '$SECURE_PREFIX': the secure view's are" }
        if (value == null) storageRemove(local, namespace + key) else storageSet(local, namespace + key, value)
    }

    override fun all(): Map<String, String> {
        val all = LinkedHashMap<String, String>()
        for (name in storageNames(local)) {
            if (!name.startsWith(namespace)) continue
            val key = name.substring(namespace.length)
            if (key.startsWith(SECURE_PREFIX)) continue
            storageGet(local, name)?.let { all[key] = it }
        }
        return all
    }

    override fun secure(): ClientStorage = secure

    companion object {
        /** Where the secure view's entries are kept, under the namespace. */
        const val SECURE_PREFIX = "sec."

        /** The tab's storage, under [namespace]. */
        suspend fun session(namespace: String): BrowserClientStorage =
            BrowserClientStorage(false, namespace).also { it.secure.load() }

        /** The site's storage, under [namespace]. */
        suspend fun persistent(namespace: String): BrowserClientStorage =
            BrowserClientStorage(true, namespace).also { it.secure.load() }
    }
}

/**
 * The secure view of a [BrowserClientStorage]: what it keeps is read into memory when it [load]s; a write is kept in
 * memory at once and written, ciphered, in the order it was made. [all] gives its entries, as the plain view gives its.
 */
private class SecureBrowserStorage(private val local: Boolean, private val prefix: String) : ClientStorage {

    private val values = LinkedHashMap<String, String>()
    private var key: JsAny? = null

    suspend fun load() {
        key = secureKey().await<JsAny?>()
        val key = key ?: return
        for (name in storageNames(local).filter { it.startsWith(prefix) }) {
            val stored = storageGet(local, name) ?: continue
            val plain = secureDecrypt(key, stored).await<JsString?>()?.toString()
            if (plain != null) {
                values[name.substring(prefix.length)] = plain
            } else if (storageGet(local, name) == stored) {
                storageRemove(local, name) // only if it still holds what was read: another tab's write meanwhile is kept
            }
        }
    }

    override fun get(key: String): String? = values[key]

    override fun set(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
        val cipherKey = this.key ?: return
        secureWrite(local, cipherKey, prefix + key, value)
    }

    override fun all(): Map<String, String> = LinkedHashMap(values)

    override fun secure(): ClientStorage = this
}

private fun storageNames(local: Boolean): List<String> = (0 until storageLength(local)).mapNotNull { storageKey(local, it) }

@JsFun("(local, key) => { const v = (local ? localStorage : sessionStorage).getItem(key); return v === null ? null : v; }")
private external fun storageGet(local: Boolean, key: String): String?

@JsFun("(local, key, value) => { (local ? localStorage : sessionStorage).setItem(key, value); }")
private external fun storageSet(local: Boolean, key: String, value: String)

@JsFun("(local, key) => { (local ? localStorage : sessionStorage).removeItem(key); }")
private external fun storageRemove(local: Boolean, key: String)

@JsFun("(local) => (local ? localStorage : sessionStorage).length")
private external fun storageLength(local: Boolean): Int

@JsFun("(local, index) => { const k = (local ? localStorage : sessionStorage).key(index); return k === null ? null : k; }")
private external fun storageKey(local: Boolean, index: Int): String?

/** The site's key, kept in IndexedDB, and the cipher: `key()`, `encrypt(key, text)`, `decrypt(key, stored)`. */
@JsFun("""() => { if (!globalThis.__wdcWebSecurity) globalThis.__wdcWebSecurity = (function () { var keyPromise = null; function b64(bytes) { var s = ''; for (var i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]); return btoa(s); } function unb64(text) { var s = atob(text); var b = new Uint8Array(s.length); for (var i = 0; i < s.length; i++) b[i] = s.charCodeAt(i); return b; } function key() { if (keyPromise) return keyPromise; keyPromise = new Promise(function (resolve) { var db = null; var timer = null; function done(value) { if (timer !== null) { clearTimeout(timer); timer = null; } if (db) { db.close(); db = null; } resolve(value); } timer = setTimeout(function () { timer = null; done(null); }, 3000); if (!(globalThis.crypto && globalThis.crypto.subtle && globalThis.indexedDB)) { done(null); return; } var open; try { open = indexedDB.open('_sec', 1); } catch (e) { done(null); return; } open.onupgradeneeded = function () { open.result.createObjectStore('k'); }; open.onerror = function () { done(null); }; open.onblocked = function () { done(null); }; open.onsuccess = function () { db = open.result; function read(then) { try { var get = db.transaction('k', 'readonly').objectStore('k').get(0); get.onerror = function () { done(null); }; get.onsuccess = function () { then(get.result || null); }; } catch (e) { done(null); } } read(function (found) { if (found) { done(found); return; } crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']).then(function (made) { try { var add = db.transaction('k', 'readwrite').objectStore('k').add(made, 0); add.onsuccess = function () { done(made); }; add.onerror = function (event) { event.preventDefault(); read(done); }; } catch (e) { done(null); } }, function () { done(null); }); }); }; }); return keyPromise; } return { key: key, encrypt: function (k, text) { var iv = crypto.getRandomValues(new Uint8Array(12)); return crypto.subtle.encrypt({ name: 'AES-GCM', iv: iv }, k, new TextEncoder().encode(text)).then(function (ct) { var out = new Uint8Array(12 + ct.byteLength); out.set(iv, 0); out.set(new Uint8Array(ct), 12); return b64(out); }); }, decrypt: function (k, stored) { try { var bytes = unb64(stored); if (bytes.length <= 12) return Promise.resolve(null); return crypto.subtle.decrypt({ name: 'AES-GCM', iv: bytes.subarray(0, 12) }, k, bytes.subarray(12)).then( function (plain) { return new TextDecoder().decode(plain); }, function () { return null; }); } catch (e) { return Promise.resolve(null); } } }; })(); return globalThis.__wdcWebSecurity; }""")
private external fun webSecurity(): JsAny

@JsFun("(s) => s.key()")
private external fun secureKeyOf(security: JsAny): Promise<JsAny?>

private fun secureKey(): Promise<JsAny?> = secureKeyOf(webSecurity())

@JsFun("(s, key, stored) => s.decrypt(key, stored)")
private external fun secureDecryptOf(security: JsAny, key: JsAny, stored: String): Promise<JsString?>

private fun secureDecrypt(key: JsAny, stored: String): Promise<JsString?> = secureDecryptOf(webSecurity(), key, stored)

/** Writes [value] ciphered under [name] (or removes it), after the writes made before it: the last one wins. */
@JsFun(
    """(s, local, key, name, value) => {
        const store = local ? localStorage : sessionStorage;
        s.writes = (s.writes || Promise.resolve()).then(() => value === null
            ? store.removeItem(name)
            : s.encrypt(key, value).then((c) => store.setItem(name, c))).catch(() => {});
    }""",
)
private external fun secureWriteOf(security: JsAny, local: Boolean, key: JsAny, name: String, value: String?)

private fun secureWrite(local: Boolean, key: JsAny, name: String, value: String?) = secureWriteOf(webSecurity(), local, key, name, value)
