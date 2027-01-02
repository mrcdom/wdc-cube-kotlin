package br.com.wdc.framework.cube.session

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.SignOut
import br.com.wdc.framework.api.session.UserSession
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubePlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
 * Once the application is released ([release]) its session is closed and ends on the server, and a session that opens
 * after that (a sign-in under way) is signed out as it opens, with the persistent sign-in it made; the persistent
 * sign-in the client keeps stays, for the next run.
 *
 * @param places the application's places, as in [CubeApplication]
 * @param tokenKey the key the persistent token is kept under, in the client's secure persistent storage
 */
abstract class SessionApplication(places: List<CubePlace>, private val tokenKey: String) : CubeApplication(places) {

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
     * calling skips it, a delivery's included. Any other failure is the caller's, as it came. A hook that fails
     * meanwhile ([sessionEnded], [userRenewed]) is told to [alertUnexpectedError]: the caller is still answered what its
     * action answered.
     */
    val actions: ActionRunner = object : ActionRunner {
        override suspend fun <O> run(action: ApiAction<O>): O = guarded(action) { runner.run(action) }

        override suspend fun <O, R> run(action: ApiAction.Reporting<O, R>, progress: ProgressSink<R>): O =
            guarded(action) { runner.run(action, progress) }
    }

    /** The session of the application's API: the tokens every action that is not public carries. */
    val session: UserSession = UserSession { runner }.also { session ->
        session.onRenewed = { renewed -> runAction { renewed(renewed) } }
    }

    /** The user signed in; `null` when there is none. */
    var user: SessionUser? = null
        private set

    /** Where the persistent token of the last sign-in is kept: ciphered at rest, across runs. */
    private val tokenStore get() = clientPersistentStore().secure()

    /** Whether the persistent token was tried already: once per run. */
    private var resumeTried = false

    /**
     * The sign-out a [release] started, to wait for before the process ends (a desktop waits for it when its window
     * closes); `null` while the application lives, or if it was released with no session.
     */
    var releaseSignOut: Job? = null
        private set

