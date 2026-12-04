package br.com.wdc.framework.cube

import br.com.wdc.framework.cube.util.QueryStringBuilder
import br.com.wdc.framework.cube.util.QueryStringParser

class CubeIntent {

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

    // :: Parameters

    fun clearParameters() {
        parameters.clear()
    }

    fun removeParameter(name: String): Any? = parameters.remove(name)

    fun setParameter(name: String, value: Any?) {
        if (value == null) parameters.remove(name)
        else parameters[name] = value
    }

    fun getParameterValue(name: String): Any? = parameters[name]

    fun getParameterAsString(name: String, defaultValue: String? = null): String? {
        val value = parameters[name] ?: return defaultValue
        return value.toString()
    }

    fun getParameterAsDouble(name: String, defaultValue: Double? = null): Double? {
        val value = parameters[name]
        if (value is Double) return value
        if (value != null) {
            try { return value.toString().toDouble() }
            catch (_: NumberFormatException) { /* ignored */ }
        }
        return defaultValue
    }

    fun getParameterAsFloat(name: String, defaultValue: Float? = null): Float? {
        val value = parameters[name]
        if (value is Float) return value
        if (value != null) {
            try { return value.toString().toFloat() }
            catch (_: NumberFormatException) { /* ignored */ }
        }
        return defaultValue
    }

    fun getParameterAsLong(name: String, defaultValue: Long? = null): Long? {
        val value = parameters[name]
        if (value is Long) return value
        if (value != null) {
            try { return value.toString().toLong() }
            catch (_: NumberFormatException) { /* ignored */ }
        }
        return defaultValue
    }

    fun getParameterAsInteger(name: String, defaultValue: Int? = null): Int? {
        val value = parameters[name]
        if (value is Int) return value
        if (value != null) {
            try { return value.toString().toInt() }
            catch (_: NumberFormatException) { /* ignored */ }
        }
        return defaultValue
    }

    fun getParameterAsShort(name: String, defaultValue: Short? = null): Short? {
        val value = parameters[name]
        if (value is Short) return value
        if (value != null) {
            try { return value.toString().toShort() }
            catch (_: NumberFormatException) { /* ignored */ }
        }
        return defaultValue
    }

    fun getParameterAsByte(name: String, defaultValue: Byte? = null): Byte? {
        val value = parameters[name]
        if (value is Byte) return value
        if (value != null) {
            try { return value.toString().toByte() }
            catch (_: NumberFormatException) { /* ignored */ }
        }
        return defaultValue
    }

    fun getParameterAsCharacter(name: String, defaultValue: Char? = null): Char? {
        val value = parameters[name]
        if (value is Char) return value
        if (value != null) {
            val svalue = value.toString()
            return if (svalue.isBlank()) defaultValue else svalue[0]
        }
        return defaultValue
    }

    /** `place?name=value&…`, each name and value percent-encoded from its UTF-8 bytes ([QueryStringBuilder]). */
    override fun toString(): String {
        val placeName = place?.placeName ?: "unknown"
        if (parameters.isEmpty()) return placeName
        val qs = QueryStringBuilder().apply { append(parameters) }.toString()
        return if (qs.isEmpty()) placeName else "$placeName?$qs"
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
    override val placeName: String,
) : CubePlace {
    override fun <A : CubeApplication> presenterFactory(): (A) -> CubePresenter =
        throw AssertionError("Must not be invoked")
}
