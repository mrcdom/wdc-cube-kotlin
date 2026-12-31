package br.com.wdc.store.backend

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
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory

/**
 * The backend's logging follows the work directory's `config/logback.xml`, which reaches the `log/` folder through
 * `LOG_DIR`; without the file it logs to the console only, and writes nothing to the work directory.
 */
class LogBootstrapTest {

    @TempDir
    lateinit var folder: Path

    @AfterTest
    fun restoreTheDefaultLogging() {
        // back to what Logback does by itself, so the other tests are not affected
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        context.reset()
        ContextInitializer(context).autoConfig()
    }

    @Test
    fun withoutTheFile_theConsoleIsLoggedTo_andNothingIsWritten() {
        val work = folder

        assertNull(LogBootstrap.initialize(work))
        LoggerFactory.getLogger("probe").warn("to the console")

        Files.walk(work).use { written ->
            assertEquals(listOf(work), written.toList(), "nothing in the work directory")
        }
    }

    @Test
    fun theFileInConfig_decidesWhatIsLogged_andTheLogFolderReceivesIt() {
        val work = folder
        val config = Files.createDirectories(work.resolve("config"))
        Files.writeString(
            config.resolve("logback.xml"),
            """
            <configuration>
              <appender name="FILE" class="ch.qos.logback.core.FileAppender">
                <file>${'$'}{LOG_DIR}/probe.log</file>
                <encoder><pattern>%level %logger - %msg%n</pattern></encoder>
              </appender>
              <root level="WARN"><appender-ref ref="FILE"/></root>
            </configuration>
            """.trimIndent(),
        )

        assertEquals(config.resolve("logback.xml"), LogBootstrap.initialize(work))
        val logger = LoggerFactory.getLogger("probe")
        logger.info("below the configured level")
        logger.warn("written to the file")

        val written = Files.readString(work.resolve(Path.of("log", "probe.log")))
        assertTrue("WARN probe - written to the file" in written, written)
        assertFalse("below the configured level" in written, written)
    }
}
