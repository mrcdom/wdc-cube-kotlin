package br.com.wdc.store.presentation.presenter.open.login.structs

/** Who is signed in, as the session says: held by the application while it lives, and kept nowhere between runs. */
class Subject {

    var id: Long? = null
    var nickName: String? = null

    /** The names of the user's roles, as the session says. */
    var roles: Set<String> = emptySet()

    /** Whether the user holds any of [wanted]: what a screen offers; the action checks it again on the server. */
    fun holdsAny(wanted: Collection<String>): Boolean = wanted.any { it in roles }
}
