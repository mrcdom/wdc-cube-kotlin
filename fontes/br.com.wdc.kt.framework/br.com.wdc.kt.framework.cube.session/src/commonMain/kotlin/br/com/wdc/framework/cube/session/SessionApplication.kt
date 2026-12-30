package br.com.wdc.framework.cube.session

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.UserSession
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeTreePlace
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * A cube application with a signed-in user: the session of its API ([UserSession]), which every action of its
 * presenters goes with, the user it answers as ([user]), and the persistent sign-in, whose token the client keeps in its
 * secure persistent storage, under the key the application names ([tokenKey]).
 *
 * The cycle: a sign-in starts the session ([startSession]); the next run resumes it with the persistent token
 * ([resumeSession]); a sign-in whose first screen could not open is undone ([undoSignIn]); the user signs out
 * ([endSession]); the server stops taking the session ([sessionLost]). The application adds what is its own in the
 * hooks: [sessionStarted], [sessionEnded], [userRenewed]. What the application keeps of its user beyond the session's
 * answer it reads with an action of its own, in [sessionStarted].
 *
 * Once the application is released ([release]) its session ends on the server, and a session that opens after that (a
 * sign-in under way) is signed out as it opens; the persistent sign-in the client keeps stays, for the next run.
 *
 * @param places the application's places, as in [CubeApplication]
 * @param tokenKey the key the persistent token is kept under, in the client's secure persistent storage
 */
abstract class SessionApplication(places: List<CubeTreePlace>, private val tokenKey: String) : CubeApplication(places) {

    /** How a session ended, for [sessionEnded]. */
    enum class SessionEnd {
        /** A sign-in whose first screen could not open ([undoSignIn]), or one that opened after the release. */
        UNDONE,

        /** The user signed out ([endSession]). */
        SIGNED_OUT,

        /** The server stopped taking the session ([sessionLost]). */
        LOST,
    }

    /**
     * What reaches the actions, for the user [session]'s access token names: in the server's process (a remote view, a
     * desktop application) or over REST (the browser). Each platform gives its own, over [session]: the runner sends
     * its access token and renews it once when it is refused as expired. The presenters run theirs through [actions].
     */
    protected abstract val runner: ActionRunner

    /**
     * What runs the presenters' actions, through [runner]. An action that is not public and is still refused for its
     * session (the server would not renew it, or ended it meanwhile) loses the session ([sessionLost], in a turn of
     * the actions) before the refusal, the [ApiException] `api.SESSION_EXPIRED`, reaches its caller: no way of
     * calling skips it, a delivery's included. Any other failure is the caller's, as it came.
     */
    val actions: ActionRunner = object : ActionRunner {
        override suspend fun <O> run(action: ApiAction<O>): O = guarded(action) { runner.run(action) }

        override suspend fun <O, R> run(action: ApiAction.Reporting<O, R>, progress: ProgressSink<R>): O =
            guarded(action) { runner.run(action, progress) }
    }

    /** The session of the application's API: the tokens every action that is not public carries. */
    val session: UserSession = UserSession { runner }.also { session ->
        session.onRenewed = { runAction { renewed(session) } }
    }

    /** The user signed in; `null` when there is none. */
    var user: SessionUser? = null
        private set

    /** Where the persistent token of the last sign-in is kept: ciphered at rest, across runs. */
    private val tokenStore get() = clientPersistentStore().secure()

    /** Whether the persistent token was tried already: once per run. */
    private var resumeTried = false

    /**
     * Whether [release] ran, on the host's thread. A session that opens after it is signed out as it opens, with the
     * persistent sign-in a new sign-in made ([signOutLate]). Otherwise, what the application still does on its way out
     * touches neither the persistent sign-in nor what the client keeps.
     */
    @Volatile
    private var released = false

    /**
     * The sign-out a [release] started, to wait for before the process ends (a desktop waits for it when its window
     * closes); `null` while the application lives, or if it was released with no session.
     */
    var releaseSignOut: Job? = null
        private set

    /**
     * The application is gone for good: its session ends on the server too, instead of staying good until it expires.
     * The persistent sign-in stays: it is kept on the client, which opens a new session with it on the next run. The
     * sign-out starts here, off this application's actions, which end with it ([releaseSignOutScope]), and the
     * presenters are released at once; a host that ends the process waits for it ([releaseSignOut]). Once: a second
     * call only releases what is left.
     */
    override fun release() {
        if (!released) {
            released = true
            if (session.isOpen) releaseSignOut = releaseSignOutScope().launch { session.signOut() }
        }
        super.release()
    }

    /**
     * Where the sign-out of a released application runs: a scope of its own, since it outlives the application's.
     * A host whose actions run here, on blocking calls (a remote view's), gives one made for them.
     */
    protected open fun releaseSignOutScope(): CoroutineScope = RELEASE_SIGN_OUTS

    // :: Cycle

    /**
     * The user signed in ([UserSession.signIn]), or a session was resumed: keeps who it is, and the persistent token,
     * when there is one, for the next runs; then [sessionStarted]. After the release, it keeps nothing ([signOutLate]).
     */
    open suspend fun startSession(signedIn: SignedIn) {
        if (released) return signOutLate(signedIn)
        signedIn.persistentToken?.let { tokenStore.set(tokenKey, it) }
        user = signedIn.user
        sessionStarted(signedIn.user)
        // released meanwhile, on the host's thread, before this was kept: no one is left to keep it either
        if (released) {
            user = null
            tokenStore.remove(tokenKey)
            sessionEnded(SessionEnd.UNDONE)
            signOutLate(signedIn)
        }
    }

