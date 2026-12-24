package br.com.wdc.store.persistence.repository.user

import br.com.wdc.framework.api.security.ScramVerifier
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.framework.jooq.CriterionTranslator
import br.com.wdc.framework.jooq.JsonChildQueryBuilder
import br.com.wdc.framework.jooq.JsonQuery
import br.com.wdc.framework.jooq.JsonQueryBuilder
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.LoginKey
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.domain.user.UserCriteria.OrderBy
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.persistence.repository.BaseRepositoryImpl
import br.com.wdc.store.persistence.scheme.sequences.SQ_USER
import br.com.wdc.store.persistence.scheme.tables.EnUser
import br.com.wdc.store.persistence.scheme.tables.references.EN_PERSISTENT_LOGIN
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_INTENT_SECRET
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import org.jooq.Condition
import org.jooq.SortField
import org.jooq.impl.DSL

class UserRepositoryImpl : BaseRepositoryImpl(), UserRepository {

    /**
     * A login longer than what a session and a sign-in challenge keep of it could be stored and never signed in with:
     * it is refused here, where it would be written. The challenge keeps the login's key ([LoginKey]), which a few
     * letters make longer than the login itself: it has to fit too.
     */
    private fun requireLoginThatSignsIn(userName: String?) {
        if (userName != null && (userName.length > MAX_LOGIN_LENGTH || LoginKey.of(userName).length > MAX_LOGIN_LENGTH)) {
            throw InvalidRequestException("The login is longer than $MAX_LOGIN_LENGTH characters")
        }
    }

    override suspend fun insert(bean: User, projection: User?): Boolean {
        if (projection == null || projection.password != null) bean.password?.let(::requireVerifier)
        requireLoginThatSignsIn(bean.userName)
        // the given id is kept (the demo data load writes fixed ids)
        if (bean.id == null) bean.id = dsl().nextval(SQ_USER)
        return INSERT.insert(bean, projection)
    }

    override suspend fun update(newBean: User, oldBean: User?, projection: User?): Boolean {
        val id = newBean.id ?: throw InvalidRequestException("update of User without the key (id)")
        // without a projection, the password too: a field with a value is written, as through the API (the default
        // projection of a read leaves the password out, but an update that carries one means to write it)
        val prj = projection ?: ownFieldsProjection().apply { password = ProjectionValues.str }
        // no projection nor oldBean: compares with the empty entity, and only fields with a value go into the UPDATE
        val base = oldBean ?: if (projection == null) User() else null

        val step = dsl().update(EN_USER).set(EN_USER.ID, id)
        var hasChanges = false
        // what the user's sessions were made with: a change of it ends them
        var endsSessions = false
        if (changed(newBean, base, prj) { it.userName }) {
            requireLoginThatSignsIn(newBean.userName)
            step.set(EN_USER.USERNAME, newBean.userName)
            // the key goes wherever the login goes: it is what keeps the login one user's, and what a sign-in finds
            step.set(EN_USER.USERNAME_KEY, newBean.userName?.let(LoginKey::of))
            hasChanges = true
            endsSessions = true
        }
        // no value never clears the password (the column requires one): it is left as it is
        val password = newBean.password
        if (password != null && changed(newBean, base, prj) { it.password }) {
            requireVerifier(password)
            step.set(EN_USER.PASSWORD, password)
            hasChanges = true
            endsSessions = true
        }
        if (changed(newBean, base, prj) { it.name }) {
            step.set(EN_USER.NAME, newBean.name)
            hasChanges = true
        }
        if (changed(newBean, base, prj) { it.roles }) {
            step.set(EN_USER.ROLES, newBean.roles)
            hasChanges = true
            endsSessions = true
        }
        if (!hasChanges) {
            return false
        }
        val updated = step.where(EN_USER.ID.eq(id)).execute() > 0
        if (updated && endsSessions) endSessionsOf(id)
        return updated
    }

