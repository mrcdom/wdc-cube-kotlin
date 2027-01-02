package br.com.wdc.framework.commons.concurrent

import br.com.wdc.framework.commons.function.Registration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/**
 * A [ScheduledExecutor] over a [ScheduledExecutorService]: the scheduler a server hands to its background work (the
 * remote sessions' registry, the authentication service). Removing a registration cancels its task, without
 * interrupting one that is running, and takes it out of the queue at once (a [ScheduledThreadPoolExecutor]'s, which
 * otherwise keeps it until its time comes); [close] stops the service: a delayed task that has not started does not
 * run, and a run in progress is waited for.
 */
class ThreadScheduledExecutor(private val service: ScheduledExecutorService) : ScheduledExecutor, AutoCloseable {

    init {
        (service as? ScheduledThreadPoolExecutor)?.removeOnCancelPolicy = true
    }

    override fun execute(command: () -> Unit): Registration {
        val future = service.schedule(command, 0, TimeUnit.MILLISECONDS)
        return Registration { future.cancel(false) }
    }

    override fun schedule(command: () -> Unit, delay: Duration): Registration {
        val future = service.schedule(command, delay.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        return Registration { future.cancel(false) }
    }

    override fun scheduleAtFixedRate(command: () -> Unit, initialDelay: Duration, period: Duration): Registration {
        val future = service.scheduleAtFixedRate(
            command, initialDelay.inWholeMilliseconds, period.inWholeMilliseconds, TimeUnit.MILLISECONDS,
        )
        return Registration { future.cancel(false) }
    }

    override fun scheduleWithFixedDelay(command: () -> Unit, initialDelay: Duration, delay: Duration): Registration {
        val future = service.scheduleWithFixedDelay(
            command, initialDelay.inWholeMilliseconds, delay.inWholeMilliseconds, TimeUnit.MILLISECONDS,
        )
        return Registration { future.cancel(false) }
    }

    /** Stops the service: what is scheduled no longer runs, and a run in progress is waited for. */
    override fun close() {
        // a delayed task that has not started yet does not run after the close; one in progress is waited for
        (service as? ScheduledThreadPoolExecutor)?.executeExistingDelayedTasksAfterShutdownPolicy = false
        service.close()
    }

    companion object {
        /** How many tasks run at once: one slow task (an eviction over a large table) holds up only its own thread. */
        const val THREADS = 4

        /**
         * Runs the tasks on [THREADS] virtual threads named `<name>-<n>`. A periodic task never overlaps itself, and a
         * slow one does not hold up the others: the remote sessions' 50 ms flush goes on while an eviction runs.
         */
        fun ofVirtualThreads(name: String): ThreadScheduledExecutor {
            val threads = Thread.ofVirtual().name("$name-", 1).factory()
            return ThreadScheduledExecutor(Executors.newScheduledThreadPool(THREADS, threads))
        }
    }
}
