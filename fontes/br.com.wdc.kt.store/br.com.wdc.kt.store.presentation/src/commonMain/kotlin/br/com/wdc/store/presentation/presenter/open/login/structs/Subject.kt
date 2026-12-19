package br.com.wdc.store.presentation.presenter.open.login.structs

import br.com.wdc.framework.commons.serialization.Externalizable
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.InputCoerceUtils

class Subject : Externalizable {

    var id: Long? = null
    var nickName: String? = null

    /**
     * What the user was when the sign-in was proved ([AuthResult.userStamp][br.com.wdc.store.domain.security.AuthResult.userStamp]),
     * where the presenters run in the server's own process; `null` everywhere else. Not kept between runs.
     */
    var stamp: String? = null

    override fun writeExternal(out: ExtensibleObjectOutput) {
        out.beginObject()
            .name("id").value(id!!)
            .name("nickName").value(nickName)
            .endObject()
    }

    override fun readExternal(input: ExtensibleObjectInput) {
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "id" -> id = InputCoerceUtils.asLong(input)
                "nickName" -> nickName = InputCoerceUtils.asString(input)
                else -> input.skipValue()
            }
        }
        input.endObject()
    }
}
