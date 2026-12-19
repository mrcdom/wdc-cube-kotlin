package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ApiCallerTest {

    private data class User(override val roles: Set<String>) : ApiCaller

    private fun contextOf(caller: User?) = ApiContext(caller, clientAddress = null)

    @Test
    fun aCallerWithAnyOfTheRoles_isLetThrough() {
        val manager = User(setOf("CUSTOMER", "MANAGER"))
        assertSame(manager, contextOf(manager).requireRole(setOf("ADMIN", "MANAGER")))
    }

    @Test
    fun aCallerWithNoneOfTheRoles_isForbidden() {
        val refused = assertFailsWith<ApiException> { contextOf(User(setOf("CUSTOMER"))).requireRole(setOf("ADMIN", "MANAGER")) }
        assertEquals(Api.Error.FORBIDDEN, refused.error)
        assertEquals(403, refused.error.status)
    }

    @Test
    fun aCallerWithNoRolesAtAll_isForbidden() {
        val refused = assertFailsWith<ApiException> { contextOf(User(emptySet())).requireRole(setOf("ADMIN")) }
        assertEquals(Api.Error.FORBIDDEN, refused.error)
    }

    @Test
    fun noCaller_isASessionThatExpired() {
        val refused = assertFailsWith<ApiException> { contextOf(null).requireRole(setOf("ADMIN")) }
        assertEquals(Api.Error.SESSION_EXPIRED, refused.error)
    }

    @Test
    fun noRolesAsked_letsNoOneThrough() {
        // an action for some roles names at least one: an empty set is a mistake, and it fails closed
        val refused = assertFailsWith<ApiException> { contextOf(User(setOf("ADMIN"))).requireRole(emptySet()) }
        assertEquals(Api.Error.FORBIDDEN, refused.error)
    }
}
