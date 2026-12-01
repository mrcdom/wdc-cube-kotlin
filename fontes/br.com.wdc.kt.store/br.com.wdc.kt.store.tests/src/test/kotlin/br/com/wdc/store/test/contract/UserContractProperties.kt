package br.com.wdc.store.test.contract

import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.persistence.security.PasswordVerifiers
import br.com.wdc.store.test.contract.ContractRun.Companion.text
import br.com.wdc.store.test.contract.Gen.Ref
import br.com.wdc.store.test.contract.Gen.label
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choose
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** The user repository answers the same through the REST API as it does in process (see [ProductContractProperties]). */
class UserContractProperties {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-contract-user")

        private const val PASSWORD = "s3cret"
        private val VERIFIER = PasswordVerifiers.fromPassword(PASSWORD)

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun inProcessAndThroughRest_theRepositoryAnswersTheSame() {
        runBlocking {
            checkAll(PropTestConfig(iterations = Gen.TRIES), operations) { ops ->
                env.resetDatabase()
                // the same password, as each side takes it: to the repository it is already the verifier, through
                // REST it is the password (with security off it comes as typed), and the server stores its verifier
                val local = run(ContractRun.local(), Side(UserRepository.BEAN.get(), VERIFIER), ops)
                env.resetDatabase()
                val rest = run(ContractRun.rest(), Side(env.userRepo, PASSWORD), ops)
                ContractRun.assertAgree(local, rest)
            }
        }
    }

    /** One side of the comparison: its repository, and the password as it takes one. */
    private class Side(val repo: UserRepository, val password: String)

    private suspend fun run(run: ContractRun, side: Side, operations: List<Op>): ContractRun {
        val repo = side.repo
        val ids = ArrayList<Long>()
        repo.fetch(UserCriteria().withOrderBy(UserCriteria.OrderBy.OLDEST_FIRST)).mapTo(ids) { it.id!! }
        for (op in operations) run.record(op.toString()) { op.apply(side, ids) }
        run.record("final table") {
            repo.fetch(UserCriteria().withOrderBy(UserCriteria.OrderBy.OLDEST_FIRST)).joinToString("\n    ") { render(it, ids) }
        }
        return run
    }

    // :: Operations

    private sealed interface Op {
        suspend fun apply(side: Side, ids: MutableList<Long>): String
    }

    /** What a write carries; the password, when it has one, is the side's ([Side.password]) — it is never compared. */
    private class Values(val userName: String?, val name: String?, val roles: String?, val withPassword: Boolean) {
        fun toUser(side: Side) = User().also {
            it.userName = userName
            it.name = name
            it.roles = roles
            if (withPassword) it.password = side.password
        }

        override fun toString() = "{userName=${text(userName)}, name=${text(name)}, roles=${text(roles)}, password=$withPassword}"
    }

    private data class Insert(val values: Values) : Op {
        override suspend fun apply(side: Side, ids: MutableList<Long>): String {
            val user = values.toUser(side)
            val ok = side.repo.insert(user)
            if (ok) user.id?.let(ids::add)
            return "$ok id=${label(user.id, ids)}"
        }
    }

    private enum class UpdateMode { ONLY_VALUES, AGAINST_OLD_STATE, WITH_PROJECTION }

    private data class Update(val ref: Ref, val values: Values, val mode: UpdateMode, val mask: Int) : Op {
        override suspend fun apply(side: Side, ids: MutableList<Long>): String {
            val id = ref.resolve(ids)
            val repo = side.repo
            val user = values.toUser(side).also { it.id = id }
            return when (mode) {
                UpdateMode.ONLY_VALUES -> repo.update(user).toString()
                UpdateMode.AGAINST_OLD_STATE -> repo.update(user, id?.let { repo.fetchById(it, null) }).toString()
                UpdateMode.WITH_PROJECTION -> repo.update(user, null, projection(mask, withPassword = true)).toString()
            }
        }
    }

    private data class Delete(val ref: Ref) : Op {
        override suspend fun apply(side: Side, ids: MutableList<Long>): String =
            side.repo.delete(UserCriteria().withUserId(ref.resolve(ids))).toString()
    }

