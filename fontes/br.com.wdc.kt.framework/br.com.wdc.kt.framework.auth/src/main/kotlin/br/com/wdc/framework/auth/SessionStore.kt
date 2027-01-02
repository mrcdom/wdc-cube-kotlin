package br.com.wdc.framework.auth

import br.com.wdc.framework.commons.log.Log
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.jooq.DSLContext
import org.jooq.Record

/**
 * Persistent store for user sessions (`<prefix>USER_SESSION`, [AuthTables]).
 *
 * Each session is stored with its state (user, role names, refresh token, expiry) so that it can be reconstructed
 * after a server restart, or by another instance. `EXPIRES_AT` is stored in UTC.
 *
 * The role names go in the `ROLES` column, which kept `entity:operation` permissions before the data policies
 * (0.5.0). A session stored in that form is not restored: it is treated as missing, so its client signs in again.
 */
class SessionStore(private val dsl: () -> DSLContext, tables: AuthTables = AuthTables.DEFAULT) {

    companion object {
        private val LOG = Log.getLogger("SessionStore")

        private fun rolesToString(roles: Set<String>): String? {
            return if (roles.isEmpty()) null else roles.joinToString(",")
        }

        private fun stringToRoles(s: String?): Set<String> {
            return if (s.isNullOrBlank()) emptySet() else s.split(",").toSet()
        }

        /** A session stored before 0.5.0 keeps `entity:operation` permissions instead of role names. */
        private fun isLegacy(s: String?): Boolean = s != null && ':' in s
    }

    private val t = tables.userSession

    fun save(session: AccessContext) {
        val expiresAt = LocalDateTime.ofInstant(session.expiresAt, ZoneOffset.UTC)
        val roles = rolesToString(session.roles)

        dsl().insertInto(t.table)
            .set(t.sessionId, session.sessionId)
            .set(t.userId, session.userId!!)
            .set(t.userName, session.userName!!)
            .set(t.refreshToken, session.refreshToken)
            .set(t.expiresAt, expiresAt)
            .set(t.roles, roles)
            .onConflict(t.sessionId)
            .doUpdate()
            .set(t.userId, session.userId!!)
            .set(t.userName, session.userName!!)
            .set(t.refreshToken, session.refreshToken)
            .set(t.expiresAt, expiresAt)
            .set(t.roles, roles)
            .execute()
    }

    fun findBySessionId(sessionId: String): AccessContext? =
        selectSessions().where(t.sessionId.eq(sessionId)).fetchOne()?.let(::mapRow)

    fun findByRefreshToken(refreshToken: String): AccessContext? =
        selectSessions().where(t.refreshToken.eq(refreshToken)).fetchOne()?.let(::mapRow)

    /**
     * Stores the renewal of a session — its refresh token, expiry, login and roles —, only if its refresh token is
     * still [oldRefreshToken]: of two renewals with the same token at once, here or on another instance, one wins.
     * `true` for the one that did.
     */
    fun renew(renewed: AccessContext, oldRefreshToken: String): Boolean {
        return dsl().update(t.table)
            .set(t.refreshToken, renewed.refreshToken)
            .set(t.expiresAt, LocalDateTime.ofInstant(renewed.expiresAt, ZoneOffset.UTC))
            .set(t.userName, renewed.userName!!)
            .set(t.roles, rolesToString(renewed.roles))
            .where(t.sessionId.eq(renewed.sessionId))
            .and(t.refreshToken.eq(oldRefreshToken))
            .execute() == 1
    }

    /** The ids of the user's sessions. */
    fun sessionIdsOf(userId: Long): List<String> =
        dsl().select(t.sessionId).from(t.table)
            .where(t.userId.eq(userId))
            .fetch(t.sessionId)
            .filterNotNull()

    /** Deletes every session of the user. */
    fun deleteByUser(userId: Long) {
        dsl().deleteFrom(t.table).where(t.userId.eq(userId)).execute()
    }

    fun deleteBySessionId(sessionId: String) {
        dsl().deleteFrom(t.table).where(t.sessionId.eq(sessionId)).execute()
    }

    fun deleteByRefreshToken(refreshToken: String) {
        dsl().deleteFrom(t.table).where(t.refreshToken.eq(refreshToken)).execute()
    }

    fun deleteExpired(cutoff: Instant) {
        val deleted = dsl().deleteFrom(t.table)
            .where(t.expiresAt.lt(LocalDateTime.ofInstant(cutoff, ZoneOffset.UTC)))
            .execute()
        if (deleted > 0) {
            LOG.debug("Evicted {} expired sessions from DB", deleted)
        }
    }

    private fun selectSessions() =
        dsl().select(t.sessionId, t.userId, t.userName, t.roles, t.refreshToken, t.expiresAt).from(t.table)

    private fun mapRow(row: Record): AccessContext? {
        if (isLegacy(row.get(t.roles))) {
            LOG.info("Session {} predates the role names: not restored", row.get(t.sessionId))
            return null
        }
        return AccessContext(
            row.get(t.sessionId)!!,
            row.get(t.userId)!!,
            row.get(t.userName)!!,
            stringToRoles(row.get(t.roles)),
            row.get(t.expiresAt)!!.toInstant(ZoneOffset.UTC),
            row.get(t.refreshToken)!!,
        )
    }
}
