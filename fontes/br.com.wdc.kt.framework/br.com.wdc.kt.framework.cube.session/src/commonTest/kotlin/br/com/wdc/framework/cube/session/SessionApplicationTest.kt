package br.com.wdc.framework.cube.session

import br.com.wdc.framework.api.ActionAnswer
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.session.SessionRenew
import br.com.wdc.framework.api.session.SessionResume
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.SignOut
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubePlace
import br.com.wdc.framework.cube.EmptyScope
import br.com.wdc.framework.cube.test.TestHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout

/** The cycle of a session: what the application keeps, what the client keeps, what the server is told, the hooks. */
class SessionApplicationTest {

    private class Root(app: App) : AbstractCubePresenter<App, EmptyScope>(app, EmptyScope())

    /** An action that needs a session, which the server refuses for it, as for a session it no longer has. */
    private class NotesQuery : ApiAction<Unit> {
        override val contract get() = Contract

        companion object Contract : ActionContract<NotesQuery, Unit, Unit>(
            HttpMethod.GET, "/notes", "note", "The user's notes", ActionAnswer.none(),
        ) {
            override fun write(request: ActionRequest, action: NotesQuery) {}

            override fun read(request: ActionRequest) = NotesQuery()

            override fun outcome(reply: ApiReply<Unit>) {}
        }
    }

    /**
     * The server: answers a resume with the user, or refuses it; refuses [NotesQuery] as for a session it no longer
     * has; records each action by its name.
     */
    private class Server : ActionRunner {
        var tokenGood = true
        val calls = ArrayList<String>()

        /** Run as the server takes a sign-out, before it answers. */
        var onSignOut: () -> Unit = {}

        @Suppress("UNCHECKED_CAST")
        override suspend fun <O> run(action: ApiAction<O>): O {
            calls += action::class.simpleName!!
            return when (action) {
                is SessionResume ->
                    if (tokenGood) SessionResume.Outcome(signedIn(), NO_TIME) as O
                    else throw ApiException(SessionStructs.Error.INVALID_CREDENTIALS)
                is SessionRenew -> SessionRenew.Outcome(
                    SignedIn(RENAMED, "access-2", "refresh-2", "2026-12-26T13:00:00Z"), NO_TIME,
                ) as O
                is SignOut -> {
                    onSignOut()
                    SignOut.Outcome(NO_TIME) as O
                }
                is NotesQuery -> throw ApiException(Api.Error.SESSION_EXPIRED)
                else -> throw AssertionError("unexpected $action")
            }
        }
    }

    private class App(server: Server) : SessionApplication(listOf(ROOT), TOKEN_KEY) {
        val host = TestHost(this)
        val hooks = ArrayList<String>()

        /** What [userRenewed] fails with, when it does. */
        var renewedFails: Exception? = null
        val alerts = ArrayList<Throwable>()

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += e
        }

        override val runner: ActionRunner = server

        init {
            useHost(host)
        }

        override suspend fun sessionStarted(user: SessionUser) {
            hooks += "started ${user.name}"
        }

        override suspend fun sessionEnded(how: SessionEnd) {
            hooks += "ended $how" + if (user == null) "" else " with a user"
        }

        override suspend fun userRenewed(user: SessionUser) {
            hooks += "renewed ${user.name} ${user.roles}"
            renewedFails?.let { throw it }
        }

        fun token(): String? = clientPersistentStore().secure().get(TOKEN_KEY)