    private data class FetchById(val ref: Ref, val mask: Int) : Op {
        override suspend fun apply(side: Side, ids: MutableList<Long>): String {
            val id = ref.resolve(ids) ?: return "no id"
            // the password is not asked for: through REST it is never read, by design (403)
            val projection = if (mask == 0) null else projection(mask, withPassword = false)
            return side.repo.fetchById(id, projection)?.let { render(it, ids) } ?: "null"
        }
    }

    private enum class Filter {
        USERNAME_CONTAINING, USERNAME_STARTING_WITH, USERNAME_EQ, NAME_ILIKE, NAME_LIKE, ROLES_CONTAINING, ID_NE, ID_IN, ID_GT
    }

    private class Search(
        val filter: Filter,
        val fragment: String?,
        val refs: List<Ref>,
        val order: UserCriteria.OrderBy?,
        val offset: Int,
        val limit: Int,
    ) : Op {

        fun criteria(ids: List<Long>): UserCriteria {
            val c = UserCriteria().withOrderBy(order)
            val first = refs.firstOrNull()?.resolve(ids)
            when (filter) {
                Filter.USERNAME_CONTAINING -> c.userName.containing(fragment)
                Filter.USERNAME_STARTING_WITH -> c.userName.startingWith(fragment)
                Filter.USERNAME_EQ -> c.userName.eq(fragment)
                Filter.NAME_ILIKE -> c.name.ilike(fragment)
                Filter.NAME_LIKE -> c.name.like(fragment)
                Filter.ROLES_CONTAINING -> c.roles.containing(fragment)
                Filter.ID_NE -> c.userId.ne(first)
                Filter.ID_IN -> c.userId.isIn(refs.mapNotNull { it.resolve(ids) })
                Filter.ID_GT -> c.userId.gt(first)
            }
            return c
        }

        override suspend fun apply(side: Side, ids: MutableList<Long>): String {
            val found = side.repo.fetch(criteria(ids), offset, limit).map { render(it, ids) }
            return "count=${side.repo.count(criteria(ids))} $found"
        }

        override fun toString() = "Search[$filter text=${text(fragment)} refs=$refs order=$order offset=$offset limit=$limit]"
    }

    // :: Generators

    private val roles: Arb<String?> = Arb.choose(
        4 to Arb.element("CUSTOMER", "ADMIN", "MANAGER", "ADMIN,MANAGER", "CUSTOMER,ADMIN", ""),
        1 to Gen.texts,
    )

    private val values: Arb<Values> = arbitrary {
        Values(Gen.texts.bind(), Gen.texts.bind(), roles.bind(), withPassword = Arb.int(0..4).bind() != 0)
    }

    private val masks = Arb.int(0..31)

    private val operation: Arb<Op> = Arb.choose(
        4 to values.map { Insert(it) },
        4 to arbitrary { Update(Gen.refs.bind(), values.bind(), Arb.enum<UpdateMode>().bind(), masks.bind()) },
        1 to Gen.refs.map { Delete(it) },
        2 to arbitrary { FetchById(Gen.refs.bind(), masks.bind()) },
        3 to arbitrary {
            Search(
                Arb.enum<Filter>().bind(), Gen.texts.bind(), Arb.list(Gen.refs, 0..3).bind(),
                Gen.orderOrNone<UserCriteria.OrderBy>().bind(), Gen.offsets.bind(), Gen.limits.bind(),
            )
        },
    )

    private val operations: Arb<List<Op>> = Arb.list(operation, 1..12)
}

/** The fields a projection marks: bit 0 id, 1 userName, 2 password, 3 name, 4 roles. */
private fun projection(mask: Int, withPassword: Boolean): User {
    val pv = ProjectionValues
    return User().also {
        it.id = if (mask and 1 != 0) pv.i64 else null
        it.userName = if (mask and 2 != 0) pv.str else null
        it.password = if (withPassword && mask and 4 != 0) pv.str else null
        it.name = if (mask and 8 != 0) pv.str else null
        it.roles = if (mask and 16 != 0) pv.str else null
    }
}

// The password is not compared: through REST it never comes back, by design
private fun render(u: User, ids: List<Long>): String =
    "User{id=${label(u.id, ids)}, userName=${text(u.userName)}, name=${text(u.name)}, roles=${text(u.roles)}}"
