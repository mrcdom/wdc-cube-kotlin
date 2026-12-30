package br.com.wdc.store.domain.user

import br.com.wdc.framework.commons.util.AtomicRef
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.repository.Repository

interface UserRepository : Repository<User, UserCriteria, Long> {

    /** All fields **except the password** — whoever needs the digest asks for it explicitly. */
    override fun ownFieldsProjection(): User {
        return User().apply {
            id = PV.i64
            userName = PV.str
            name = PV.str
            roles = PV.str
        }
    }

    override suspend fun fetchById(id: Long, projection: User?): User? =
        fetch(UserCriteria().withUserId(id).withProjection(projection ?: ownFieldsProjection()), 0, 1).firstOrNull()

    companion object {
        val BEAN = AtomicRef<UserRepository>()
    }
}