    /**
     * The user's sessions end when what they were made with changes — the login, the roles or the password —, and a
     * new sign-in carries what the user is now. A new password ends them too: it is changed to shut out whoever knew
     * the old one, session in hand or not. The authentication service does it once the write commits, and tells the
     * remote views signed in as the user, here and on the other instances (ADR 0037). Whatever writes the user — an
     * action, a script, a test — gets it, since it is the repository's.
     */
    private suspend fun endSessionsOf(userId: Long) {
        AuthenticationService.BEAN.getOrNull()?.endSessionsOf(userId)
    }

    /**
     * The repository stores verifiers only ([ScramVerifier]): a password as typed, or anything else, would be kept in
     * the clear — or be a login no one can use. Whoever has the password makes its verifier first
     * (`PasswordVerifiers.fromPassword`).
     */
    private fun requireVerifier(password: String) {
        if (ScramVerifier.parse(password) == null) {
            throw InvalidRequestException("The password is stored as its SCRAM verifier, never as it is typed")
        }
    }

    override suspend fun delete(criteria: UserCriteria): Int {
        // a user is deleted by its key: a delete by a name or a role would take whoever matched it
        if (!criteria.userId.isSet()) throw InvalidRequestException("a user is deleted by its key (userId)")
        // what belongs to the user goes with it: the sessions, the persistent sign-ins and the intent signing secret
        // refer to its row. The sessions are ended first, as on a change ([endSessionsOf]): the copies held in memory
        // and the remote views signed in as the user go too, not only the rows
        val users = DSL.select(EN_USER.ID).from(EN_USER).where(conditions(EN_USER, criteria))
        for (userId in dsl().fetch(users).map { it.value1() }) if (userId != null) endSessionsOf(userId)
        dsl().deleteFrom(EN_USER_SESSION).where(EN_USER_SESSION.USERID.`in`(users)).execute()
        dsl().deleteFrom(EN_PERSISTENT_LOGIN).where(EN_PERSISTENT_LOGIN.USERID.`in`(users)).execute()
        dsl().deleteFrom(EN_USER_INTENT_SECRET).where(EN_USER_INTENT_SECRET.USERID.`in`(users)).execute()
        return dsl().deleteFrom(EN_USER).where(conditions(EN_USER, criteria)).execute()
    }

    override suspend fun count(criteria: UserCriteria): Int =
        dsl().selectCount().from(EN_USER).where(conditions(EN_USER, criteria)).fetchOne()!!.value1()

    override suspend fun fetch(criteria: UserCriteria, offset: Int, limit: Int): List<User> {
        val queryLimit = RowCap.queryLimit(offset, limit)
        return RowCap.fetched(
            requestedLimit = limit,
            rows = QUERY.fetchToList(projectionFrom(criteria)) { t, q ->
                val step = q.where(conditions(t, criteria))
                step.orderBy(orderingOf(t, criteria))
                step.limit(queryLimit)
                if (offset > 0) step.offset(offset)
            },
        )
    }

    /** The criteria's projection, with the id ensured; without one, the default. */
    private fun projectionFrom(criteria: UserCriteria): User {
        val projection = criteria.projection ?: return ownFieldsProjection()
        if (projection.id == null) {
            projection.id = 0L
        }
        return projection
    }

