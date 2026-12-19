package br.com.wdc.store.persistence.security

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.store.domain.security.SecurityContext
import java.time.Instant

class AccessContext(
    val sessionId: String,
    override val userId: Long?,
    override val userName: String?,
    override val roles: Set<String>,
    val expiresAt: Instant,
    val refreshToken: String,
    val intentSignSecret: String,
) : SecurityContext {

    override fun writeExternal(out: ExtensibleObjectOutput) {
        out.beginObject()
        userId?.let { out.name("userId").value(it) }
        userName?.let { out.name("userName").value(it) }
        if (roles.isNotEmpty()) {
            out.name("roles").beginArray()
            roles.forEach { out.value(it) }
            out.endArray()
        }
        out.endObject()
    }

    override fun readExternal(input: ExtensibleObjectInput) {
        throw UnsupportedOperationException("An AccessContext is made by the server, not read")
    }
}
