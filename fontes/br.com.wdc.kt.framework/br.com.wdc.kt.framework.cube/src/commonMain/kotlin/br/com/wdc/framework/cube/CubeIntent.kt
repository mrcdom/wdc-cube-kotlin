package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.util.QueryStringBuilder
import br.com.wdc.framework.cube.util.QueryStringParser
import br.com.wdc.framework.cube.util.elementsOf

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
