package br.com.wdc.store.domain.user

import br.com.wdc.framework.domain.criteria.ComparableCriterion
import br.com.wdc.framework.domain.criteria.Criteria
import br.com.wdc.framework.domain.criteria.Criterion
import br.com.wdc.framework.domain.criteria.TextCriterion
import br.com.wdc.framework.domain.security.LoginKey

/**
 * Search criteria for [User].
 *
 * **The password is not a criteria field**: nobody searches by it, and having it here would also expose it in
 * the API. Whoever authenticates projects the digest and checks it.
 *
 * The fields are created with the criteria and are never `null`: to know whether one filters, use `hasXxx()`.
 *
 * Each field is set by its `withXxx`: `withXxx(value)` asks for equality (`null` asks for nothing),
 * `withXxx { it.… }` for any other condition. Two conditions on one field are two calls, joined with `AND`
 * (`OR` once the field was marked with `or()`).
 */
class UserCriteria : Criteria {

    var projection: User? = null
        private set

    fun withProjection(projection: User?) = apply { this.projection = projection }

    val userId = ComparableCriterion<UserCriteria, Long>(this, "userId")
    fun hasUserId(): Boolean = userId.isSet()
    fun withUserId(value: Long?): UserCriteria = if (value == null) this else userId.eq(value)
    fun withUserId(condition: (ComparableCriterion<UserCriteria, Long>) -> Unit): UserCriteria =
        apply { condition(userId) }

    val userName = TextCriterion(this, "userName")
    fun hasUserName(): Boolean = userName.isSet()
    fun withUserName(value: String?): UserCriteria = if (value == null) this else userName.eq(value)
    fun withUserName(condition: (TextCriterion<UserCriteria>) -> Unit): UserCriteria =
        apply { condition(userName) }

    /**
     * The login as a sign-in compares it ([LoginKey]): `withLogin("Admin ")` finds `admin`. [userName] is the login
     * as it was written, compared exactly.
     */
    val loginKey = TextCriterion(this, "loginKey")
    fun hasLoginKey(): Boolean = loginKey.isSet()
    fun withLogin(value: String?): UserCriteria = if (value == null) this else loginKey.eq(LoginKey.of(value))
    fun withLoginKey(condition: (TextCriterion<UserCriteria>) -> Unit): UserCriteria =
        apply { condition(loginKey) }

    val name = TextCriterion(this, "name")
    fun hasName(): Boolean = name.isSet()
    fun withName(value: String?): UserCriteria = if (value == null) this else name.eq(value)
    fun withName(condition: (TextCriterion<UserCriteria>) -> Unit): UserCriteria =
        apply { condition(name) }

    val roles = TextCriterion(this, "roles")
    fun hasRoles(): Boolean = roles.isSet()
    fun withRoles(value: String?): UserCriteria = if (value == null) this else roles.eq(value)
    fun withRoles(condition: (TextCriterion<UserCriteria>) -> Unit): UserCriteria =
        apply { condition(roles) }

    override fun criterions(): List<Criterion<*, *>> = listOf(userId, userName, loginKey, name, roles)

    /**
     * The alternative groups (see [Criteria.anyOf]): built by the server's own code; no request carries them.
     */
    override var anyOf: List<UserCriteria> = emptyList()
        private set

    /** Replaces the alternative groups. */
    fun withAnyOf(groups: List<UserCriteria>?) = apply { anyOf = groups?.toList() ?: emptyList() }

    /** Replaces the alternative groups. */
    fun withAnyOf(vararg groups: UserCriteria) = withAnyOf(groups.asList())

    var orderBy: OrderBy? = null
        private set

    fun withOrderBy(orderBy: OrderBy?) = apply { this.orderBy = orderBy }

    /** Each ordering names an effect and has an index backing it (see `DBCreate`). */
    enum class OrderBy {
        OLDEST_FIRST,
        NEWEST_FIRST,
        NAME_A_TO_Z,
        LOGIN_A_TO_Z,
    }
}
