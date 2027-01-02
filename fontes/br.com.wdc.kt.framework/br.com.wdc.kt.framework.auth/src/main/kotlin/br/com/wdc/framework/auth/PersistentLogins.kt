package br.com.wdc.framework.auth

import org.jooq.DSLContext
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Base64

/**
 * The persistent sign-ins: what lets a client sign the user in again on its next run without the password.
 *
 * Each is a random token, given to the client once and kept by the server only as its SHA-256
 * (`<prefix>PERSISTENT_LOGIN.TOKEN_HASH`, [AuthTables]): a copy of the table opens nothing. The row holds whose it is, what the user was
 * when it was given (the stamp of the login, the roles and the verifier, which never leaves the server) and until when
 * it is good. A sign-out removes its row ([remove]), and a change of the user removes them all ([removeAllOf]); the
 * stamp still refuses one given while such a change was being committed.
 */
class PersistentLogins(
    private val dsl: () -> DSLContext,
    tables: AuthTables = AuthTables.DEFAULT,
    private val ttl: Duration = DEFAULT_TTL,
    private val clock: Clock = Clock.systemUTC(),
) {

    companion object {
        /** How long a persistent sign-in is good after the sign-in that gave it. */
        val DEFAULT_TTL: Duration = Duration.ofDays(30)
        private val RANDOM = SecureRandom()
    }

    /** What a persistent token stands for. */
    data class Entry(val userId: Long, val stamp: String)

    private val t = tables.persistentLogin

    private fun utc(instant: Instant): LocalDateTime = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)

    private fun hashOf(token: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(StandardCharsets.UTF_8)))

    /** A new persistent token for [userId], who was [stamp] when the sign-in was proved. */
    fun create(userId: Long, stamp: String): String {
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(RANDOM::nextBytes))
        dsl().insertInto(t.table)
            .set(t.tokenHash, hashOf(token))
            .set(t.userId, userId)
            .set(t.stamp, stamp)
            .set(t.expiresAt, utc(Instant.now(clock).plus(ttl)))
            .execute()
        return token
    }

    /** What [token] stands for; `null` when no such token was given, or it expired (and then it is gone). */
    fun find(token: String): Entry? {
        val hash = hashOf(token)
        val row = dsl().select(t.userId, t.stamp, t.expiresAt)
            .from(t.table).where(t.tokenHash.eq(hash))
            .fetchOne() ?: return null
        if (!row.value3()!!.toInstant(ZoneOffset.UTC).isAfter(Instant.now(clock))) {
            dsl().deleteFrom(t.table).where(t.tokenHash.eq(hash)).execute()
            return null
        }
        return Entry(row.value1()!!, row.value2()!!)
    }

    /** Ends the persistent sign-in of [token]; one that does not exist changes nothing. */
    fun remove(token: String) {
        dsl().deleteFrom(t.table).where(t.tokenHash.eq(hashOf(token))).execute()
    }

    /** Ends every persistent sign-in of [userId]. */
    fun removeAllOf(userId: Long) {
        dsl().deleteFrom(t.table).where(t.userId.eq(userId)).execute()
    }

    fun evictExpired() {
        dsl().deleteFrom(t.table).where(t.expiresAt.lt(utc(Instant.now(clock)))).execute()
    }
}
