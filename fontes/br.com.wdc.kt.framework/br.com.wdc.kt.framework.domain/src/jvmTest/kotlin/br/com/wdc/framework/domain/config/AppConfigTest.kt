package br.com.wdc.framework.domain.config

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The configuration file: sections, quoted values, lists on one line, and the default for whatever is not there. */
class AppConfigTest {

    private fun configOf(content: String): AppConfig {
        val file = Files.createTempFile("application", ".toml")
        try {
            Files.writeString(file, content)
            return AppConfig.load(file)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun aKey_isReadUnderItsSection_andBeforeAnySectionByItsNameAlone() {
        val config = configOf(
            """
            # a comment
            name = "store"

            [ server ]
              port = 9123
            host=example.org
            # another comment
            [security]
            jwt.secret = "a=b"
            """.trimIndent(),
        )

        assertEquals("store", config.get("name"))
        assertEquals("9123", config.get("server.port"))
        assertEquals("example.org", config.get("server.host"))
        assertEquals("a=b", config.get("security.jwt.secret"), "the value starts after the first equals sign")
        assertNull(config.get("port"))
        assertNull(config.get("server.name"))
    }

    @Test
    fun aByteOrderMarkAtTheStart_isNotPartOfTheFirstKey() {
        assertEquals("store", configOf("\uFEFFname = \"store\"\n").get("name"))

        val config = configOf("\uFEFF[security]\njwt.secret = \"s3cret\"\n")

        assertEquals("s3cret", config.get("security.jwt.secret"))
        assertNull(config.get("jwt.secret"))
    }

    @Test
    fun quotes_areTakenOffAValue_onlyWhenTheyEncloseIt() {
        val config = configOf(
            """
            [text]
            empty = ""
            one = "
            open = "left
            inner = say "hi" now
            """.trimIndent(),
        )

        assertEquals("", config.get("text.empty"))
        assertEquals("\"", config.get("text.one"), "one quote alone encloses nothing")
        assertEquals("\"left", config.get("text.open"))
        assertEquals("say \"hi\" now", config.get("text.inner"))
    }

    @Test
    fun singleQuotes_areTakenOffAValue_asDoubleOnesAre() {
        val config = configOf(
            """
            [security]
            jwt.secret = 'a-long-secret'
            mixed = 'open"
            [cluster]
            peers = [' a:1 ', "b:2"]
            """.trimIndent(),
        )

        assertEquals("a-long-secret", config.get("security.jwt.secret"), "the quotes are no part of the secret")
        assertEquals("'open\"", config.get("security.mixed"), "two different quotes enclose nothing")
        assertEquals(listOf("a:1", "b:2"), config.getList("cluster.peers"), "an item is trimmed inside its quotes too")
    }

    @Test
    fun aLineThatIsNoAssignment_isSkipped() {
        val config = configOf("[server]\n= 5\njust words\nport = 1\n")

        assertNull(config.get("server."), "a line without a key defines nothing")
        assertNull(config.get("server.just words"))
        assertEquals("1", config.get("server.port"))
    }

    @Test
    fun whatIsNotThere_orDoesNotRead_takesTheDefault() {
        val config = configOf("[server]\nport = 9123\nworkers = many\nopen = TRUE\nclosed = yes\nhost = example.org\n")

        assertEquals(9123, config.getInt("server.port", 8080))
        assertEquals(8080, config.getInt("server.missing", 8080))
        assertEquals(4, config.getInt("server.workers", 4), "not a number")

        assertTrue(config.getBoolean("server.open", false), "true in any case")
        assertFalse(config.getBoolean("server.closed", true), "only true is true")
        assertTrue(config.getBoolean("server.missing", true))
        assertFalse(config.getBoolean("server.missing", false))

        val host = config.get(
            key = "server.host",
            defaultValue = "localhost",
        )
        assertEquals("example.org", host)
        val missing = config.get(
            key = "server.missing",
            defaultValue = "localhost",
        )
        assertEquals("localhost", missing)
    }

    @Test
    fun listOnOneLine() {
        val config = configOf(
            """
            [cluster]
            peers = ["ws://store-a:8080", 'ws://store-b:8080' ,"ws://store-c:8080"]
            """.trimIndent(),
        )
        assertEquals(listOf("ws://store-a:8080", "ws://store-b:8080", "ws://store-c:8080"), config.getList("cluster.peers"))
    }

    @Test
    fun listAsCommaSeparatedString() {
        val config = configOf("peers = \"ws://a:8080, ws://b:8080\"\n")
        assertEquals(listOf("ws://a:8080", "ws://b:8080"), config.getList("peers"))
    }

    @Test
    fun missingOrEmptyList() {
        val config = configOf("empty = []\n")
        assertEquals(emptyList(), config.getList("empty"))
        assertEquals(emptyList(), config.getList("missing"))
    }

    @Test
    fun aList_isReadFromOneLine_withOrWithoutBrackets_inEitherQuotes() {
        val config = configOf(
            """
            [cluster]
            peers = [ "ws://a:1/cluster", "ws://b:2/cluster" ,, "" ]
            one = "ws://only:1/cluster"
            bare = [a, b]
            commas = "https://a.example, https://b.example"
            single = ['x', "y"]
            none = []
            """.trimIndent(),
        )

        assertEquals(listOf("ws://a:1/cluster", "ws://b:2/cluster"), config.getList("cluster.peers"), "empty items are left out")
        assertEquals(listOf("ws://only:1/cluster"), config.getList("cluster.one"))
        assertEquals(listOf("a", "b"), config.getList("cluster.bare"))
        assertEquals(listOf("https://a.example", "https://b.example"), config.getList("cluster.commas"))
        assertEquals(listOf("x", "y"), config.getList("cluster.single"))
        assertEquals(emptyList(), config.getList("cluster.none"))
        assertEquals(emptyList(), config.getList("cluster.missing"))
    }

    @Test
    fun anOverride_changesTheCopy_notTheConfigurationItCameFrom() {
        val config = configOf("[server]\nport = 9123\n")

        val changed = config
            .withOverride(
                key = "server.port",
                value = "1",
            )
            .withOverride(
                key = "server.host",
                value = "example.org",
            )

        assertEquals(1, changed.getInt("server.port", 8080))
        assertEquals("example.org", changed.get("server.host"))
        assertEquals(9123, config.getInt("server.port", 8080))
        assertNull(config.get("server.host"))
    }

    @Test
    fun withoutAFile_theConfigurationIsRefused_namingIt() {
        val missing = Files.createTempDirectory("no-config").resolve("application.toml")

        val refused = kotlin.test.assertFailsWith<IllegalStateException> { AppConfig.load(missing) }

        assertEquals("Configuration file not found: ${missing.toAbsolutePath().normalize()}", refused.message)
    }

    @Test
    fun aFileThatCannotBeRead_fails_insteadOfTakingTheDefaults() {
        // a folder where the file should be: it exists, and it cannot be read as one
        val unreadable = Files.createDirectory(Files.createTempDirectory("bad-config").resolve("application.toml"))

        val refused = kotlin.test.assertFailsWith<IllegalStateException> { AppConfig.load(unreadable) }
        assertEquals("Failed to read config file: ${unreadable.toAbsolutePath().normalize()}", refused.message)
    }
}
