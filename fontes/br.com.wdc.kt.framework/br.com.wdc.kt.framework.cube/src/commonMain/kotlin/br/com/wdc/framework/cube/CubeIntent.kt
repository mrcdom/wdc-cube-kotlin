package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.lang.Coded
import br.com.wdc.framework.commons.lang.IsoText
import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.util.QueryStringBuilder
import br.com.wdc.framework.cube.util.QueryStringParser
import br.com.wdc.framework.cube.util.elementsOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** A parameter that is not a number gives the default, and the log says so. */
private val logger = Log.getLogger("CubeIntent")

class CubeIntent {

    /**
     * Where the intent goes. During a navigation it is the target for every step on the way, and after it the last
     * target set, a redirect's included: a presenter reads its own place from its keys (ADR 0139).
     */
    var place: CubePlace? = null

    internal val parameters: MutableMap<String, Any?> = LinkedHashMap()

    private var attributes: MutableMap<String, Any?>? = null

    /** Another intent with the same place, parameters and attributes, which can change apart from this one. */
    internal fun copy(): CubeIntent {
        val copy = CubeIntent()
        copy.place = place
        copy.parameters.putAll(parameters)
        attributes?.let { copy.attributes = HashMap(it) }
        return copy
    }

    // :: Attributes

    fun setAttribute(name: String, value: Any?) {
        val attrs = attributes ?: HashMap<String, Any?>().also { attributes = it }
        attrs[name] = value
    }

    fun getAttribute(name: String): Any? = attributes?.get(name)

    fun removeAttribute(name: String): Any? = attributes?.remove(name)

    fun setScopeSlot(name: String, slot: ScopeSlot?) {
        if (slot == null) removeAttribute(name) else setAttribute(name, slot)
    }

    fun getScopeSlot(name: String): ScopeSlot? = getAttribute(name) as? ScopeSlot

    /**
     * Shows [scope] in the slot offered under [slotName]. A slot never comes from the address: the parent offers it in
     * the same navigation, so a missing one is a mistake in the parent, and this fails naming [place]: the presenter's
     * own, which its keys pass. It is not the intent's place, which during a navigation is the target (ADR 0139).
     */
    fun showScope(slotName: String, scope: Scope, place: CubePlace?) {
        val slot = getScopeSlot(slotName) ?: error("${place?.name ?: "?"}: no slot was offered by its parent")
        slot.setScope(scope)
    }

    // :: Parameters

    fun clearParameters() {
        parameters.clear()
    }

    fun removeParameter(name: String): Any? = parameters.remove(name)

    fun setParameter(name: String, value: Any?) {
        if (value == null) parameters.remove(name)
        else parameters[name] = value
    }

    /** The parameter as kept: a name repeated in the query keeps every value, in a list. */
    fun getParameterValue(name: String): Any? = parameters[name]

    // The getParameterAs* read one value: of a name repeated in the query, or set as a list or an array, the first.
    internal fun firstValue(name: String): Any? = parameters[name].let { value ->
        val elements = elementsOf(value)
        if (elements == null) value else elements.firstOrNull()
    }

    fun getParameterAsString(name: String, defaultValue: String? = null): String? {
        val value = firstValue(name) ?: return defaultValue
        return value.toString()
    }

    fun getParameterAsDouble(name: String, defaultValue: Double? = null): Double? {
        val value = firstValue(name)
        if (value is Double) return value
        if (value != null) {
            try { return value.toString().toDouble() }
            catch (e: NumberFormatException) { logger.warn("NumberFormatException: {}", e.message) }
        }
        return defaultValue
    }

    fun getParameterAsFloat(name: String, defaultValue: Float? = null): Float? {
        val value = firstValue(name)
        if (value is Float) return value
        if (value != null) {
            try { return value.toString().toFloat() }
            catch (e: NumberFormatException) { logger.warn("NumberFormatException: {}", e.message) }
        }
        return defaultValue
    }

