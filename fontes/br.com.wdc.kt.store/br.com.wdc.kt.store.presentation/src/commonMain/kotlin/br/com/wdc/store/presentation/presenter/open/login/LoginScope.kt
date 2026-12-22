package br.com.wdc.store.presentation.presenter.open.login

import br.com.wdc.framework.cube.EventOf2
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.presentation.i18n.Message

class LoginScope : Scope() {

    companion object {
        /** The client component that paints this scope in a remote view: its id in the bridge protocol. */
        const val CLASS_ID = "c677cda52d14"
    }

    var userName: String? by field(null)
    var error: ScopeError<Message>? by field(null)
    var loading: Boolean by field(false)

    /**
     * Signs in with the user name and the password the user typed. A remote view sends the password ciphered with the
     * key of its connection, and the application deciphers it ([FormParam.ciphered]): it is the event's argument, and
     * is never kept in the scope.
     */
    val onEnter: EventOf2<String?, String> = eventOf2(1, FormParam.string("p.userName"), FormParam.ciphered("p.password"))
}