    /**
     * Signs in again with the persistent token of the last sign-in, if one is kept: a new session, for the user as
     * they are now, and the user skips the login. Once per run, and only without a user. A token the server no longer
     * takes is forgotten; a server that cannot be reached keeps it, for the next run, and the application starts
     * without a user. The first navigation does it, and an entry point that needs the session before calls it first.
     */
    suspend fun resumeSession() {
        if (resumeTried || user != null) return
        resumeTried = true
        val token = tokenStore.get(tokenKey)
        if (token.isNullOrBlank()) return
        val signedIn = try {
            session.resume(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The session could not be resumed: {}", e.message)
            return
        }
        if (signedIn == null) {
            LOG.info("The persistent token is no longer good")
            tokenStore.remove(tokenKey)
            return
        }
        startSession(signedIn)
        LOG.info("Session resumed for user: {}", signedIn.user.id)
    }

    /**
     * Undoes a sign-in whose first screen could not open: the server ends the session and the persistent sign-in, and
     * the user is forgotten here and between runs; then [sessionEnded]. Once the application was released, only its
     * session ends, and the persistent sign-in stays, for the next run.
     */
    suspend fun undoSignIn() {
        if (released) return session.signOut()
        try {
            session.signOut(tokenStore.get(tokenKey))
        } finally {
            forgetUser()
            sessionEnded(SessionEnd.UNDONE)
        }
    }

    /**
     * The user signs out: the server ends the session and the persistent sign-in, the client forgets its token, and
     * the user is forgotten; then [sessionEnded].
     */
    suspend fun endSession() {
        session.signOut(tokenStore.get(tokenKey))
        user = null
        tokenStore.remove(tokenKey)
        sessionEnded(SessionEnd.SIGNED_OUT)
    }

    /**
     * The server would not take the session an action was refused with ([UserSession.renew]): the user is forgotten,
     * with the persistent token, which ends on the server too; then [sessionEnded] (where the application goes to its
     * login, saying why). Run it in a turn of the actions. Nothing happens without a user, or once the application was
     * released: the session is gone already, and the persistent sign-in stays, for the next run.
     */
    suspend fun sessionLost() {
        val lost = user
        if (lost == null || released) return
        LOG.info("The session of user {} was lost", lost.id)
        // the persistent sign-in goes with it on the server too: forgotten here, it must not stay good there
        val persistentToken = tokenStore.get(tokenKey)
        forgetUser()
        try {
            if (persistentToken != null) session.signOut(persistentToken)
        } finally {
            sessionEnded(SessionEnd.LOST)
        }
    }

    /** Runs [action] for the session: `actions.run(action)`. */
    suspend fun <O> call(action: ApiAction<O>): O = actions.run(action)

    /**
     * Runs [action], which reports how far it got, handing its reports to [progress]: a delivery's
     * (`Delivery.Progress`), turned into what the presenter shows with [ProgressSink.from].
     */
    suspend fun <O, R> call(action: ApiAction.Reporting<O, R>, progress: ProgressSink<R>): O =
        actions.run(action, progress)

    private suspend fun <O> guarded(action: ApiAction<O>, run: suspend () -> O): O = try {
        run()
    } catch (refused: ApiException) {
        // what the user's state changes, it changes in a turn of the actions: a load off the turn calls here too
        if (refused.error == Api.Error.SESSION_EXPIRED && !action.contract.public) runAction { sessionLost() }
        throw refused
    }

    // :: Hooks

    /**
     * The session started or was resumed, for [user]: where the application reads, with actions of its own, what it
     * keeps of the user beyond the session's answer. Nothing unless overridden.
     */
    protected open suspend fun sessionStarted(user: SessionUser) {}

    /** The session ended, as [how] says; [user] is already `null`. Nothing unless overridden. */
    protected open fun sessionEnded(how: SessionEnd) {}

    /**
     * A renewal of the session answered [user], the one signed in, with the roles they hold now: in a turn of the
     * application's actions, after [SessionApplication.user] took it. Nothing unless overridden.
     */
    protected open fun userRenewed(user: SessionUser) {}

    // :: Internals

    /** Only when it is the signed-in user's: a session replaced meanwhile (another user's sign-in) does not touch it. */
    private fun renewed(session: UserSession) {
        val current = user ?: return
        if (current.id != session.userId) return
        val renewed = current.copy(roles = session.roles.sorted())
        user = renewed
        userRenewed(renewed)
    }

    /**
     * A session that opened after the application was released: nothing will use it, and no client is left to keep
     * the persistent sign-in it made, so both end. Only a new sign-in makes one; a resume makes none, and the client
     * keeps the token it resumed with.
     */
    private fun signOutLate(signedIn: SignedIn) {
        val madeNow = signedIn.persistentToken
        releaseSignOut = releaseSignOutScope().launch { session.signOut(madeNow) }
    }

    /** Forgets who is signed in, the session and the persistent token. */
    private fun forgetUser() {
        user = null
        session.clear()
        tokenStore.remove(tokenKey)
    }

    companion object {
        private val LOG = Log.getLogger("SessionApplication")

        /** Where the sign-outs of released applications run: they outlive the application's own scope. */
        private val RELEASE_SIGN_OUTS = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
