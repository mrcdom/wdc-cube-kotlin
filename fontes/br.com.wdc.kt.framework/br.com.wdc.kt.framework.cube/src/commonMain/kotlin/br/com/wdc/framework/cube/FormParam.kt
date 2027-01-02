package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.lang.CoerceUtils
import br.com.wdc.framework.commons.lang.IsoText
import br.com.wdc.framework.commons.lang.SortTerm
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * One value an event reads from the form data a remote view sends with it: the name it goes by and how it converts.
 * The scope declares it with the event (`val onAddToCart = eventOf(2, FormParam.asInt("p.quantity"))`, [Scope.eventOf]).
 * A [ciphered] one (a password) comes ciphered with the key of the client's connection, and the application deciphers
 * it ([CubeApplication.decipherClientValue]): it is read only as the event's argument, never kept in the scope.
 */
class FormParam<T> private constructor(
    val name: String,
    /** Whether the client ciphers the value with the key of its connection ([ciphered]). */
    val ciphered: Boolean,
    /**
     * Whether a form field may hold it ([Scope.field]): not the files the user chose ([files], [file]) nor a list's
     * order ([asSort]), which a view's state does not carry as its writer sends them.
     */
    internal val fitsAField: Boolean = true,
    private val decode: (app: CubeApplication?, value: Any?) -> T,
) {

    /**
     * The value of the field in the form data, converted; [app] deciphers a [ciphered] one.
     *
     * @throws ClientInputException if the value does not convert: the client sent what the action cannot take
     * @throws IllegalStateException if it is [ciphered] and no [app] is given: the server's mistake
     * @throws UnsupportedOperationException if it is [ciphered] and [app] takes no ciphered values: the server's too
     */
    fun read(formData: Map<String, Any?>, app: CubeApplication? = null): T {
        // the server's mistake, not the client's: a ciphered value read by a scope no application holds
        check(!ciphered || app != null) { "form value '$name' is ciphered, and no application deciphers it" }
        return try {
            decode(app, formData[name])
        } catch (e: ClientInputException) {
            throw e
        } catch (e: UnsupportedOperationException) {
            // an application that takes no ciphered values was sent one: the server's mistake; any other decoder's is
            // the client's, as every other failure of a conversion
            if (ciphered) throw e
            throw ClientInputException("form value '$name' does not convert: ${e.message}", e)
        } catch (e: Exception) {
            throw ClientInputException("form value '$name' does not convert: ${e.message}", e)
        }
    }

    companion object {
        fun asLong(name: String): FormParam<Long?> = of(name) { whole(it, CoerceUtils::asLong) }
        fun asInt(name: String): FormParam<Int?> = of(name) { whole(it, CoerceUtils::asInteger) }
        fun asString(name: String): FormParam<String?> = of(name) { CoerceUtils.asString(it) }

        /**
         * A day, as the view contract sends it (`2026-12-29`, [IsoText]). An absent value, `null` and `""` read as
         * `null`: none, as a cleared `<input type="date">` sends; a text that is no real day does not convert.
         */
        fun asDate(name: String): FormParam<LocalDate?> = iso(name, "day", IsoText::date)

        /** A moment of a day (`2026-12-29T09:30:00`, its seconds optional), read as [asDate] reads a day. */
        fun asDateTime(name: String): FormParam<LocalDateTime?> = iso(name, "moment of a day", IsoText::dateTime)

        /** A time of day (`09:30:00`, its seconds optional), read as [asDate] reads a day. */
        fun asTime(name: String): FormParam<LocalTime?> = iso(name, "time of day", IsoText::time)

        /** The most of a client's text a failure to convert it repeats. */
        internal const val QUOTED_MAX = 40

        /** [text] in quotes, cut at [QUOTED_MAX] characters: a log line does not carry what a client sent whole. */
        @PublishedApi
        internal fun quoted(text: String): String =
            if (text.length <= QUOTED_MAX) "'$text'" else "'${text.take(QUOTED_MAX)}…'"

        /**
         * [value] read by [read]; a text that is no whole number is named as [quoted] names it. The parser's own
         * failure is not kept as the cause: its message carries the client's text whole.
         */
        private fun <T : Any> whole(value: Any?, read: (Any?) -> T?): T? = try {
            read(value)
        } catch (_: NumberFormatException) {
            throw IllegalArgumentException("${quoted(value.toString())} is no whole number")
        }

        private fun <T : Any> iso(name: String, what: String, read: (String) -> T?): FormParam<T?> = of(name) { value ->
            val text = CoerceUtils.asString(value)
            if (text.isNullOrEmpty()) return@of null
            read(text) ?: throw IllegalArgumentException("${quoted(text)} is no $what")
        }

        /**
         * The files the user chose in one gesture, as the client tells them ([ChosenFile]): a list of
         * `{"id", "name", "size", "type"}`. The content stays with the client until a presenter reads it.
         */
        fun files(name: String): FormParam<List<ChosenFile>> = FormParam(name, false, false) { _, value ->
            chosenFiles(value)
        }

        /** One file the user chose ([files]); a list with more than one does not convert. */
        fun file(name: String): FormParam<ChosenFile> = FormParam(name, false, false) { _, value ->
            val files = chosenFiles(value)
            require(files.size == 1) { "one file expected, ${files.size} sent" }
            files[0]
        }

        /** At most this many files in one gesture. */
        const val MAX_FILES = 100

        private fun chosenFiles(value: Any?): List<ChosenFile> {
            require(value is List<*>) { "a list of files expected" }
            require(value.size <= MAX_FILES) { "${value.size} files, more than $MAX_FILES" }
            return value.map { item ->
                val file = item as? Map<*, *>
                val id = file?.get("id") as? String
                val fileName = file?.get("name") as? String
                val size = file?.get("size") as? Number
                require(id != null && id.isNotBlank() && id.length <= 64 && fileName != null && fileName.length <= 255 && size != null) {
                    "a file is {id, name, size, type}"
                }
                val type = (file["type"] as? String)?.takeIf { it.length <= 255 } ?: ""
                ChosenFile(id, fileName, size.toLong(), type)
            }
        }

        /**
         * A constant of the enum [E], by its name (what the scope writes and the view contract sends). An absent value,
         * `null` and `""` read as `null`: none, as an "every one" choice sends; a name [E] does not have does not
         * convert.
         */
        inline fun <reified E : Enum<E>> asEnum(name: String): FormParam<E?> = of(name) { value ->
            val text = CoerceUtils.asString(value)
            if (text.isNullOrEmpty()) return@of null
            enumValues<E>().firstOrNull { it.name == text }
                ?: throw IllegalArgumentException("${quoted(text)} is no ${E::class.simpleName}")
        }

        /**
         * A list's order, as the view contract sends it: its terms by their fields' names, comma-separated
         * (`UNIT_PRICE:desc,NAME`, [SortTerm.wire]). An absent value, `null` and `""` read as no terms; a field [F]
         * does not have, another direction or more than [MAX_SORT_TERMS] terms does not convert.
         */
        inline fun <reified F : Enum<F>> asSort(name: String): FormParam<List<SortTerm<F>>> =
            asSort(name, enumValues<F>().asList())

        /** [asSort] over [fields]. */
        fun <F : Enum<F>> asSort(name: String, fields: List<F>): FormParam<List<SortTerm<F>>> =
            FormParam(name, false, false) { _, value -> sortTerms(value, fields) }

        private fun <F : Enum<F>> sortTerms(value: Any?, fields: List<F>): List<SortTerm<F>> {
            val text = CoerceUtils.asString(value)
            if (text.isNullOrEmpty()) return emptyList()
            val parts = text.split(',')
            require(parts.size <= MAX_SORT_TERMS) { "${parts.size} terms, more than $MAX_SORT_TERMS" }
            return parts.map { part ->
                // a view's typed input: the spaces around a term say nothing
                SortTerm.ofWire(part.trim(), fields)
                    ?: throw IllegalArgumentException("${quoted(part)} is no term of the order")
            }
        }

        /** At most this many terms in an order an event sends. */
        const val MAX_SORT_TERMS = 16

        /** A value with its own conversion. */
        fun <T> of(name: String, decode: (Any?) -> T): FormParam<T> = FormParam(name, false) { _, value -> decode(value) }

        /**
         * A text the client ciphers with the key of its connection (a password): the application deciphers it
         * ([CubeApplication.decipherClientValue]). One the client did not send does not convert either.
         */
        fun ciphered(name: String): FormParam<String> = FormParam(name, true) { app, value ->
            val text = CoerceUtils.asString(value) ?: throw ClientInputException("form value '$name' is ciphered and was not sent")
            app!!.decipherClientValue(text)
        }
    }
}
