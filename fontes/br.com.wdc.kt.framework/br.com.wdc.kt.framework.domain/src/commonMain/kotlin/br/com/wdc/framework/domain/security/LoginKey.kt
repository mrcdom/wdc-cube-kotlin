package br.com.wdc.framework.domain.security

/**
 * The login as an application compares it: two logins with the same key are the same login.
 *
 * A login is kept as it was written (what the screens show), and beside it its key, which the database keeps unique
 * and a sign-in looks the user up by. **This is the one place that says what the key is**: the users' repository
 * writes it with every login it writes, the sign-in computes it from the name typed, and the count of failed sign-ins
 * and the challenges are kept under it (`framework-auth`) — so "Admin " signs in as `admin`, no one can register
 * `ADMIN` beside `admin`, and neither database has a rule of its own for what lower case is.
 */
object LoginKey {

    /**
     * The longest login: one rule for every table that keeps a login, a session's and a sign-in's included, so a login
     * that is stored can always sign in.
     */
    const val MAX_LENGTH = 100

    /**
     * The width of a column that keeps the key: twice the login's. Lower case can be longer than the text it comes
     * from (`İ` becomes two characters), and never more than twice as long.
     */
    const val COLUMN_WIDTH = 510

    /**
     * [userName] without the white space around it (the no-break spaces included), in lower case — the same on every
     * machine, whatever its locale.
     */
    fun of(userName: String): String = userName.trim().lowercase()
}