    fun getParameterAsLong(name: String, defaultValue: Long? = null): Long? {
        val value = firstValue(name)
        if (value is Long) return value
        if (value != null) {
            try { return value.toString().toLong() }
            catch (e: NumberFormatException) { logger.warn("NumberFormatException: {}", e.message) }
        }
        return defaultValue
    }

    fun getParameterAsInteger(name: String, defaultValue: Int? = null): Int? {
        val value = firstValue(name)
        if (value is Int) return value
        if (value != null) {
            try { return value.toString().toInt() }
            catch (e: NumberFormatException) { logger.warn("NumberFormatException: {}", e.message) }
        }
        return defaultValue
    }

    fun getParameterAsShort(name: String, defaultValue: Short? = null): Short? {
        val value = firstValue(name)
        if (value is Short) return value
        if (value != null) {
            try { return value.toString().toShort() }
            catch (e: NumberFormatException) { logger.warn("NumberFormatException: {}", e.message) }
        }
        return defaultValue
    }

    fun getParameterAsByte(name: String, defaultValue: Byte? = null): Byte? {
        val value = firstValue(name)
        if (value is Byte) return value
        if (value != null) {
            try { return value.toString().toByte() }
            catch (e: NumberFormatException) { logger.warn("NumberFormatException: {}", e.message) }
        }
        return defaultValue
    }

    fun getParameterAsCharacter(name: String, defaultValue: Char? = null): Char? {
        val value = firstValue(name)
        if (value is Char) return value
        if (value != null) {
            val svalue = value.toString()
            return if (svalue.isBlank()) defaultValue else svalue[0]
        }
        return defaultValue
    }

    /**
     * Sets an enum's constant by its code ([Coded.codeOf]: its name in lower camel case, or the code the enum gives
     * it), as a person reads and keeps the address; `null` takes the parameter away.
     */
    fun setParameter(name: String, value: Enum<*>?) = setParameter(name, value?.let(Coded::codeOf) as Any?)

    /**
     * The constant of [E] whose code ([Coded.codeOf]) the parameter holds; [defaultValue] when there is none, or a code
     * no constant has: an address is the user's to type.
     */
    inline fun <reified E : Enum<E>> getParameterAsEnum(name: String, defaultValue: E? = null): E? =
        Coded.of(enumValues<E>().asList(), getParameterAsString(name)) ?: defaultValue

    /**
     * Sets a list's order by its terms' codes, comma-separated (`unitPrice:desc,name`, [SortTerm.code]); no terms take
     * the parameter away.
     */
    fun setSortParameter(name: String, terms: List<SortTerm<*>>?) =
        setParameter(name, terms?.takeIf { it.isNotEmpty() }?.joinToString(",") { it.code } as Any?)

    /**
     * The terms of the order the parameter holds, over [F]: those that do not read (a field without the code, another
     * direction) and a field a second time are dropped, and at most [max] kept; none when it is absent. An address is
     * the user's to type.
     */
    inline fun <reified F : Enum<F>> getParameterAsSort(name: String, max: Int): List<SortTerm<F>> =
        getParameterAsSort(name, enumValues<F>().asList(), max)

    /** [getParameterAsSort] over [fields]. */
    fun <F : Enum<F>> getParameterAsSort(name: String, fields: List<F>, max: Int): List<SortTerm<F>> {
        val text = getParameterAsString(name) ?: return emptyList()
        return text.split(',').mapNotNull { SortTerm.ofCode(it, fields) }.distinctBy { it.field }.take(max)
    }

    /**
     * Sets a list's page, counted from 1 as a person counts: the first page, and any before it, takes the parameter
     * away, so the address of the first page names none.
     */
    fun setPageParameter(name: String, page: Int) = setParameter(name, page.takeIf { it > 1 } as Any?)

