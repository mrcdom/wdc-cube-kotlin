package br.com.wdc.store.persistence.security

import br.com.wdc.framework.auth.AuthMeters
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Metrics

/**
 * What the sign-in and the sessions count ([AuthMeters]), in Micrometer's global registry: nothing goes anywhere until
 * the backend adds a registry to it (Prometheus, at `/metrics`). The counters exist from the start, at zero.
 */
object StoreSecurityMeters : AuthMeters {

    private fun signIns(outcome: String): Counter =
        Counter.builder("store.signins").description("Sign-in attempts, by outcome").tag("outcome", outcome)
            .register(Metrics.globalRegistry)

    /** Signed in. */
    private val signedIn: Counter = signIns("ok")

    /** Wrong password, unknown user, a bad nonce, or a user changed while the session was being made. */
    private val refused: Counter = signIns("refused")

    /** Refused before checking, while the user must wait after too many failures. */
    private val throttled: Counter = signIns("throttled")

    /** Sessions renewed by their refresh token. */
    private val renewed: Counter = Counter.builder("store.sessions.renewed").description("Sessions renewed")
        .register(Metrics.globalRegistry)

    /** Sessions another instance said had ended or been renewed: the copy held here is let go of. */
    private val endedElsewhere: Counter = Counter.builder("store.sessions.ended.elsewhere")
        .description("Notices from other instances of a session that ended or was renewed").register(Metrics.globalRegistry)

    override fun signedIn() = signedIn.increment()

    override fun refused() = refused.increment()

    override fun throttled() = throttled.increment()

    override fun renewed() = renewed.increment()

    override fun changedElsewhere() = endedElsewhere.increment()
}
