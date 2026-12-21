package br.com.wdc.framework.commons.storage

import java.security.SecureRandom
import java.util.Base64
import java.util.prefs.Preferences
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A desktop application's persistent storage, in the user's [Preferences] node [node]: kept across runs, readable by
 * whoever can read the user's preferences. Its [secure] view keeps its values ciphered in the same node.
 */
class PreferencesClientStorage(private val node: Preferences) : ClientStorage {

    /** The node of [appClass]'s package: one per application. */
    constructor(appClass: Class<*>) : this(Preferences.userNodeForPackage(appClass))

    private val secure by lazy { EncryptedPreferencesClientStorage(node) }

    override fun get(key: String): String? = if (key.startsWith(SECURE_PREFIX)) null else node.get(key, null)

    override fun set(key: String, value: String?) {
        require(!key.startsWith(SECURE_PREFIX)) { "A key may not start with '$SECURE_PREFIX': the secure view's are" }
        if (value == null) node.remove(key) else node.put(key, value)
        node.flush()
    }

    override fun secure(): ClientStorage = secure

    internal companion object {
        /** Where the secure view's entries are kept, and its key. */
        const val SECURE_PREFIX = "_sec."
    }
}

/**
 * The secure view of a [PreferencesClientStorage]: each value AES-256-GCM-ciphered, with a fresh IV, under a key made
 * once per node and kept in it. The key lives next to the values, so this keeps them from a casual read of the
 * preferences, not from someone who reads the whole node: the operating system's protection of the user's files is
 * what keeps the node. A value that does not decipher — tampered with, or under a key that was lost — reads as absent
 * and is dropped.
 */
internal class EncryptedPreferencesClientStorage(private val node: Preferences) : ClientStorage {

    private val random = SecureRandom()

    override fun get(key: String): String? {
        val stored = node.get(PREFIX + key, null) ?: return null
        return try {
            decipher(stored)
        } catch (_: Exception) {
            node.remove(PREFIX + key)
            null
        }
    }

    override fun set(key: String, value: String?) {
        if (value == null) node.remove(PREFIX + key) else node.put(PREFIX + key, cipher(value))
        node.flush()
    }

    override fun secure(): ClientStorage = this

    private fun cipher(plain: String): String {
        val iv = ByteArray(IV_SIZE).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv)) }
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    private fun decipher(stored: String): String {
        val bytes = Base64.getDecoder().decode(stored)
        require(bytes.size > IV_SIZE) { "too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_SIZE))
        return String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    }

    /** The node's key, made the first time. */
    private fun key(): SecretKey = synchronized(node) {
        node.get(KEY, null)?.let { return SecretKeySpec(Base64.getDecoder().decode(it), "AES") }
        val key = KeyGenerator.getInstance("AES").apply { init(256, random) }.generateKey()
        node.put(KEY, Base64.getEncoder().encodeToString(key.encoded))
        node.flush()
        key
    }

    private companion object {
        const val PREFIX = PreferencesClientStorage.SECURE_PREFIX
        const val KEY = PREFIX + "_k"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}
