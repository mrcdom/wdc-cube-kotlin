package br.com.wdc.store.test.util

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import kotlin.time.Duration

/**
 * A scheduler that runs nothing: for a service a test makes and does not close, whose background work (the
 * eviction of what expired) the test does not wait for.
 */
object NeverScheduled : ScheduledExecutor {
    override fun execute(command: () -> Unit): Registration = Registration.noop()
    override fun schedule(command: () -> Unit, delay: Duration): Registration = Registration.noop()
    override fun scheduleAtFixedRate(command: () -> Unit, initialDelay: Duration, period: Duration): Registration = Registration.noop()
    override fun scheduleWithFixedDelay(command: () -> Unit, initialDelay: Duration, delay: Duration): Registration = Registration.noop()
}
