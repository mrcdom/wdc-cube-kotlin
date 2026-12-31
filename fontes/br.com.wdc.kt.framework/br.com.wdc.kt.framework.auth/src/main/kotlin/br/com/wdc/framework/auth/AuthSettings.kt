package br.com.wdc.framework.auth

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import java.time.Duration
import org.jooq.DSLContext

/**
 * What the sign-in and the sessions are made with ([AuthenticationServiceImpl]): the application's users, the secret
 * the tokens are signed with, the `DSLContext` of the module whose database holds the tables, and the scheduler the
 * expired sessions are evicted on — the rest has a default.
 *
 * ```
 * val auth = AuthenticationServiceImpl(
 *     AuthSettings(StoreAuthUsers(), jwtSecret, { StoreDSLContext.BEAN.get() }, scheduler)
 *         .withRefreshTokenTtl(Duration.ofDays(7))
 *         .withEvents(cluster.sessionEvents()),
 * )
 * ```
 *
 * @property users the application's users
 * @property jwtSecret what signs the access tokens, and derives the made-up parameters of an unknown user: refused
 * unless it follows [JwtSecretRule]
 * @property dsl the `DSLContext` the tables are read and written with, the application's module's: inside one of its
 * transactions it shares the transaction's connection
 * @property scheduler what runs the eviction of the expired sessions, challenges and forgotten failures: the server's
 * scheduler ([br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor])
 */
class AuthSettings(
    val users: AuthUsers,
    val jwtSecret: String,
    val dsl: () -> DSLContext,
    val scheduler: ScheduledExecutor,
) {
    init {
        // every application that signs in gets the rule, without calling it
        JwtSecretRule.require(jwtSecret)
    }

    /** The names of the tables; [AuthTables.DEFAULT] unless set. */
    var tables: AuthTables = AuthTables.DEFAULT
        private set

    /** How long a refresh token renews its session, counted from the end of its access token; 7 days unless set. */
    var refreshTokenTtl: Duration = Duration.ofDays(7)
        private set

    /** How the other instances learn of the sessions that change here, and this one of theirs; this instance alone unless set. */
    var events: SessionEvents = SessionEvents.LOCAL
        private set

    /** What counts the sign-ins and the renewals, for the host's metrics; nothing unless set. */
    var meters: AuthMeters = AuthMeters.NONE
        private set

    /** How failed sign-ins on one account wait; [LoginThrottle.Policy.DEFAULT] unless set. */
    var throttle: LoginThrottle.Policy = LoginThrottle.Policy.DEFAULT
        private set

    fun withTables(tables: AuthTables): AuthSettings = apply { this.tables = tables }

    fun withRefreshTokenTtl(refreshTokenTtl: Duration): AuthSettings = apply { this.refreshTokenTtl = refreshTokenTtl }

    fun withEvents(events: SessionEvents): AuthSettings = apply { this.events = events }

    fun withMeters(meters: AuthMeters): AuthSettings = apply { this.meters = meters }

    fun withThrottle(throttle: LoginThrottle.Policy): AuthSettings = apply { this.throttle = throttle }
}
