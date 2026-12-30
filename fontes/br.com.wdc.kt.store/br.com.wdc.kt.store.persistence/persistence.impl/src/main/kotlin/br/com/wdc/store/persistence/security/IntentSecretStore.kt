package br.com.wdc.store.persistence.security

import br.com.wdc.framework.domain.exception.ConstraintViolationException
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.domain.security.IntentSignKeys
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_INTENT_SECRET
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent store for per-user HMAC intent signing secrets.
 *
 * On first access for a given user, generates a random 32-byte secret,
 * persists it in `EN_USER_INTENT_SECRET`, and caches it in memory.
 * Subsequent accesses return the cached (and persisted) value.
 *
 * The secret is permanent — once created, it is never changed.
 */
class IntentSecretStore : IntentSignKeys {

    companion object {
        private val LOG = Log.getLogger("IntentSecretStore")
    }

    private val cache = ConcurrentHashMap<Long, String>()

    override fun of(userId: Long): String = getOrCreate(userId)

    /**
     * Returns the intent signing secret for [userId].
     * If none exists yet, generates one and stores it; when two calls do so at once, both get the one that was stored.
     */
    fun getOrCreate(userId: Long): String {
        cache[userId]?.let { return it }

        val dsl = StoreDSLContext.BEAN.get()
        val t = EN_USER_INTENT_SECRET

        val existing = dsl.select(t.SECRET).from(t).where(t.USERID.eq(userId)).fetchOne(t.SECRET)
        if (existing != null) {
            cache[userId] = existing
            return existing
        }

        var secret = generateSecret()
        try {
            dsl.insertInto(t).set(t.USERID, userId).set(t.SECRET, secret).execute()
        } catch (_: ConstraintViolationException) {
            // another sign-in of the same user, here or on another instance, stored one first: that is the secret
            secret = dsl.select(t.SECRET).from(t).where(t.USERID.eq(userId)).fetchOne(t.SECRET)
                ?: throw IllegalStateException("the intent secret of user $userId is neither stored nor storable")
        }

        cache[userId] = secret
        LOG.info("Generated intent signing secret for userId: {}", userId)
        return secret
    }

    private fun generateSecret(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getEncoder().encodeToString(bytes)
    }
}
