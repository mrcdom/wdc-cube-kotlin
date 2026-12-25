package br.com.wdc.framework.rest

import br.com.wdc.framework.rest.testing.RestTestServer
import com.google.gson.JsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The optional query reads (absent is `null`, malformed is 400), the boolean vocabulary and the required header. */
class RestCallOptionalReadsTest {

    private val api = RestApi {
        get("/optional") { call ->
            mapOf(
                "ratio" to call.queryDouble("ratio"),
                "at" to call.queryLocalDateTime("at")?.toString(),
                "day" to call.queryLocalDate("day")?.toString(),
                "key" to call.queryUuid("key")?.toString(),
                "even" to call.query(
                    name = "even",
                    typeName = "even number",
                    parse = { text -> text.toInt().also { require(it % 2 == 0) } },
                ),
            )
        }
        get("/flag") { call -> call.queryBoolean("on").toString() }
        get("/flag-default") { call ->
            val orTrue = call.queryBoolean(
                name = "on",
                default = true,
            )
            val orFalse = call.queryBoolean(
                name = "on",
                default = false,
            )
            "$orTrue|$orFalse"
        }
        get("/required") { call ->
            "${call.requiredQueryDouble("ratio")}|${call.requiredQueryBoolean("on")}|${call.requiredQueryLocalDateTime("at")}"
        }
        get("/tenant") { call -> call.requiredHeader("X-Tenant") }
    }

    private val server = RestTestServer(api)
    private val client = server.client()

    @AfterTest
    fun stop() = server.close()

    private fun error(path: String): String {
        val response = client.get(path)
        assertEquals(400, response.status, response.body)
        return response.json().asJsonObject["message"].asString
    }

    private fun JsonObject.text(name: String): String? = this[name]?.takeUnless { it.isJsonNull }?.asString

    @Test
    fun optionalQuery_typed_absentIsNull_andMalformedIs400() {
        val key = "00000000-0000-0000-0000-000000000001"
        val read = client.get("/optional?ratio=0.25&at=2026-11-15T10:30&day=2026-11-15&key=$key&even=4").json().asJsonObject
        assertEquals(0.25, read["ratio"].asDouble)
        assertEquals("2026-11-15T10:30", read.text("at"))
        assertEquals("2026-11-15", read.text("day"))
        assertEquals(key, read.text("key"))
        assertEquals(4, read["even"].asInt)

        // absent, or present and empty: no value, not an error
        for (path in listOf("/optional", "/optional?ratio=&at=&day=&key=&even=")) {
            val none = client.get(path)
            assertEquals(200, none.status, path)
            for (name in listOf("ratio", "at", "day", "key", "even")) assertNull(none.json().asJsonObject.text(name), "$path: $name")
        }

        assertEquals("Failed to convert value 'abc' of parameter 'ratio' to required type 'double'", error("/optional?ratio=abc"))
        assertEquals(
            "Failed to convert value 'yesterday' of parameter 'at' to required type 'LocalDateTime'",
            error("/optional?at=yesterday"),
        )
        assertEquals("Failed to convert value '2026-13-01' of parameter 'day' to required type 'LocalDate'", error("/optional?day=2026-13-01"))
        // the caller's own parser: its refusal and a number that is none are the same mismatch
        assertEquals("Failed to convert value '3' of parameter 'even' to required type 'even number'", error("/optional?even=3"))
        assertEquals("Failed to convert value 'x' of parameter 'even' to required type 'even number'", error("/optional?even=x"))
    }

    @Test
    fun queryBoolean_itsWords_theDefault_andTheRequiredForm() {
        for (yes in listOf("true", "TRUE", "1", "yes", "On")) assertEquals("true", client.get("/flag?on=$yes").body, yes)
        for (no in listOf("false", "False", "0", "no", "OFF")) assertEquals("false", client.get("/flag?on=$no").body, no)
        assertEquals("null", client.get("/flag").body)
        assertEquals("Failed to convert value 'maybe' of parameter 'on' to required type 'boolean'", error("/flag?on=maybe"))

        // the default only stands in for an absent value
        assertEquals("true|false", client.get("/flag-default").body)
        assertEquals("false|false", client.get("/flag-default?on=false").body)
        assertEquals("true|true", client.get("/flag-default?on=1").body)

        assertEquals("0.5|false|2026-11-15T10:30", client.get("/required?ratio=0.5&on=false&at=2026-11-15T10:30").body)
        assertEquals("0.5|true|2026-11-15T10:30", client.get("/required?ratio=0.5&on=true&at=2026-11-15T10:30").body)
        assertEquals("Required request parameter 'ratio' is not present", error("/required?on=false&at=2026-11-15T10:30"))
        assertEquals("Required request parameter 'on' is not present", error("/required?ratio=0.5&at=2026-11-15T10:30"))
        assertEquals("Required request parameter 'at' is not present", error("/required?ratio=0.5&on=false"))
    }

    @Test
    fun requiredHeader_presentOrRefused() {
        assertEquals("acme", server.client().header("X-Tenant", "acme").get("/tenant").body)
        assertEquals("Required header 'X-Tenant' is not present", error("/tenant"))
    }
}
