package br.com.wdc.store.persistence.security

import br.com.wdc.framework.auth.AuthUser
import br.com.wdc.framework.auth.AuthUsers
import br.com.wdc.framework.domain.security.LoginKey
import br.com.wdc.store.domain.security.Role
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import org.jooq.Condition

/**
 * The Store's users, as the framework's sign-in and sessions read them ([AuthUsers]): from `EN_USER` itself, outside
 * the repositories' data policies — they guard the actions, and a sign-in has no user yet. The roles are the names of
 * the Store's [Role]s, and the stamp is of the login, the roles as stored and the verifier.
 */
class StoreAuthUsers : AuthUsers {

    override fun byLogin(login: String): AuthUser? = findWhere(EN_USER.USERNAME_KEY.eq(LoginKey.of(login)))

    override fun byId(userId: Long): AuthUser? = findWhere(EN_USER.ID.eq(userId))

    private fun findWhere(condition: Condition): AuthUser? =
        StoreDSLContext.current()
            .select(EN_USER.ID, EN_USER.USERNAME, EN_USER.PASSWORD, EN_USER.ROLES, EN_USER.NAME)
            .from(EN_USER)
            .where(condition)
            .fetchOne()
            ?.let { row ->
                val login = row.value2()!!
                val verifier = row.value3()
                val roles = row.value4()
                AuthUser(
                    id = row.value1()!!,
                    login = login,
                    name = row.value5().orEmpty(),
                    verifier = verifier,
                    roles = Role.names(Role.parse(roles)),
                    stamp = AuthUsers.stamp(login, roles, verifier),
                )
            }
}
