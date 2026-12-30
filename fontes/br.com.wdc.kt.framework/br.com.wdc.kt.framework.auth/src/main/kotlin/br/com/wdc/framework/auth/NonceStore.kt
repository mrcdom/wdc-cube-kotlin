package br.com.wdc.framework.auth

import org.jooq.DSLContext
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Base64

/**
 * The sign-in challenges in flight: each nonce is random, belongs to the user it was made for, is good for one
 * attempt ([consume] removes it) and expires in [NONCE_TTL].
 *
 * They are kept in the database (`<prefix>AUTH_NONCE`, [AuthTables]; `EXPIRES_AT` in UTC), not in one instance's memory: with several
 * backend instances, the challenge and the login may reach different ones. Using a nonce up is one `DELETE` that
 * only removes it if it is the user's and has not expired, so it works once, whichever instance asks first.
 */
class NonceStore(
    private val dsl: () -> DSLContext,
    tables: AuthTables = AuthTables.DEFAULT,
    private val clock: Clock = Clock.systemUTC(),
) {

    private val t = tables.authNonce

    companion object {
        private val NONCE_TTL = Duration.ofSeconds(60)
        private val RANDOM = SecureRandom()
    }

    private fun utc(instant: Instant): LocalDateTime = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)

    /** A nonce handed out, and when it expires, as stored. */
    data class Issued(val nonce: String, val expiresAt: Instant)

    /** A new nonce for [userName], stored in one statement: the challenge does not read it back. */
    fun generate(userName: String): Issued {
        val bytes = ByteArray(24).also(RANDOM::nextBytes)
        val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        // to the microsecond, which a TIMESTAMP keeps whole: the instant answered is the one stored
        val expiresAt = utc(Instant.now(clock).plus(NONCE_TTL).truncatedTo(ChronoUnit.MICROS))
        dsl().insertInto(t.table)
            .set(t.nonce, nonce)
            .set(t.userName, userName)
            .set(t.expiresAt, expiresAt)
            .execute()
        return Issued(nonce, expiresAt.toInstant(ZoneOffset.UTC))
    }

    /** When [nonce] expires; `null` when there is no such nonce (used up, evicted, or never made). */
    fun expiresAt(nonce: String): Instant? =
        dsl().select(t.expiresAt).from(t.table).where(t.nonce.eq(nonce))
            .fetchOne(t.expiresAt)
            ?.toInstant(ZoneOffset.UTC)

    /** Uses up [nonce]: `true` when it exists, has not expired and was made for [userName]. Either way it is gone. */
    fun consume(nonce: String, userName: String): Boolean {
        val used = dsl().deleteFrom(t.table)
            .where(t.nonce.eq(nonce))
            .and(t.userName.eq(userName))
            .and(t.expiresAt.gt(utc(Instant.now(clock))))
            .execute() == 1
        // one attempt: a nonce tried for another user, or too late, does not stay
        if (!used) dsl().deleteFrom(t.table).where(t.nonce.eq(nonce)).execute()
        return used
    }

    fun evictExpired() {
        dsl().deleteFrom(t.table).where(t.expiresAt.lt(utc(Instant.now(clock)))).execute()
    }
}
