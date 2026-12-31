package br.com.wdc.store.backend

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.core.joran.spi.JoranException
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import org.slf4j.LoggerFactory

/**
 * Configures Logback from `config/logback.xml` of the work directory (`StoreConfig`): the file says what is logged
 * and where, and finds the work directory's `log/` folder in the `LOG_DIR` property, which this sets. Without the
 * file, the built-in configuration logs to the console only, at the same levels, and nothing is written to the work
 * directory. Must be called before any logging (at the start of `main`).
 */
internal object LogBootstrap {

    private val BOOTSTRAP_LOG: System.Logger = System.getLogger(LogBootstrap::class.java.name)

    /** The file of the work directory's configuration folder that says what is logged. */
    const val CONFIG_FILE = "config/logback.xml"

    /**
     * Configures Logback from `workDir/config/logback.xml`, or from the built-in configuration when there is none.
     *
     * @return the file logging follows; `null` for the built-in configuration
     */
    fun initialize(workDir: Path): Path? {
        val configFile = workDir.resolve(CONFIG_FILE)
        val logDir = workDir.resolve("log")
        if (Files.isRegularFile(configFile)) {
            reconfigure(configFile.toString(), logDir) { it.doConfigure(configFile.toFile()) }
            return configFile
        }
        reconfigure("the built-in configuration", logDir) {
            it.doConfigure(ByteArrayInputStream(BUILT_IN_LOGBACK_XML.toByteArray(Charsets.UTF_8)))
        }
        return null
    }

    private fun reconfigure(source: String, logDir: Path, configuration: (JoranConfigurator) -> Unit) {
        try {
            val context = LoggerFactory.getILoggerFactory() as LoggerContext
            context.reset()
            context.putProperty("LOG_DIR", logDir.toString().replace("\\", "/"))
            val configurator = JoranConfigurator()
            configurator.context = context
            configuration(configurator)
        } catch (e: JoranException) {
            BOOTSTRAP_LOG.log(
                System.Logger.Level.ERROR,
                "[LogBootstrap] Failed to configure logback from " + source + ": " + e.message,
            )
        }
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
