package br.com.wdc.store.test.security

import kotlin.test.assertFailsWith
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.store.persistence.security.AccessContext
import br.com.wdc.store.persistence.security.AccessContextCache
import br.com.wdc.store.persistence.security.IntentSecretStore
import br.com.wdc.store.persistence.security.PasswordVerifiers
import br.com.wdc.store.persistence.security.SessionEvents
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.RegisterExtension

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
    ) = AccessContextCache(
        jwtSecret = secret,
        intentSecretStore = IntentSecretStore(),
        refreshTokenTtlDays = 7,
        clock = clock,
        events = events,
    )

    private fun AccessContextCache.signIn(
        userId: Long = DBReset.FULANO_ID,
        userName: String = "fulano",
        roles: Set<String> = setOf("CUSTOMER"),
    ): AccessContext = createSession(
        userId = userId,
        userName = userName,
        roles = roles,
    )!!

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

        // the token is accepted through the whole second it expires in, and the session expires inside that second:
        // a call that came just then ended the session, refresh token and all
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

    // :: A session is made with what the user is

    @Test
    fun aSessionMadeWithWhatTheUserNoLongerIs_isNotMade() {
        // the user was read, and their roles changed before the session was stored: the change ended the sessions it
        // found, and this one was not there yet
        val cache = cache()
        assertNull(cache.createSession(userId = DBReset.FULANO_ID, userName = "fulano", roles = setOf("ADMIN")))
        assertNull(cache.createSession(userId = DBReset.FULANO_ID, userName = "another-login", roles = setOf("CUSTOMER")))
        assertEquals(0, dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(DBReset.FULANO_ID)))
        assertEquals(0, cache.liveSessions)
    }

    @Test
    fun aRenewalThatFailsToStoreTheNewSession_leavesTheOldOne_toBeRenewedAgain() {
        val cache = cache()
        val first = cache.signIn()
        // the database fails once, as the new session is stored
        var failed = false
        withListener(object : org.jooq.ExecuteListener {
            override fun executeStart(ctx: org.jooq.ExecuteContext) {
                if (!failed && ctx.query() is org.jooq.Insert<*> && ctx.query().toString().contains("EN_USER_SESSION", ignoreCase = true)) {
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
    fun afterARenewal_theOldSessionIsNoLongerAnswered_andTheNewOneIs() {
        val cache = cache()
        val first = cache.signIn()

        val second = assertNotNull(cache.refresh(first.refreshToken))

        assertNotEquals(first.sessionId, second.sessionId)
        assertNotEquals(first.refreshToken, second.refreshToken)
        assertNull(cache.getBySessionId(first.sessionId), "the access token of the old session stops working at once")
        assertEquals(second.sessionId, cache.getBySessionId(second.sessionId)?.sessionId)
        assertNull(cache.refresh(first.refreshToken), "and its refresh token is spent")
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
        assertTrue(first.intentSignSecret.isNotEmpty())
        assertEquals(first.intentSignSecret, second.intentSignSecret, "the secret is the user's, not the session's")

        // on an instance that knows the session only from the database, the same
        val third = assertNotNull(cache().refresh(second.refreshToken))
        assertEquals("admin", third.userName)
        assertEquals(first.intentSignSecret, third.intentSignSecret)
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
            userId = DBReset.BEOTRANO_ID,
            userName = "beotrano",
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
        assertNotNull(there.refresh(first.refreshToken))
        // nothing tells this instance (no events between them): it still answers from its copy
        assertNotNull(here.getBySessionId(first.sessionId))

        assertFalse(here.removeByRefreshToken(first.refreshToken), "the token is no session's current one")

        assertNull(here.getBySessionId(first.sessionId), "the older copy held here went")
    }

    @Test
    fun aSessionThisServerCannotRead_stillEndsWhenSignedOut() {
        val session = cache().signIn()
        val withAnotherSecret = cache(secret = "another-secret-0123456789-0123456789")
        assertNull(withAnotherSecret.getBySessionId(session.sessionId))

        withAnotherSecret.removeByRefreshToken(session.refreshToken)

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
            userId = DBReset.BEOTRANO_ID,
            userName = "beotrano",
        )

        val ended = here.endSessionsOf(DBReset.FULANO_ID)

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

        assertEquals(emptySet(), here.endSessionsOf(DBReset.BEOTRANO_ID))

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
            userId = DBReset.BEOTRANO_ID,
            userName = "beotrano",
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
        assertEquals(session.publicKeyBase64, restored.publicKeyBase64)
        assertEquals(session.intentSignSecret, restored.intentSignSecret)
    }

    @Test
    fun aSessionWithoutRoles_isRestoredWithoutRoles() {
        storeUser(id = DBReset.FULANO_ID, login = "fulano", roles = "")
        val session = cache().signIn(roles = emptySet())

        val restored = assertNotNull(cache().getBySessionId(session.sessionId))

        assertEquals(emptySet(), restored.roles)
    }

    @Test
    fun aSessionStoredInAnOlderForm_isNotRestored() {
        val t = EN_USER_SESSION
        val withPermissions = cache().signIn()
        dsl().update(t).set(t.PERMISSIONS, "product:read,purchase:insert")
            .where(t.SESSION_ID.eq(withPermissions.sessionId)).execute()
        val keyInTheClear = cache().signIn()
        dsl().update(t).set(t.RSA_PRIVATE_KEY, Base64.getEncoder().encodeToString(keyInTheClear.rsaKeyPair.private.encoded))
            .where(t.SESSION_ID.eq(keyInTheClear.sessionId)).execute()
        val keyDamaged = cache().signIn()
        dsl().update(t).set(t.RSA_PRIVATE_KEY, "v1:this is not Base64")
            .where(t.SESSION_ID.eq(keyDamaged.sessionId)).execute()

        // an instance that has none of them in memory
        val restarted = cache()
        assertNull(restarted.getBySessionId(withPermissions.sessionId), "permissions in place of role names")
        assertNull(restarted.refresh(withPermissions.refreshToken))
        assertNull(restarted.getBySessionId(keyInTheClear.sessionId), "a private key that was not encrypted")
        assertNull(restarted.getBySessionId(keyDamaged.sessionId), "a private key that cannot be read")
    }

    // :: The intent signing secret

    @Test
    fun theIntentSecret_isOnePerUser_andTheSameOnEveryInstance() {
        val store = IntentSecretStore()

        val first = store.getOrCreate(DBReset.FULANO_ID)

        assertTrue(first.isNotEmpty())
        assertEquals(first, store.getOrCreate(DBReset.FULANO_ID), "asked again")
        assertEquals(first, IntentSecretStore().getOrCreate(DBReset.FULANO_ID), "read by an instance that never made it")
        assertNotEquals(first, store.getOrCreate(DBReset.BEOTRANO_ID))
    }
}
