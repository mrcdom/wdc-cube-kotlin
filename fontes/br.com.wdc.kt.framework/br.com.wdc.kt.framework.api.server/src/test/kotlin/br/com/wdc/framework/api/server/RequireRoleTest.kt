package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

/** [ApiContext.requireRole]: no user, none of the roles, any of them. */
class RequireRoleTest {

    private fun userWith(vararg roles: String) = Customer("jane", 1, roles.toSet())

    private fun contextOf(user: Customer?) = ApiContext(user, clientAddress = null)

    @Test
    fun aUserWithAnyOfTheRoles_isLetThrough() {
        val manager = userWith("CUSTOMER", "MANAGER")
        assertSame(manager, contextOf(manager).requireRole(setOf("ADMIN", "MANAGER")))
    }

    @Test
    fun aUserWithNoneOfTheRoles_isForbidden() {
        val refused = assertFailsWith<ApiException> { contextOf(userWith("CUSTOMER")).requireRole(setOf("ADMIN", "MANAGER")) }
        assertEquals(Api.Error.FORBIDDEN, refused.error)
        assertEquals(403, refused.error.status)
    }

    @Test
    fun aUserWithNoRolesAtAll_isForbidden() {
        val refused = assertFailsWith<ApiException> { contextOf(userWith()).requireRole(setOf("ADMIN")) }
        assertEquals(Api.Error.FORBIDDEN, refused.error)
    }

    @Test
    fun noUser_isASessionThatExpired() {
        val refused = assertFailsWith<ApiException> { contextOf(null).requireRole(setOf("ADMIN")) }
        assertEquals(Api.Error.SESSION_EXPIRED, refused.error)
    }

    @Test
    fun noRolesAsked_letsNoOneThrough() {
        // an action for some roles names at least one: an empty set is a mistake, and it fails closed
        val refused = assertFailsWith<ApiException> { contextOf(userWith("ADMIN")).requireRole(emptySet()) }
        assertEquals(Api.Error.FORBIDDEN, refused.error)
    }
}
