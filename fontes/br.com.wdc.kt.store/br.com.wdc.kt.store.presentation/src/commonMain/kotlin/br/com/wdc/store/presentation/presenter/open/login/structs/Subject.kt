package br.com.wdc.store.presentation.presenter.open.login.structs

import br.com.wdc.framework.commons.serialization.Externalizable
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.InputCoerceUtils

class Subject : Externalizable {

    var id: Long? = null
    var nickName: String? = null

    /** The names of the user's roles, as the session says. */
    var roles: Set<String> = emptySet()

    /** Whether the user holds any of [wanted]: what a screen offers; the action checks it again on the server. */
    fun holdsAny(wanted: Collection<String>): Boolean = wanted.any { it in roles }

    override fun writeExternal(out: ExtensibleObjectOutput) {
        out.beginObject()
            .name("id").value(id!!)
            .name("nickName").value(nickName)
            .name("roles").beginArray().also { out -> roles.sorted().forEach { out.value(it) } }.endArray()
            .endObject()
    }

    override fun readExternal(input: ExtensibleObjectInput) {
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "id" -> id = InputCoerceUtils.asLong(input)
                "nickName" -> nickName = InputCoerceUtils.asString(input)
                "roles" -> {
                    val read = LinkedHashSet<String>()
                    input.beginArray()
                    while (input.hasNext()) InputCoerceUtils.asString(input)?.let(read::add)
                    input.endArray()
                    roles = read
                }
                else -> input.skipValue()
            }
        }
        input.endObject()
    }
}