    companion object {
        /** The width of the login in the tables a sign-in keeps it in by its key (`EN_AUTH_NONCE`, `EN_LOGIN_FAILURE`). */
        const val MAX_LOGIN_LENGTH = 100

        private fun mapping(): JsonQueryBuilder<User, EnUser> = JsonQueryBuilder<User, EnUser>()
            .setAlias("u")
            .setBeanFactory(::User)
            .setTableFactory { alias -> EN_USER.`as`(alias) }
            .setDSLContextSupplier(BaseRepositoryImpl::dsl)
            .setOrdering(::orderingOf)
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addStr("userName", { it.userName }, { b, v -> b.userName = v }, { it.USERNAME })
            .addStr("password", { it.password }, { b, v -> b.password = v }, { it.PASSWORD })
            .addStr("name", { it.name }, { b, v -> b.name = v }, { it.NAME })
            .addStr("roles", { it.roles }, { b, v -> b.roles = v }, { it.ROLES })

        val QUERY: JsonQuery<User, EnUser> = mapping().build()

        /**
         * The mapping an insert goes through: [QUERY] and the login's key ([LoginKey]), worked out from the login —
         * written whenever the login is, and never read into a user. The database keeps the key unique: a login that
         * is another user's, however it is typed, is refused there (a value that is already taken).
         */
        private val INSERT: JsonQuery<User, EnUser> = mapping()
            .addStr("userNameKey", { user -> user.userName?.let(LoginKey::of) }, { _, _ -> }, { it.USERNAME_KEY })
            .build()

        /** The verifier the user has now; `null` when there is no such user. */
        fun verifierOf(userId: Long): String? =
            dsl().select(EN_USER.PASSWORD).from(EN_USER).where(EN_USER.ID.eq(userId)).fetchOne()?.value1()

        /**
         * What a user's sessions stand on — login, roles and verifier — digested into one value that changes when any
         * of them does: what a persistent sign-in keeps of the user it was given to. It never leaves the server.
         */
        fun sessionStampOf(userName: String?, roles: String?, verifier: String?): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (value in listOf(userName, roles, verifier)) {
                // each part with its length: a login that ends as another's roles begin gives another digest
                val bytes = (value ?: "").toByteArray(StandardCharsets.UTF_8)
                digest.update("${bytes.size}:".toByteArray(StandardCharsets.UTF_8))
                digest.update(bytes)
            }
            return Base64.getEncoder().encodeToString(digest.digest())
        }

        /** The user whose login is [userName] as a sign-in compares it ([LoginKey]): the row's id, login, verifier and roles. */
        fun findByLogin(userName: String): User? = findWhere(EN_USER.USERNAME_KEY.eq(LoginKey.of(userName)))

        /** The user [userId]: the row's id, login, verifier, roles and name; `null` when there is no such user. */
        fun findById(userId: Long): User? = findWhere(EN_USER.ID.eq(userId))

        private fun findWhere(condition: org.jooq.Condition): User? =
            dsl().select(EN_USER.ID, EN_USER.USERNAME, EN_USER.PASSWORD, EN_USER.ROLES, EN_USER.NAME)
                .from(EN_USER)
                .where(condition)
                .fetchOne()
                ?.let { row ->
                    User().apply {
                        id = row.value1()
                        this.userName = row.value2()
                        password = row.value3()
                        roles = row.value4()
                        name = row.value5()
                    }
                }

        /**
         * Every ordering by a non-unique field breaks ties by the key. Without one, the key: rows in no order come in
         * whatever order the database finds them, and a slice of that (`offset`, `limit`) is no page of anything.
         */
        fun orderingOf(t: EnUser, criteria: Any?): List<SortField<*>> {
            val c = criteria as? UserCriteria ?: return listOf(t.ID.asc())
            return when (c.orderBy ?: return listOf(t.ID.asc())) {
                OrderBy.OLDEST_FIRST -> listOf(t.ID.asc())
                OrderBy.NEWEST_FIRST -> listOf(t.ID.desc())
                OrderBy.NAME_A_TO_Z -> listOf(t.NAME.asc(), t.ID.asc())
                OrderBy.LOGIN_A_TO_Z -> listOf(t.USERNAME.asc(), t.ID.asc())
            }
        }

        /** Condition of the user criteria in a relation (the criteria comes from the projection collection). */
        fun applyConditions(cq: JsonChildQueryBuilder<*, EnUser>): Condition =
            cq.criteriaAs<UserCriteria>()?.let { conditions(cq.childTable, it) } ?: DSL.noCondition()

        private fun conditions(t: EnUser, criteria: UserCriteria): Condition = CriterionTranslator.and(
            listOf(
                CriterionTranslator.translate(t.ID, criteria.userId),
                CriterionTranslator.translate(t.USERNAME, criteria.userName),
                CriterionTranslator.translate(t.USERNAME_KEY, criteria.loginKey),
                CriterionTranslator.translate(t.NAME, criteria.name),
                CriterionTranslator.translate(t.ROLES, criteria.roles),
                CriterionTranslator.anyOf(criteria.anyOf) { conditions(t, it) },
            )
        )
    }
}
