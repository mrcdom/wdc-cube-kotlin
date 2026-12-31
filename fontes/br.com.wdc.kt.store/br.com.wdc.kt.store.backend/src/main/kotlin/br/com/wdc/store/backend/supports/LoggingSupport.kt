package br.com.wdc.store.backend.supports

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.core.joran.spi.JoranException
import ch.qos.logback.core.util.StatusPrinter2
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import org.slf4j.LoggerFactory

/**
 * Configures logging from the work directory: `config/logback.xml` says what is logged and where, and finds the
 * `log/` folder in the `${'$'}{store.log.dir}` property, which this sets. Without the file, the built-in
 * configuration logs to the console only, at the same levels, and nothing is written to the work directory.
 * Must be called before any logging (at the start of `main`).
 */
object LoggingSupport {

    const val CONFIG_FILE_NAME = "logback.xml"
    const val LOG_DIR_PROPERTY = "store.log.dir"

    /**
     * Configures logging from `configDir/logback.xml`, or from the built-in configuration when there is none.
     *
     * @return the file logging follows; `null` for the built-in configuration
     */
    fun configure(configDir: Path, logDir: Path): Path? {
        val configFile = configDir.resolve(CONFIG_FILE_NAME)
        if (Files.isRegularFile(configFile)) {
            reconfigure(logDir) { it.doConfigure(configFile.toFile()) }
            return configFile
        }
        reconfigure(logDir) { it.doConfigure(ByteArrayInputStream(BUILT_IN_LOGBACK_XML.toByteArray(Charsets.UTF_8))) }
        return null
    }

    private fun reconfigure(logDir: Path, configuration: (JoranConfigurator) -> Unit) {
        val context = LoggerFactory.getILoggerFactory() as? LoggerContext ?: return
        System.setProperty(LOG_DIR_PROPERTY, logDir.toAbsolutePath().toString())
        context.reset()
        try {
            configuration(JoranConfigurator().apply { setContext(context) })
        } catch (e: JoranException) {
            // what went wrong in the configuration is in the context status, printed below
        }
        StatusPrinter2().printInCaseOfErrorsOrWarnings(context)
    }

    /** What is logged without `config/logback.xml`: the console, at the levels the work directory's file has. */
    private val BUILT_IN_LOGBACK_XML = """
        <?xml version="1.0" encoding="UTF-8"?>
        <configuration>

            <property name="PATTERN" value="%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} - %msg%n"/>

            <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
                <encoder>
                    <pattern>${'$'}{PATTERN}</pattern>
                </encoder>
            </appender>

            <!-- Libraries: only what deserves attention. -->
            <logger name="org.eclipse.jetty" level="WARN"/>
            <logger name="io.javalin" level="INFO"/>
            <logger name="org.jooq" level="WARN"/>
            <logger name="io.agroal" level="WARN"/>

            <root level="INFO">
                <appender-ref ref="CONSOLE"/>
            </root>

        </configuration>
    """.trimIndent()
}
