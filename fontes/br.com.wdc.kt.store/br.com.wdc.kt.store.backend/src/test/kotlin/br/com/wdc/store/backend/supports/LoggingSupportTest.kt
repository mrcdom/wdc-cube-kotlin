package br.com.wdc.store.backend.supports

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.util.ContextInitializer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.slf4j.LoggerFactory

/**
 * The backend's logging follows the work directory's `config/logback.xml`, which reaches the `log/` folder through
 * `store.log.dir`; without the file it logs to the console only, and writes nothing to the work directory.
 */
class LoggingSupportTest {

    @AfterTest
    fun restoreTheDefaultLogging() {
        // back to what Logback does by itself, so the other tests are not affected
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        context.reset()
        ContextInitializer(context).autoConfig()
        System.clearProperty(LoggingSupport.LOG_DIR_PROPERTY)
    }

    @Test
    fun withoutTheFile_theConsoleIsLoggedTo_andNothingIsWritten() {
        val work = Files.createTempDirectory("work")

        assertNull(LoggingSupport.configure(work.resolve("config"), work.resolve("log")))
        LoggerFactory.getLogger("probe").warn("to the console")

        assertEquals(listOf(work), Files.walk(work).use { it.toList() }, "nothing in the work directory")
    }

    @Test
    fun theFileInConfig_decidesWhatIsLogged_andTheLogFolderReceivesIt() {
        val work = Files.createTempDirectory("work")
        val config = Files.createDirectories(work.resolve("config"))
        Files.writeString(
            config.resolve("logback.xml"),
            """
            <configuration>
              <appender name="FILE" class="ch.qos.logback.core.FileAppender">
                <file>${'$'}{store.log.dir}/probe.log</file>
                <encoder><pattern>%level %logger - %msg%n</pattern></encoder>
              </appender>
              <root level="WARN"><appender-ref ref="FILE"/></root>
            </configuration>
            """.trimIndent(),
        )

        assertEquals(config.resolve("logback.xml"), LoggingSupport.configure(config, work.resolve("log")))
        val logger = LoggerFactory.getLogger("probe")
        logger.info("below the configured level")
        logger.warn("written to the file")

        val written = Files.readString(work.resolve(Path.of("log", "probe.log")))
        assertTrue("WARN probe - written to the file" in written, written)
        assertFalse("below the configured level" in written, written)
    }
}