        fun keepToken(token: String) = clientPersistentStore().secure().set(TOKEN_KEY, token)
    }

    private companion object {
        const val TOKEN_KEY = "auth.token"
        val JDOE = SessionUser(1, "John Doe", listOf("CUSTOMER"))

        /** The same user, as a renewal answers after their name and roles changed. */
        val RENAMED = SessionUser(1, "Johnny Doe", listOf("CUSTOMER", "MANAGER"))
        val NO_TIME = ApiTiming(Duration.ZERO, Duration.ZERO)
        val ROOT = CubePlace.root("root") { app: App -> Root(app) }
        val FRONT = CubePlace.root("front") { app: WithLogin -> Front(app) }
        val LOGIN = FRONT.child("login") { app: WithLogin -> Front(app) }

        fun signedIn(persistentToken: String? = null) =
            SignedIn(JDOE, "access", "refresh", "2026-12-26T12:00:00Z", persistentToken = persistentToken)
    }

    @Test
    fun aSignIn_keepsTheUserAndTheToken_andTellsTheApplication() = runTest {
        val app = App(Server())

        app.startSession(JDOE, "persistent")

        assertEquals(JDOE, app.user)
        assertEquals("persistent", app.token())
        assertEquals(listOf("started John Doe"), app.hooks)
    }

    @Test
    fun theNextRun_resumesWithTheToken_once() = runTest {
        val server = Server()
        val app = App(server)
        app.keepToken("persistent")

        app.resumeSession()
        app.resumeSession()

        assertEquals(JDOE, app.user)
        assertEquals(listOf("SessionResume"), server.calls)
        assertEquals(listOf("started John Doe"), app.hooks)
        assertEquals("persistent", app.token(), "a resume makes no new token: the one it resumed with stays")
    }

    @Test
    fun aTokenNoLongerGood_isForgotten_andNoOneSignsIn() = runTest {
        val server = Server()
        server.tokenGood = false
        val app = App(server)
        app.keepToken("stale")

        app.resumeSession()

        assertNull(app.user)
        assertNull(app.token())
        assertEquals(emptyList(), app.hooks)
    }

    @Test
    fun signingOut_forgetsTheUserAndTheToken_andTellsTheServer() = runTest {
        val server = Server()
        val app = App(server)
        app.keepToken("persistent")
        app.resumeSession()

        app.endSession()

        assertNull(app.user)
        assertNull(app.token())
        assertEquals(listOf("started John Doe", "ended SIGNED_OUT"), app.hooks)
        assertEquals(listOf("SessionResume", "SignOut"), server.calls)
    }

    @Test
    fun signingOut_clearsTheScreenBeforeTheServerIsTold() = runTest {
        val server = Server()
        val app = App(server)
        app.keepToken("persistent")
        app.resumeSession()
        val seenBySignOut = ArrayList<String>()
        server.onSignOut = { seenBySignOut += app.hooks.last() + if (app.user == null) "" else " with a user" }

        app.endSession()

        assertEquals(listOf("ended SIGNED_OUT"), seenBySignOut, "the application was told before the server answered")
    }

    @Test
    fun aRenewal_handsTheApplicationTheUserItAnswered_nameAndRolesAlike() = runTest {
        val app = App(Server())
        app.keepToken("persistent")
        app.resumeSession()

        assertTrue(app.session.renew("access"))

        assertEquals(RENAMED, app.user)
        assertEquals(listOf("started John Doe", "renewed Johnny Doe [CUSTOMER, MANAGER]"), app.hooks)
    }

    @Test
    fun aRenewalWhoseHookFails_isARenewal_andTheFailureIsTold() = runTest {
        val app = App(Server())
        app.keepToken("persistent")
        app.resumeSession()
        val failure = IllegalStateException("the menu could not be drawn")
        app.renewedFails = failure

        assertTrue(app.session.renew("access"))

        assertEquals("access-2", app.session.accessToken)
        assertEquals(RENAMED, app.user)
        assertEquals(listOf<Throwable>(failure), app.alerts)
    }

    @Test
    fun anActionRefusedForTheSession_losesIt_whateverTheWayItIsCalled() = runTest {
        val app = App(Server())
        app.startSession(JDOE, null)

        // straight through the application's actions, not through call
        assertFailsWith<ApiException> { app.actions.run(NotesQuery()) }

        assertNull(app.user)
        assertEquals(listOf("started John Doe", "ended LOST"), app.hooks)
    }

    @Test
    fun aLostSession_endsOnce_andWithoutAUserNothingHappens() = runTest {
        val app = App(Server())
        app.sessionLost()
        app.startSession(JDOE, "persistent")

        app.sessionLost()
        app.sessionLost()

        assertNull(app.user)
        assertNull(app.token())
        assertEquals(listOf("started John Doe", "ended LOST"), app.hooks)
    }

    @Test
    fun onceTheApplicationEnded_anUndoneSignIn_keepsWhatTheClientKeeps() = runTest {
        val app = App(Server())
        app.startSession(JDOE, "persistent")

        app.release()
        app.undoSignIn()

        assertEquals("persistent", app.token(), "the persistent sign-in stays, for the next run")
        assertEquals(listOf("started John Doe"), app.hooks, "the application is gone: nothing more is told to it")
    }

    @Test
    fun aSignInThatOpensAfterTheRelease_isSignedOutAsItOpens_withTheTokenItMade() = runTest {
        val server = Server()
        val app = App(server)
        app.release()

        app.startSession(JDOE, "made-now")
        app.releaseSignOut?.join()

        assertNull(app.user)
        assertNull(app.token(), "no client is left to keep it")
        assertEquals(emptyList(), app.hooks)
        assertEquals(listOf("SignOut"), server.calls)
    }

    private class Front(app: WithLogin) : AbstractCubePresenter<WithLogin, EmptyScope>(app, EmptyScope())

    /** Goes to the login as the session is lost, in the hook itself. */
    private class WithLogin(server: Server) : SessionApplication(listOf(FRONT, LOGIN), TOKEN_KEY) {
        override val runner: ActionRunner = server

        init {
            useHost(TestHost(this))
        }

        val atLogin: Boolean get() = presenterAt(LOGIN) != null

        override suspend fun sessionEnded(how: SessionEnd) {
            if (breaks) throw IllegalStateException("the login would not open")
            if (stalls) withTimeout(10) { awaitCancellation() }
            if (how == SessionEnd.LOST) flip(LOGIN)
        }

        var breaks = false
        var stalls = false
        val alerts = ArrayList<String>()

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += "$message: ${e.message}"
        }
    }

    @Test
    fun aHookThatFails_isTold_andTheCallerIsStillAnsweredTheRefusal() = runTest {
        val app = WithLogin(Server())
        app.startSession(JDOE, null)
        app.breaks = true

        val refused = assertFailsWith<ApiException> { app.call(NotesQuery()) }

        assertEquals(Api.Error.SESSION_EXPIRED, refused.error)
        assertEquals(listOf("After the session was lost: the login would not open"), app.alerts)
    }

    @Test
    fun aHookWhoseOwnTimeoutEnds_failsAsAnyOther() = runTest {
        val app = WithLogin(Server())
        app.startSession(JDOE, null)
        app.stalls = true

        val refused = assertFailsWith<ApiException> { app.call(NotesQuery()) }

        assertEquals(Api.Error.SESSION_EXPIRED, refused.error)
        assertEquals(1, app.alerts.size)
    }

    @Test
    fun aLostSession_goesToTheLogin_fromTheHookItself() = runTest {
        val app = WithLogin(Server())
        app.startSession(JDOE, null)
        assertFalse(app.atLogin)

        assertFailsWith<ApiException> { app.call(NotesQuery()) }

        assertTrue(app.atLogin)
    }
}