    /**
     * The page the parameter holds, counted from 1: 1 when there is none, or a text that is no page (`0`, `-2`, `x`,
     * `1.5`). A number too large for an [Int] is [Int.MAX_VALUE], a page past any list as `99999999` is: a page past
     * the list's last is the list's to bring back to its last ([br.com.wdc.framework.commons.util.PageCount.clamp]),
     * however large. An address is the user's to type.
     */
    fun getParameterAsPage(name: String): Int {
        val digits = getParameterAsString(name)?.trimStart('0') ?: return 1
        if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return 1
        // more digits than a Long holds is past any list too
        if (digits.length > MAX_PAGE_DIGITS) return Int.MAX_VALUE
        return digits.toLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** Sets a day, ISO 8601 (`2026-12-29`, [IsoText]); `null` takes the parameter away. */
    fun setParameter(name: String, value: LocalDate?) = setParameter(name, IsoText.of(value) as Any?)

    /** Sets a moment of a day, with its seconds (`2026-12-29T09:30:00`); `null` takes the parameter away. */
    fun setParameter(name: String, value: LocalDateTime?) = setParameter(name, IsoText.of(value) as Any?)

    /** Sets a time of day, with its seconds (`09:30:00`); `null` takes the parameter away. */
    fun setParameter(name: String, value: LocalTime?) = setParameter(name, IsoText.of(value) as Any?)

    /**
     * The day the parameter holds (`2026-12-29`); [defaultValue] when there is none, or a text that is no real day
     * (`2026-13-45`): an address is the user's to type.
     */
    fun getParameterAsDate(name: String, defaultValue: LocalDate? = null): LocalDate? =
        IsoText.date(getParameterAsString(name)) ?: defaultValue

    /** The moment the parameter holds, its seconds optional; [defaultValue] for none, or a text that is no moment. */
    fun getParameterAsDateTime(name: String, defaultValue: LocalDateTime? = null): LocalDateTime? =
        IsoText.dateTime(getParameterAsString(name)) ?: defaultValue

    /** The time the parameter holds, its seconds optional; [defaultValue] for none, or a text that is no time. */
    fun getParameterAsTime(name: String, defaultValue: LocalTime? = null): LocalTime? =
        IsoText.time(getParameterAsString(name)) ?: defaultValue

    /** The parameters as the address writes them, after its `?` (`name=value&…`, [QueryStringBuilder]): empty with none. */
    val queryString: String
        get() = if (parameters.isEmpty()) "" else QueryStringBuilder().apply { append(parameters) }.toString()

    /**
     * Whether this intent goes through [place]: it is the intent's place or one of the places above it, from the root
     * down. A place appears in a path once, so a guard over several places asks for the one it guards, and a shell for
     * the section a screen belongs to. It needs a place of the tree, as a navigation, keys or [CubeApplication.newIntent]
     * set it: the place [parse] makes only carries a name, and goes through nothing but itself.
     */
    fun goesThrough(place: CubePlace?): Boolean {
        val own = this.place ?: return false
        if (place == null) return false
        return own == place || (own is CubeTreePlace && place in own.path)
    }

    /**
     * `place?name=value&…`, each name and value percent-encoded from its UTF-8 bytes ([QueryStringBuilder]); the
     * place's name alone (`unknown` with none) when there are no parameters. It is the address
     * [CubeApplication.flip] takes, and during a navigation, the address the navigation goes to.
     */
    override fun toString(): String {
        val name = place?.name ?: "unknown"
        val qs = queryString
        return if (qs.isEmpty()) name else "$name?$qs"
    }

    companion object {
        fun parse(placeStr: String?): CubeIntent {
            val intent = CubeIntent()
            if (!placeStr.isNullOrBlank()) {
                val parts = placeStr.split("?", limit = 2)
                intent.place = GenericPlace(-1, parts[0])
                if (parts.size > 1) {
                    QueryStringParser.parse(intent, parts[1])
                }
            } else {
                intent.place = GenericPlace(-1, "unknown")
            }
            return intent
        }
    }
}

private class GenericPlace(
    override val id: Int,
    override val name: String,
) : CubePlace {
    override fun <A : CubeApplication> presenterFactory(): (A) -> CubePresenter =
        throw AssertionError("Must not be invoked")
}

/** The digits a page of an address may have and still be read as a `Long`: more is past any list. */
private const val MAX_PAGE_DIGITS = 18
