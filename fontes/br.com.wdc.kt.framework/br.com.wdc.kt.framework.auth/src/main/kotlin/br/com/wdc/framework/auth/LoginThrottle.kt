package br.com.wdc.framework.auth

import br.com.wdc.framework.domain.exception.ConstraintViolationException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.security.LoginKey
import org.jooq.DSLContext
import org.jooq.exception.IntegrityConstraintViolationException
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Slows down password guessing on one account, whatever the way in (the REST API or a view whose presenters run on
 * the server). Every sign-in attempt is counted as it is made ([attempt]); after [freeFailures] in a row, each new
 * attempt waits — [firstWait], doubling with each one counted, up to [maxWait]; a success clears the count
 * ([succeeded]). A wait, not a lock: the user signs in once it passes, and no one can lock an account out for good by
 * failing on purpose. A refused attempt is not counted, and attempts older than [forgetAfter] are forgotten.
 *
 * Kept in the database (`<prefix>LOGIN_FAILURE`, [AuthTables]: the count and the last attempt, in UTC), not in one instance's memory:
 * with several backend instances, attempts spread over them count as one. The wait is worked out from those two when
 * an attempt is made, and the attempt is counted in the same step — before its proof is looked at —, so a burst of
 * attempts sent together is held to the same count as attempts sent one after the other. It complements the
 * per-address limit of the sign-in actions, which can't tell a crowd of addresses aiming at one account.
 */
class LoginThrottle(
    private val dsl: () -> DSLContext,
    tables: AuthTables = AuthTables.DEFAULT,
    private val policy: Policy = Policy.DEFAULT,
) {

    /**
     * How failed sign-ins on one account wait: after [freeFailures] in a row, [firstWait], doubling with each one
     * counted, up to [maxWait]; attempts older than [forgetAfter] are forgotten. [clock] gives the time; a test passes
     * its own.
     */
    data class Policy(
        val freeFailures: Int = 5,
        val firstWait: Duration = Duration.ofSeconds(30),
        val maxWait: Duration = Duration.ofMinutes(15),
        val forgetAfter: Duration = Duration.ofHours(1),
        val clock: Clock = Clock.systemUTC(),
    ) {
        companion object {
            /** Five free failures, then 30 seconds doubling up to 15 minutes; forgotten after an hour. */
            val DEFAULT = Policy()
        }
    }

    private val t = tables.loginFailure
    private val freeFailures get() = policy.freeFailures
    private val firstWait get() = policy.firstWait
    private val maxWait get() = policy.maxWait
    private val forgetAfter get() = policy.forgetAfter
    private val clock get() = policy.clock

    companion object {
        /** How many times an attempt reads the row again when others keep changing it: then it is told to wait. */
        private const val MAX_ROUNDS = 8

        /**
         * How a login is kept in a `USERNAME` column: by its key, as a sign-in compares it ([LoginKey]), so every way of
         * typing one login is that login; or, when the key is longer than the column ([LoginKey.MAX_LENGTH]), by its SHA-256 — `#` and 64 hex
         * digits, which no login can be (a login that long is refused where it is written).
         */
        internal fun storedName(userName: String): String {
            val key = LoginKey.of(userName)
            if (key.length <= LoginKey.MAX_LENGTH) return key
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return "#" + digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        }
    }

    private fun utc(instant: Instant): LocalDateTime = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)

    /**
     * Counts an attempt that is about to be judged, or refuses it while [userName] must wait — in one step, so that
     * attempts sent together cannot all be let through before any of them is counted: each one that passes has
     * changed the row the next one reads (the change is made only on the count and time it read; another attempt
     * that got there first makes it read again, up to [MAX_ROUNDS] times: past them, so many attempts for the name
     * at once are refused as too many, for a second). A sign-in that succeeds clears the count ([succeeded]); one
     * that fails has nothing left to do.
     *
     * An account with no failure kept has its first counted by one `INSERT … ON CONFLICT DO NOTHING` (a `MERGE` on H2),
     * with nothing to check: a sign-in that succeeds writes that row and deletes it, two statements.
     */
    fun attempt(userName: String) {
        val key = key(userName)
        if (countedFirst(key)) return
        repeat(MAX_ROUNDS) {
            val now = Instant.now(clock)
            val row = dsl().select(t.failures, t.lastFailure)
                .from(t.table)
                .where(t.userName.eq(key))
                .fetchOne()
            if (row == null) {
                try {
                    dsl().insertInto(t.table)
                        .set(t.userName, key)
                        .set(t.failures, 1)
                        .set(t.lastFailure, utc(now))
                        .execute()
                    return
                } catch (_: ConstraintViolationException) {
                    return@repeat // another attempt inserted it first: read it
                } catch (_: IntegrityConstraintViolationException) {
                    return@repeat // the same, from a DSL that does not translate jOOQ's exceptions
                }
            }
            val failures = row.value1()!!
            val last = row.value2()!!
            val forgotten = last.toInstant(ZoneOffset.UTC).plus(forgetAfter).isBefore(now)
            if (!forgotten) {
                val wait = waitAfter(failures)
                if (wait != null) {
                    val left = Duration.between(now, last.toInstant(ZoneOffset.UTC).plus(wait))
                    if (!left.isNegative && !left.isZero) {
                        throw TooManyRequestsException("Too many failed sign-ins: try again later", (left.toMillis() + 999) / 1000)
                    }
                }
            }
            val counted = dsl().update(t.table)
                .set(t.failures, if (forgotten) 1 else failures + 1)
                .set(t.lastFailure, utc(now))
                .where(t.userName.eq(key))
                .and(t.failures.eq(failures))
                .and(t.lastFailure.eq(last))
                .execute()
            if (counted == 1) return
            // the row changed since it was read (another attempt, a success, the clean-up): read it again
        }
        throw TooManyRequestsException("Too many sign-ins at once: try again", 1)
    }

    /**
     * Counts the first failure of [key] when it has no row; `false` when it has one, to be read and checked (an attempt
     * that inserts it at the same moment, on a database that reports it as a conflict, has one too).
     */
    private fun countedFirst(key: String): Boolean = try {
        dsl().insertInto(t.table)
            .set(t.userName, key)
            .set(t.failures, 1)
            .set(t.lastFailure, utc(Instant.now(clock)))
            .onConflict(t.userName)
            .doNothing()
            .execute() == 1
    } catch (_: ConstraintViolationException) {
        false
    } catch (_: IntegrityConstraintViolationException) {
        false
    }

    fun succeeded(userName: String) {
        dsl().deleteFrom(t.table).where(t.userName.eq(key(userName))).execute()
    }

    fun evictExpired() {
        val cutoff = utc(Instant.now(clock).minus(forgetAfter))
        dsl().deleteFrom(t.table).where(t.lastFailure.lt(cutoff)).execute()
    }

    /** The wait after [failures] in a row: none while they are free. */
    private fun waitAfter(failures: Int): Duration? {
        val over = failures - freeFailures
        return if (over <= 0) null else minOf(maxWait, firstWait.multipliedBy(1L shl minOf(over - 1, 20)))
    }

    private fun key(userName: String): String = storedName(userName)
}
