package br.com.wdc.store.persistence.security

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.domain.security.Role
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.jooq.DSLContext
import org.jooq.Record

/**
 * Persistent store for user sessions.
 *
 * Each session is stored with its state (user, role names, refresh token, expiry) so that it can be reconstructed
 * after a server restart, or by another instance. `EXPIRES_AT` is stored in UTC.
 *
 * The role names go in the `ROLES` column (`PERMISSIONS` until migration 0018), which kept `entity:operation` permissions before the data policies
 * (0.5.0). A session stored in that form is not restored: it is treated as missing, so its client signs in again.
 */
class SessionStore {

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

    private fun dsl(): DSLContext = StoreDSLContext.BEAN.get()

    fun save(session: AccessContext) {
        val t = EN_USER_SESSION
        val expiresAt = LocalDateTime.ofInstant(session.expiresAt, ZoneOffset.UTC)
        val roles = rolesToString(session.roles)

        dsl().insertInto(t)
            .set(t.SESSION_ID, session.sessionId)
            .set(t.USERID, session.userId!!)
            .set(t.USERNAME, session.userName!!)
            .set(t.REFRESH_TOKEN, session.refreshToken)
            .set(t.EXPIRES_AT, expiresAt)
            .set(t.ROLES, roles)
            .onConflict(t.SESSION_ID)
            .doUpdate()
            .set(t.USERID, session.userId!!)
            .set(t.USERNAME, session.userName!!)
            .set(t.REFRESH_TOKEN, session.refreshToken)
            .set(t.EXPIRES_AT, expiresAt)
            .set(t.ROLES, roles)
            .execute()
    }

    fun findBySessionId(sessionId: String): AccessContext? =
        dsl().selectFrom(EN_USER_SESSION).where(EN_USER_SESSION.SESSION_ID.eq(sessionId)).fetchOne()?.let(::mapRow)

    fun findByRefreshToken(refreshToken: String): AccessContext? =
        dsl().selectFrom(EN_USER_SESSION).where(EN_USER_SESSION.REFRESH_TOKEN.eq(refreshToken)).fetchOne()?.let(::mapRow)

    /**
     * Stores the renewal of a session — its refresh token, expiry, login and roles —, only if its refresh token is
     * still [oldRefreshToken]: of two renewals with the same token at once, here or on another instance, one wins.
     * `true` for the one that did.
     */
    fun renew(renewed: AccessContext, oldRefreshToken: String): Boolean {
        val t = EN_USER_SESSION
        return dsl().update(t)
            .set(t.REFRESH_TOKEN, renewed.refreshToken)
            .set(t.EXPIRES_AT, LocalDateTime.ofInstant(renewed.expiresAt, ZoneOffset.UTC))
            .set(t.USERNAME, renewed.userName!!)
            .set(t.ROLES, rolesToString(renewed.roles))
            .where(t.SESSION_ID.eq(renewed.sessionId))
            .and(t.REFRESH_TOKEN.eq(oldRefreshToken))
            .execute() == 1
    }

    /** The ids of the user's sessions. */
    fun sessionIdsOf(userId: Long): List<String> =
        dsl().select(EN_USER_SESSION.SESSION_ID).from(EN_USER_SESSION)
            .where(EN_USER_SESSION.USERID.eq(userId))
            .fetch(EN_USER_SESSION.SESSION_ID)
            .filterNotNull()

    /** Deletes every session of the user. */
    fun deleteByUser(userId: Long) {
        dsl().deleteFrom(EN_USER_SESSION).where(EN_USER_SESSION.USERID.eq(userId)).execute()
    }

    /** The user's login and role names as stored now; `null` when there is no such user. */
    fun currentUser(userId: Long): Pair<String, Set<String>>? =
        dsl().select(EN_USER.USERNAME, EN_USER.ROLES).from(EN_USER)
            .where(EN_USER.ID.eq(userId))
            .fetchOne()
            ?.let { row -> row.value1()!! to Role.names(Role.parse(row.value2())) }

    fun deleteBySessionId(sessionId: String) {
        dsl().deleteFrom(EN_USER_SESSION).where(EN_USER_SESSION.SESSION_ID.eq(sessionId)).execute()
    }

    fun deleteByRefreshToken(refreshToken: String) {
        dsl().deleteFrom(EN_USER_SESSION).where(EN_USER_SESSION.REFRESH_TOKEN.eq(refreshToken)).execute()
    }

    fun deleteExpired(cutoff: Instant) {
        val deleted = dsl().deleteFrom(EN_USER_SESSION)
            .where(EN_USER_SESSION.EXPIRES_AT.lt(LocalDateTime.ofInstant(cutoff, ZoneOffset.UTC)))
            .execute()
        if (deleted > 0) {
            LOG.debug("Evicted {} expired sessions from DB", deleted)
        }
    }

    private fun mapRow(row: Record): AccessContext? {
        val t = EN_USER_SESSION
        if (isLegacy(row.get(t.ROLES))) {
            LOG.info("Session {} predates the role names: not restored", row.get(t.SESSION_ID))
            return null
        }
        return AccessContext(
            row.get(t.SESSION_ID)!!,
            row.get(t.USERID)!!,
            row.get(t.USERNAME)!!,
            stringToRoles(row.get(t.ROLES)),
            row.get(t.EXPIRES_AT)!!.toInstant(ZoneOffset.UTC),
            row.get(t.REFRESH_TOKEN)!!,
        )
    }
}
