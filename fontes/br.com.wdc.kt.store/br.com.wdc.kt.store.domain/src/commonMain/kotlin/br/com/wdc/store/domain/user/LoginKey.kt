package br.com.wdc.store.domain.user

/**
 * The login as the Store compares it: two logins with the same key are the same login.
 *
 * A login is kept as it was written (`EN_USER.USERNAME`, what the screens show), and beside it its key
 * (`EN_USER.USERNAME_KEY`), which the database keeps unique and a sign-in looks the user up by. **This is the only
 * place that says what the key is**: the repository writes it with every login it writes, the sign-in computes it from
 * the name that was typed, and the count of failed sign-ins is kept under it — so "Admin " signs in as `admin`, no one
 * can register `ADMIN` beside `admin`, and neither database has a rule of its own for what lower case is.
 */
object LoginKey {

    /**
     * The longest login: one rule for every table that keeps a login, a session's and a sign-in's included, so a login
     * that is stored can always sign in.
     */
    const val MAX_LENGTH = 100

    /**
     * The width of `EN_USER.USERNAME_KEY`: twice the login's column. Lower case can be longer than the text it comes
     * from (`İ` becomes two characters), and never more than twice as long.
     */
    const val COLUMN_WIDTH = 510

    /** [userName] without the white space around it, in lower case — the same on every machine, whatever its locale. */
    fun of(userName: String): String = userName.trim().lowercase()
}