    /**
     * The application is gone for good: its session is closed ([UserSession.close]), and ends on the server too,
     * instead of staying good until it expires. The persistent sign-in stays: it is kept on the client, which opens a
     * new session with it on the next run. The session is closed first, so that what the application still does on
     * its way out touches neither the persistent sign-in nor what the client keeps; the sign-out on the server starts
     * here, off this application's actions, which end with it ([releaseSignOutScope]), and the presenters are released
     * at once; a host that ends the process waits for it ([releaseSignOut]). Once: a second call only releases what
     * is left.
     */
    override fun release() {
        session.close()?.let { signOut -> releaseSignOut = releaseSignOutScope().launch { signOut() } }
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
     * when there is one, for the next runs; then [sessionStarted]. Once the application was released, it keeps
     * nothing, and the persistent sign-in of [persistentToken] ends on the server ([endLate]).
     *
     * @param user who signed in, as the session's start says ([SignedIn.user])
     * @param persistentToken the token of the persistent sign-in a new sign-in made ([SignedIn.persistentToken]);
     *   `null` for a resume, which keeps the one it resumed with
     */
    open suspend fun startSession(user: SessionUser, persistentToken: String?) {
        if (session.isClosed) return endLate(persistentToken)
        persistentToken?.let { tokenStore.set(tokenKey, it) }
        this.user = user
        sessionStarted(user)
        // released meanwhile, on the host's thread, before this was kept: no one is left to keep it either
        if (session.isClosed) {
            this.user = null
            if (persistentToken != null) tokenStore.remove(tokenKey)
            sessionEnded(SessionEnd.UNDONE)
            endLate(persistentToken)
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
        val resumed = try {
            session.resume(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The session could not be resumed: {}", e.message)
            return
        }
        if (resumed == null) {
            LOG.info("The persistent token is no longer good")
            tokenStore.remove(tokenKey)
            return
        }
        startSession(resumed, null)
        LOG.info("Session resumed for user: {}", resumed.id)
    }

    /**
     * Undoes a sign-in whose first screen could not open: the user is forgotten, then [sessionEnded], then the server
     * ends the session and the persistent sign-in, and the client forgets its token. Once the application was
     * released, the session ended with it: the user is only forgotten, the application is told nothing (it has no
     * presenters left to hear it), and what the client keeps stays, for the next run.
     */
    suspend fun undoSignIn() {
        user = null
        if (session.isClosed) return
        try {
            sessionEnded(SessionEnd.UNDONE)
        } finally {
            forgetPersistentSignIn()
        }
    }

    /**
     * The user signs out: the user is forgotten, then [sessionEnded], so the screen never waits for a server that may
     * not answer; then the server ends the session and the persistent sign-in, and the client forgets its token.
     */
    suspend fun endSession() {
        user = null
        try {
            sessionEnded(SessionEnd.SIGNED_OUT)
        } finally {
            forgetPersistentSignIn()
        }
    }

    /**
     * The server would not take the session an action was refused with ([UserSession.renew]): the user is forgotten,
     * with the persistent token, which ends on the server too; then [sessionEnded] (where the application goes to its
     * login, saying why). Run it in a turn of the actions. Nothing happens without a user, or once the application was
     * released: the session is gone already, and the persistent sign-in stays, for the next run.
     */
    suspend fun sessionLost() {
        val lost = user
        if (lost == null || session.isClosed) return
        LOG.info("The session of user {} was lost", lost.id)
        user = null
        try {
            // the persistent sign-in goes with it on the server too: forgotten here, it must not stay good there
            forgetPersistentSignIn()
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

    /**
     * Whether [caught] is the refusal of a session the server ended (`api.SESSION_EXPIRED`, the first [ApiException]
     * among its causes), already lost here: [actions] loses the session ([sessionLost]) before such a refusal reaches
     * its caller. For [alertUnexpectedError], which then shows nothing else: the user is on the way to the login.
     */
    protected fun endedTheSession(caught: Throwable): Boolean {
        val refused = generateSequence(caught) { it.cause }.filterIsInstance<ApiException>().firstOrNull()
        return refused?.error == Api.Error.SESSION_EXPIRED && user == null
    }

    private suspend fun <O> guarded(action: ApiAction<O>, run: suspend () -> O): O = try {
        run()
    } catch (refused: ApiException) {
        // what the user's state changes, it changes in a turn of the actions: a load off the turn calls here too
        if (refused.error == Api.Error.SESSION_EXPIRED && !action.contract.public) {
            tellingFailure("After the session was lost") { runAction { sessionLost() } }
        }
        throw refused
    }

    /** Runs a hook in the middle of an action of someone else, whose answer its failure must not replace: it is told. */
    private suspend fun tellingFailure(whenItFailed: String, hook: suspend () -> Unit) {
        try {
            hook()
        } catch (failed: Exception) {
            // a cancellation is the caller's only when the caller was cancelled: a timeout of the hook's own is a failure
            currentCoroutineContext().ensureActive()
            alertUnexpectedError(LOG, whenItFailed, failed)
        }
    }

    // :: Hooks

    /**
     * The session started or was resumed, for [user]: where the application reads, with actions of its own, what it
     * keeps of the user beyond the session's answer. Nothing unless overridden.
     */
    protected open suspend fun sessionStarted(user: SessionUser) {}

    /**
     * The session ended, as [how] says; [user] is already `null`. It runs in the turn of what ended the session, so a
     * session lost may go to the login right here. [SessionEnd.UNDONE] may come once the application is released, with
     * no screen left to go to. Nothing unless overridden.
     */
    protected open suspend fun sessionEnded(how: SessionEnd) {}

    /**
     * A renewal of the session answered [user], the one signed in, with the name and the roles they have now: in a
     * turn of the application's actions, after [SessionApplication.user] took it. The call that asked for the renewal
     * waits for it, then goes on with the new session, even when this fails: a navigation is better launched
     * ([launchNavigation]), to run after that call. Nothing unless overridden.
     */
    protected open suspend fun userRenewed(user: SessionUser) {}

    // :: Internals

    /**
     * The user a renewal answered becomes the application's, only when it is the signed-in user: a session replaced
     * meanwhile (another user's sign-in) does not touch it.
     */
    private suspend fun renewed(renewed: SessionUser) {
        val current = user ?: return
        if (current.id != renewed.id) return
        user = renewed
        tellingFailure("After the session was renewed") { userRenewed(renewed) }
    }

    /** Forgets the persistent token here, and ends the session with it on the server ([UserSession.signOut]). */
    private suspend fun forgetPersistentSignIn() {
        tokenStore.remove(tokenKey)
        session.signOut()
    }

    /**
     * A session that started after the application was released: the session ended with it, and no client is left to
     * keep the persistent sign-in a new sign-in made ([persistentToken]), so it ends on the server too, after the
     * sign-out the release started. A resume makes none, and the client keeps the token it resumed with.
     */
    private fun endLate(persistentToken: String?) {
        if (persistentToken == null) return
        val before = releaseSignOut
        releaseSignOut = releaseSignOutScope().launch {
            before?.join()
            try {
                runner.run(SignOut(null, persistentToken))
            } catch (e: CancellationException) {
                throw e
            } catch (failed: Exception) {
                LOG.warn("The persistent sign-in could not be ended on the server: {}", failed.message)
            }
        }
    }

    companion object {
        private val LOG = Log.getLogger("SessionApplication")

        /** Where the sign-outs of released applications run: they outlive the application's own scope. */
        private val RELEASE_SIGN_OUTS = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
