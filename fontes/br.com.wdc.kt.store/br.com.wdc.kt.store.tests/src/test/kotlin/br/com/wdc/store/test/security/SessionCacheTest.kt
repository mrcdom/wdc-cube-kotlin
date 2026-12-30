package br.com.wdc.store.test.security

import br.com.wdc.framework.api.security.PasswordVerifiers
import br.com.wdc.store.persistence.security.StoreAuthUsers
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.framework.auth.AccessContext
import br.com.wdc.framework.auth.AccessContextCache
import br.com.wdc.store.persistence.security.IntentSecretStore
import br.com.wdc.framework.auth.SessionEvents
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.authSettings

/**
 * What an instance holds of the sessions in its memory: a session that ended — renewed, signed out, revoked, expired,
 * or ended on another instance — is no longer answered from the copy held here, and the other instances are told.
 */
class SessionCacheTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-session-cache")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val SECRET = "session-cache-test-secret-0123456789"
    }

    /**
     * A clock the test moves. It starts at the real time, on a whole second: a session's access token is checked
     * against the real time when the session is read, and the database keeps instants to the microsecond.
     */
    private class TestClock(var now: Instant = Instant.now().truncatedTo(ChronoUnit.SECONDS)) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
        override fun instant() = now
    }

    /** The events of an instance, kept: what it told the others, and the way to tell it something. */
    private class RecordingEvents : SessionEvents {
        val ended = mutableListOf<String>()
        var tellEnded: (String) -> Unit = {}
        var tellMissed: () -> Unit = {}

        override fun sessionEnded(sessionId: String) {
            ended += sessionId
        }

        override fun userSessionsEnded(userId: Long) {}

        override fun listen(onEnded: (sessionId: String) -> Unit, onUserEnded: (userId: Long) -> Unit, onMissed: () -> Unit) {
            tellEnded = onEnded
            tellMissed = onMissed
        }
    }

    private fun cache(
        clock: Clock = Clock.systemUTC(),
        secret: String = SECRET,
        events: SessionEvents = SessionEvents.LOCAL,
    ) = AccessContextCache(authSettings(secret, NeverScheduled).withEvents(events), clock = clock)

    private fun AccessContextCache.signIn(
        userId: Long = DBReset.JOHN_DOE_ID,
        userName: String = "jdoe",
        roles: Set<String> = setOf("CUSTOMER"),
    ): AccessContext = createSession(storedUser(userId).copy(login = userName, roles = roles))!!

    /** The user as stored now, as a sign-in reads them. */
    private fun storedUser(userId: Long) = StoreAuthUsers().byId(userId)!!

    private fun dsl() = StoreDSLContext.BEAN.get()

    /** The login and roles the user has in the database: a session is made only with what the user is. */
    private fun storeUser(id: Long, login: String, roles: String) {
        dsl().update(EN_USER).set(EN_USER.USERNAME, login).set(EN_USER.ROLES, roles).where(EN_USER.ID.eq(id)).execute()
    }

    private fun isStored(sessionId: String): Boolean =
        dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.SESSION_ID.eq(sessionId)) == 1

    /** What another instance does to the database when it ends a session. */
    private fun deleteRow(sessionId: String) {
        dsl().deleteFrom(EN_USER_SESSION).where(EN_USER_SESSION.SESSION_ID.eq(sessionId)).execute()
    }

    // :: An access token past its time

    @Test
    fun anAccessTokenPastItsTime_answersForNothing_butTheSessionStays_andIsRenewed() {
        val clock = TestClock()
        val cache = cache(clock = clock)
        val session = cache.signIn()
        assertNotNull(cache.getBySessionId(session.sessionId!!))

        // past the access token's time the session answers for nothing, and stays: its refresh token still renews it
        clock.now = clock.now.plus(Duration.ofMinutes(31))
        assertNull(cache.getBySessionId(session.sessionId!!))
        assertTrue(isStored(session.sessionId!!))
        // on another instance, which reads it from the database, the same
        assertNull(cache(clock = clock).getBySessionId(session.sessionId!!))
        assertTrue(isStored(session.sessionId!!))

        val renewed = cache.refresh(session.refreshToken!!)
        assertNotNull(renewed)
        assertNotNull(cache.getBySessionId(renewed.sessionId!!))
    }

    @Test
    fun aCopyPastItsTime_readsTheSessionAgain_whichAnotherInstanceMayHaveRenewed() {
        val clock = TestClock()
        val here = cache(clock = clock)
        val there = cache(clock = clock)
        val session = here.signIn()
        assertNotNull(there.getBySessionId(session.sessionId!!))

        clock.now = clock.now.plus(Duration.ofMinutes(31))
        val renewed = assertNotNull(here.refresh(session.refreshToken!!))

        // the copy the other instance held is past its time; the database has the renewed session
        val read = assertNotNull(there.getBySessionId(session.sessionId!!))
        assertEquals(renewed.refreshToken, read.refreshToken)
    }

    // :: A session is made with what the user is

    @Test
    fun aSessionMadeWithWhatTheUserNoLongerIs_isNotMade() {
        // the user was read, and their roles changed before the session was stored: the change ended the sessions it
        // found, and this one was not there yet
        val cache = cache()
        val jdoe = storedUser(DBReset.JOHN_DOE_ID)
        assertNull(cache.createSession(jdoe.copy(roles = setOf("ADMIN"))))
        assertNull(cache.createSession(jdoe.copy(login = "another-login")))
        val anotherPassword = jdoe.copy(verifier = "SCRAM-SHA-256\$4096:another")
        assertNull(cache.createSession(anotherPassword), "nor with another password")
        assertEquals(0, dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.JOHN_DOE_ID)))
        assertEquals(0, cache.liveSessions)
    }

    @Test
    fun aRenewalThatFailsToStoreItself_leavesTheSessionAsItWas_toBeRenewedAgain() {
        val cache = cache()
        val first = cache.signIn()
        // the database fails once, as the renewal is stored
        var failed = false
        withListener(object : org.jooq.ExecuteListener {
            override fun executeStart(ctx: org.jooq.ExecuteContext) {
                if (!failed && ctx.query() is org.jooq.Update<*> && ctx.query().toString().contains("EN_USER_SESSION", ignoreCase = true)) {
                    failed = true
                    throw org.jooq.exception.DataAccessException("the database is away")
                }
            }
        }) {
            assertFailsWith<RuntimeException> { cache.refresh(first.refreshToken) }
        }
        assertTrue(failed)

        assertNotNull(cache.refresh(first.refreshToken), "the token was not spent by the renewal that failed")
    }

    private fun withListener(listener: org.jooq.ExecuteListener, block: () -> Unit) {
        val configuration = dsl().configuration()
        val before = configuration.executeListenerProviders()
        configuration.set(*before, org.jooq.impl.DefaultExecuteListenerProvider(listener))
        try {
            block()
        } finally {
            configuration.set(*before)
        }
    }

    @Test
    fun signingOut_whileACallReadsTheSession_doesNotPutItBack() {
        val cache = cache()
        val session = cache.signIn()
        // a call on its way reads the session from the database just before its row goes
        var read: AccessContext? = null
        val listener = object : org.jooq.ExecuteListener {
            override fun executeStart(ctx: org.jooq.ExecuteContext) {
                if (read == null && ctx.query() is org.jooq.Delete<*> && ctx.query().toString().contains("EN_USER_SESSION", ignoreCase = true)) {
                    read = cache.getBySessionId(session.sessionId)
                }
            }
        }
        withListener(listener) { cache.removeByRefreshToken(session.refreshToken) }
        assertNotNull(read, "the read happened while the row was still there")
        assertNull(cache.getBySessionId(session.sessionId), "answered from memory, with no row, until the token expired")
    }

    // :: Renewal

    @Test
    fun aRenewal_keepsTheSession_withANewRefreshToken_andSpendsTheOldOne() {
        val cache = cache()
        val first = cache.signIn()

        val second = assertNotNull(cache.refresh(first.refreshToken))

        assertEquals(first.sessionId, second.sessionId, "the same session: calls under way with its access token go on")
        assertNotEquals(first.refreshToken, second.refreshToken)
        assertEquals(second.refreshToken, cache.getBySessionId(second.sessionId)?.refreshToken)
        assertEquals(second.refreshToken, dsl().select(EN_USER_SESSION.REFRESH_TOKEN).from(EN_USER_SESSION)
            .where(EN_USER_SESSION.SESSION_ID.eq(first.sessionId)).fetchOne()?.value1(), "stored, in one row")
        assertNull(cache.refresh(first.refreshToken), "and the old refresh token is spent")
    }

    @Test
    fun aRenewal_carriesTheLoginAndTheRolesStoredNow_andTheUsersIntentSecret() {
        val cache = cache()
        // signed in when the user had another login and other roles
        storeUser(id = DBReset.ADMIN_ID, login = "the-login-before", roles = "CUSTOMER")
        val first = cache.signIn(
            userId = DBReset.ADMIN_ID,
            userName = "the-login-before",
            roles = setOf("CUSTOMER"),
        )
        storeUser(id = DBReset.ADMIN_ID, login = "admin", roles = "ADMIN")

        val second = assertNotNull(cache.refresh(first.refreshToken))

        assertEquals(DBReset.ADMIN_ID, second.userId)
        assertEquals("admin", second.userName)
        assertEquals(setOf("ADMIN"), second.roles)

        // on an instance that knows the session only from the database, the same
        val third = assertNotNull(cache().refresh(second.refreshToken))
        assertEquals("admin", third.userName)
    }

    @Test
    fun aRenewalOfAUserWhoIsGone_endsTheSessionHeldHere() {
        runBlocking {
            val temp = User().apply {
                userName = "temp"
                password = PasswordVerifiers.fromPassword("t3mp")
                name = "Temp"
                roles = "CUSTOMER"
            }
            assertTrue(env.userRepo.insert(temp))
            val cache = cache()
            val session = cache.signIn(
                userId = temp.id!!,
                userName = "temp",
            )

            // deleted in the server's process: nobody told this cache
            assertEquals(1, env.userRepo.delete(UserCriteria().withUserId(temp.id)))

            assertNull(cache.refresh(session.refreshToken))
            assertNull(cache.getBySessionId(session.sessionId), "the copy in memory went with the refusal")
        }
    }

    // :: Sign-out

    @Test
    fun signingOut_endsTheSession_inMemoryAndInTheDatabase() {
        val cache = cache()
        val session = cache.signIn()
        val other = cache.signIn(
            userId = DBReset.JANE_ROE_ID,
            userName = "jroe",
        )

        assertTrue(cache.removeByRefreshToken(session.refreshToken))

        assertNull(cache.getBySessionId(session.sessionId), "its access token stops working at once")
        assertFalse(isStored(session.sessionId))
        assertNull(cache.refresh(session.refreshToken))
        assertNotNull(cache.getBySessionId(other.sessionId), "another session goes on")
    }

    @Test
    fun signingOutWithATokenNoSessionHas_endsNothing() {
        val cache = cache()
        val session = cache.signIn()

        assertFalse(cache.removeByRefreshToken("a-token-no-session-has"))

        assertNotNull(cache.getBySessionId(session.sessionId))
        assertTrue(isStored(session.sessionId))
    }

    @Test
    fun aTokenSpentOnAnotherInstance_signedOutHere_isLetGoOfHere() {
        val here = cache()
        val there = cache()
        val first = here.signIn()
        val renewed = assertNotNull(there.refresh(first.refreshToken))
        // nothing tells this instance (no events between them): it still answers from its copy
        assertEquals(first.refreshToken, here.getBySessionId(first.sessionId)?.refreshToken)

        assertFalse(here.removeByRefreshToken(first.refreshToken), "the token is no session's current one")

        assertEquals(renewed.refreshToken, here.getBySessionId(first.sessionId)?.refreshToken,
            "the older copy held here went: the session is read again, as renewed there")
    }

    @Test
    fun aSessionThisServerCannotRead_stillEndsWhenSignedOut() {
        val session = cache().signIn()
        // stored in an older form: permissions in place of role names
        dsl().update(EN_USER_SESSION).set(EN_USER_SESSION.ROLES, "product:read,purchase:insert")
            .where(EN_USER_SESSION.SESSION_ID.eq(session.sessionId)).execute()
        val restarted = cache()
        assertNull(restarted.getBySessionId(session.sessionId))

        restarted.removeByRefreshToken(session.refreshToken)

        assertFalse(isStored(session.sessionId))
    }

    // :: Every session of a user

    @Test
    fun endingAUsersSessions_endsTheOnesHeldHere_andTheOnesOnlyInTheDatabase_andNoOneElses() {
        val events = RecordingEvents()
        val here = cache(events = events)
        val held = here.signIn()
        val madeElsewhere = cache().signIn()
        // its row is gone already (the caller's transaction deleted it), but this instance still holds it
        val onlyInMemory = here.signIn()
        deleteRow(onlyInMemory.sessionId)
        val ofAnotherUser = here.signIn(
            userId = DBReset.JANE_ROE_ID,
            userName = "jroe",
        )

        val ended = here.endSessionsOf(DBReset.JOHN_DOE_ID)

        assertEquals(setOf(held.sessionId, madeElsewhere.sessionId, onlyInMemory.sessionId), ended)
        assertNull(here.getBySessionId(held.sessionId))
        assertNull(here.getBySessionId(onlyInMemory.sessionId))
        assertFalse(isStored(held.sessionId))
        assertFalse(isStored(madeElsewhere.sessionId))
        assertEquals(ended, events.ended.toSet(), "the other instances are told of each one")
        assertNotNull(here.getBySessionId(ofAnotherUser.sessionId), "another user's session goes on")
        assertTrue(isStored(ofAnotherUser.sessionId))
    }

    @Test
    fun endingTheSessionsOfAUserWithoutAny_endsNothing() {
        val events = RecordingEvents()
        val here = cache(events = events)
        val session = here.signIn()

        assertEquals(emptySet(), here.endSessionsOf(DBReset.JANE_ROE_ID))

        assertTrue(events.ended.isEmpty())
        assertNotNull(here.getBySessionId(session.sessionId))
    }

    // :: Expiry

    @Test
    fun evictExpired_letsGoOfASession_onlyOnceItsRefreshTokenCanNoLongerBeUsed() {
        val clock = TestClock()
        val start = clock.now
        val cache = cache(clock)
        val old = cache.signIn()
        clock.now = start.plus(Duration.ofDays(1))
        val recent = cache.signIn(
            userId = DBReset.JANE_ROE_ID,
            userName = "jroe",
        )
        assertEquals(2, cache.liveSessions)

        // the last instant of the old one's window: 30 minutes of access token, then 7 days
        clock.now = start.plus(Duration.ofMinutes(30)).plus(Duration.ofDays(7))
        cache.evictExpired()
        assertEquals(2, cache.liveSessions)
        assertTrue(isStored(old.sessionId))

        clock.now = clock.now.plusSeconds(1)
        cache.evictExpired()
        assertEquals(1, cache.liveSessions, "gone from memory")
        assertFalse(isStored(old.sessionId), "and from the database")
        assertTrue(isStored(recent.sessionId), "the one still inside its window stays")
        assertNotNull(cache.refresh(recent.refreshToken))
    }

    // :: What the other instances say, and are told

    @Test
    fun aSessionEndedOnAnotherInstance_isLetGoOfHere_whenThisOneIsTold() {
        val events = RecordingEvents()
        val here = cache(events = events)
        val session = here.signIn()
        val untouched = here.signIn()
        deleteRow(session.sessionId)
        assertNotNull(here.getBySessionId(session.sessionId), "until told, the copy held here answers")

        events.tellEnded(session.sessionId)

        assertNull(here.getBySessionId(session.sessionId))
        assertEquals(1, here.liveSessions)
        assertNotNull(here.getBySessionId(untouched.sessionId))
    }

    @Test
    fun afterMissedNotices_nothingHeldInMemoryIsTrusted() {
        val events = RecordingEvents()
        val here = cache(events = events)
        val endedElsewhere = here.signIn()
        val alive = here.signIn()
        deleteRow(endedElsewhere.sessionId)

        events.tellMissed()

        assertEquals(0, here.liveSessions)
        assertNull(here.getBySessionId(endedElsewhere.sessionId))
        assertNotNull(here.getBySessionId(alive.sessionId), "a session still stored is read again")
    }

    @Test
    fun theOtherInstancesAreTold_ofTheSessionARenewalReplaces_andOfASignOut() {
        val events = RecordingEvents()
        val here = cache(events = events)
        val first = here.signIn()
        assertTrue(events.ended.isEmpty(), "a new session ends none")

        val second = assertNotNull(here.refresh(first.refreshToken))
        assertEquals(listOf(first.sessionId), events.ended)

        assertNull(here.refresh(first.refreshToken))
        assertEquals(listOf(first.sessionId), events.ended, "a renewal that is refused ends no session")

        here.removeByRefreshToken(second.refreshToken)
        assertEquals(listOf(first.sessionId, second.sessionId), events.ended)
    }

    // :: What is stored

    @Test
    fun aSessionReadFromTheDatabase_isTheOneThatWasStored() {
        val clock = TestClock()
        storeUser(id = DBReset.ADMIN_ID, login = "admin", roles = "ADMIN,MANAGER")
        val session = cache(clock).signIn(
            userId = DBReset.ADMIN_ID,
            userName = "admin",
            roles = setOf("ADMIN", "MANAGER"),
        )

        val restored = assertNotNull(cache().getBySessionId(session.sessionId))

        assertEquals(session.sessionId, restored.sessionId)
        assertEquals(DBReset.ADMIN_ID, restored.userId)
        assertEquals("admin", restored.userName)
        assertEquals(setOf("ADMIN", "MANAGER"), restored.roles)
        assertEquals(clock.now.plus(Duration.ofMinutes(30)), restored.expiresAt)
        assertEquals(session.refreshToken, restored.refreshToken)
    }

    @Test
    fun aRenewedSessionReadFromTheDatabase_hasTheLoginAndRolesTheRenewalRead() {
        storeUser(id = DBReset.ADMIN_ID, login = "admin", roles = "ADMIN")
        val here = cache()
        val session = here.signIn(userId = DBReset.ADMIN_ID, userName = "admin", roles = setOf("ADMIN"))

        // the user changed in the database without ending the session (as an instance that missed the notice sees it)
        storeUser(id = DBReset.ADMIN_ID, login = "the-admin", roles = "ADMIN,MANAGER")
        try {
            val renewed = assertNotNull(here.refresh(session.refreshToken!!))
            assertEquals(session.sessionId, renewed.sessionId)

            // another instance reads the session from the database: with what the renewal read, not what the sign-in did
            val restored = assertNotNull(cache().getBySessionId(session.sessionId))
            assertEquals("the-admin", restored.userName)
            assertEquals(setOf("ADMIN", "MANAGER"), restored.roles)
            assertEquals(renewed.refreshToken, restored.refreshToken)
        } finally {
            storeUser(id = DBReset.ADMIN_ID, login = "admin", roles = "ADMIN")
        }
    }

    @Test
    fun aSessionWithoutRoles_isRestoredWithoutRoles() {
        storeUser(id = DBReset.JOHN_DOE_ID, login = "jdoe", roles = "")
        val session = cache().signIn(roles = emptySet())

        val restored = assertNotNull(cache().getBySessionId(session.sessionId))

        assertEquals(emptySet(), restored.roles)
    }

    @Test
    fun aSessionStoredInAnOlderForm_isNotRestored() {
        val t = EN_USER_SESSION
        val withPermissions = cache().signIn()
        dsl().update(t).set(t.ROLES, "product:read,purchase:insert")
            .where(t.SESSION_ID.eq(withPermissions.sessionId)).execute()

        // an instance that does not have it in memory
        val restarted = cache()
        assertNull(restarted.getBySessionId(withPermissions.sessionId), "permissions in place of role names")
        assertNull(restarted.refresh(withPermissions.refreshToken))
    }

    // :: The intent signing secret

    @Test
    fun theIntentSecret_isOnePerUser_andTheSameOnEveryInstance() {
        val store = IntentSecretStore()

        val first = store.getOrCreate(DBReset.JOHN_DOE_ID)

        assertTrue(first.isNotEmpty())
        assertEquals(first, store.getOrCreate(DBReset.JOHN_DOE_ID), "asked again")
        assertEquals(first, IntentSecretStore().getOrCreate(DBReset.JOHN_DOE_ID), "read by an instance that never made it")
        assertNotEquals(first, store.getOrCreate(DBReset.JANE_ROE_ID))
    }
}
