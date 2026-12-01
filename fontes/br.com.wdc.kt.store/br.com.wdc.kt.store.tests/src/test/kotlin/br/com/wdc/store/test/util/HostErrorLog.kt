package br.com.wdc.store.test.util

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import java.util.concurrent.CopyOnWriteArrayList
import org.slf4j.LoggerFactory

/**
 * The ERROR lines the host logs while a test runs: what a client gets wrong must not be one — an error in the log is
 * a failure of the host, to be looked at.
 */
class HostErrorLog {

    private val errors = CopyOnWriteArrayList<String>()

    private val appender = object : AppenderBase<ILoggingEvent>() {
        override fun append(event: ILoggingEvent) {
            if (event.level.isGreaterOrEqual(Level.ERROR)) {
                val cause = event.throwableProxy?.let { " <- ${it.className}: ${it.message}" } ?: ""
                errors += "${event.loggerName}: ${event.formattedMessage}$cause"
            }
        }
    }

    fun start() {
        appender.start()
        (LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger).addAppender(appender)
    }

    fun stop() {
        (LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger).detachAppender(appender)
        appender.stop()
    }

    /** The errors logged since the last call. */
    fun take(): List<String> = ArrayList(errors).also { errors.removeAll(it.toSet()) }
}
