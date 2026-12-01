package br.com.wdc.framework.rest

import br.com.wdc.framework.rest.security.AccessRules
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.security.SimplePrincipal
import br.com.wdc.framework.rest.testing.RestTestServer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The order of the pipeline's steps, the filters bound to a pattern, and the rules a group gives its routes. */
class RestApiPipelineTest {

    private val users = mapOf(
        "t-admin" to SimplePrincipal("1", setOf("ADMIN")),
        "t-clerk" to SimplePrincipal("2", setOf("CLERK")),
        "t-chief" to SimplePrincipal("3", setOf("ADMIN")),
    )

    private val events = CopyOnWriteArrayList<String>()

    private val api = RestApi {
        handleUnmatched = true
        security { authenticator = BearerAuthenticator { token -> users[token] } }

        before { r -> events += "before ${r.path} as ${r.principal?.id}" }
        before("/audited/**") { r -> events += "audit ${r.path}" }
        after("/audited/**") { r, failure -> events += "audited ${r.path} ${failure?.javaClass?.simpleName}" }
        after { r, failure -> events += "after ${r.path} ${failure?.javaClass?.simpleName}" }

        get("/who") { call ->
            events += "handled /who as ${call.principal?.id}"
            call.principal?.id
        }
        get("/audited/x") { _ -> "ok" }
        get("/plain") { _ -> "ok" }

        group("/office", rule = AccessRules.hasRole("ADMIN")) {
            get("") { _ -> "office" }
            get("/desk") { _ ->
                events += "handled /office/desk"
                "desk"
            }
            get("/safe", rule = AccessRules.principal { it.id != "1" }) { _ -> "safe" }
            group("/archive") {
                get("/box") { _ -> "box" }
            }
        }
        group("/lobby") {
            get("/seat") { _ -> "seat" }
            group("/vault", rule = AccessRules.hasRole("ADMIN")) {
                get("/") { _ -> "vault" }
            }
        }
    }

    private val server = RestTestServer(api)

    @AfterTest
    fun stop() = server.close()

    private fun anonymous() = server.client()

    private fun admin() = server.client().bearer("t-admin")

    private fun clerk() = server.client().bearer("t-clerk")

    private fun chief() = server.client().bearer("t-chief")

    @Test
    fun beforeFilters_thenAuthentication_thenTheRule_thenTheHandler_thenAfterFilters() {
        // a before filter runs with no principal yet; the handler has it
        assertEquals("1", admin().get("/who").body)
        assertEquals(listOf("before /who as null", "handled /who as 1", "after /who null"), events.toList())

        // refused by the rule: the handler never runs, and the after filters still see the refusal
        events.clear()
        assertEquals(403, clerk().get("/office/desk").status)
        assertEquals(listOf("before /office/desk as null", "after /office/desk AccessDeniedException"), events.toList())

        events.clear()
        assertEquals(401, anonymous().get("/who").status)
        assertEquals(listOf("before /who as null", "after /who AuthenticationRequiredException"), events.toList())
    }

    @Test
    fun filtersBoundToAPattern_runOnlyThere_alsoWhenNoRouteMatches() {
        fun audits() = events.filter { it.startsWith("audit") }

        assertEquals("ok", admin().get("/audited/x").body)
        assertEquals(listOf("audit /audited/x", "audited /audited/x null"), audits())

        events.clear()
        assertEquals("ok", admin().get("/plain").body)
        assertEquals(emptyList<String>(), audits())
        assertEquals(listOf("before /plain as null", "after /plain null"), events.toList())

        // a path under the pattern with no route: the filters bound to it run all the same, with the failure
        events.clear()
        assertEquals(404, admin().get("/audited/missing").status)
        assertEquals(2, audits().size, events.toString())
        assertEquals("audit /audited/missing", audits()[0])
        assertTrue(audits()[1].startsWith("audited /audited/missing "), audits()[1])
        assertFalse(audits()[1].endsWith(" null"), audits()[1])

        events.clear()
        assertEquals(404, admin().get("/nowhere").status)
        assertEquals(emptyList<String>(), audits())
        assertEquals(1, events.count { it.startsWith("before /nowhere") }, events.toString())
        assertEquals(1, events.count { it.startsWith("after /nowhere") }, events.toString())
    }

    @Test
    fun aGroupsRule_appliesToEveryRouteUnderIt_withTheRoutesOwn() {
        // the group's own path, and a route with no rule of its own
        assertEquals("office", admin().get("/office").body)
        assertEquals("desk", admin().get("/office/desk").body)
        assertEquals(403, clerk().get("/office").status)
        assertEquals(403, clerk().get("/office/desk").status)
        assertEquals(401, anonymous().get("/office/desk").status)

        // a group inside, with no rule, keeps the outer one
        assertEquals("box", admin().get("/office/archive/box").body)
        assertEquals(403, clerk().get("/office/archive/box").status)

        // the route's rule is added to the group's: both must allow
        assertEquals("safe", chief().get("/office/safe").body)
        assertEquals(403, admin().get("/office/safe").status, "the route's rule refuses")
        assertEquals(403, clerk().get("/office/safe").status, "the group's rule refuses")

        // a rule on an inner group does not reach its siblings
        assertEquals("vault", admin().get("/lobby/vault").body)
        assertEquals(403, clerk().get("/lobby/vault").status)
        assertEquals("seat", clerk().get("/lobby/seat").body)
    }
}
