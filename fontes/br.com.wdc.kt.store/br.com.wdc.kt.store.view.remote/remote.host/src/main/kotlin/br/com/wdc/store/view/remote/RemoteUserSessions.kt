package br.com.wdc.store.view.remote

import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl

/**
 * Makes the remote views follow their user: when a user's sessions are ended — the password, the roles or the login
 * changed, or the user was deleted —, every remote view signed in as that user on this instance is signed out, as a
 * client app is when the server refuses its session.
 *
 * A remote view's presenters run here, and hold an API session like any client: its next action would be refused,
 * but a page left open would go on showing the user until then. The authentication service says whose sessions
 * ended, on this instance or on another ([AuthenticationServiceImpl.onUserSessionsEnded]); each application is then
 * asked, as an action of its own, to check that its session still stands ([RemoteRootPresenter.signOutUser]).
 *
 * When notices of the other instances may have been missed, nobody knows whose sessions ended meanwhile: each
 * application checks its session ([RemoteRootPresenter.signOutUserIfChanged]).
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
