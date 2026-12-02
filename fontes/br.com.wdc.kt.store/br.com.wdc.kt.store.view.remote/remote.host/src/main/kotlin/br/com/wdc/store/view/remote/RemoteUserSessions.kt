package br.com.wdc.store.view.remote

import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl

/**
 * Makes the remote views follow their user: when a user's sessions are ended — the password, the roles or the login
 * changed, or the user was deleted —, every remote view signed in as that user on this instance is signed out, as a
 * client app is when the server refuses its session.
 *
 * A remote view's presenters run here, with the user they signed in and the server's own repositories: there is no
 * token for the server to refuse, so nothing else would end them. The authentication service says whose sessions
 * ended, on this instance or on another ([AuthenticationServiceImpl.onUserSessionsEnded]); each application is then
 * asked, as an action of its own, to sign that user out ([RemoteRootPresenter.signOutUser]).
 *
 * When notices of the other instances may have been missed, nobody knows whose sessions ended meanwhile: each
 * application checks its user against the database ([RemoteRootPresenter.signOutUserIfChanged]).
 */
class RemoteUserSessions(private val registry: RemoteApplicationRegistry = RemoteRootPresenter.REGISTRY) {

    /** Listens to [auth] from now on. Closing the result stops it. */
    fun follow(auth: AuthenticationServiceImpl): AutoCloseable {
        val ended = auth.onUserSessionsEnded(::userSessionsEnded)
        val missed = auth.onNoticesMissed(::noticesMissed)
        return AutoCloseable {
            ended.close()
            missed.close()
        }
    }

    /**
     * The sessions of [userId] were ended. Every application is asked, not only the ones that show that user now: one
     * in the middle of its sign-in answers after it, as whoever it then is.
     */
    fun userSessionsEnded(userId: Long) {
        for (app in registry.applications()) {
            (app as? RemoteRootPresenter)?.signOutUser(userId)
        }
    }

    /** Notices may have been missed: every application checks the user it has. */
    fun noticesMissed() {
        for (app in registry.applications()) {
            (app as? RemoteRootPresenter)?.signOutUserIfChanged()
        }
    }
}
