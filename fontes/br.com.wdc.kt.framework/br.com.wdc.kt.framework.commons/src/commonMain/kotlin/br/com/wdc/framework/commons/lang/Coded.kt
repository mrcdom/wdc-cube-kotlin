package br.com.wdc.framework.commons.lang

/**
 * How an enum's constant is written where a person reads, types and keeps it: the address (`?pd-tab=reviews`). A
 * request, an event and a scope carry its name; the address carries its code.
 *
 * A constant's code is its name in lower camel case (`UNIT_PRICE` → `unitPrice`, `NAME` → `name`). An enum whose
 * codes must be others, kept from an older address or shorter than the name, implements `Coded` and gives each
 * constant its own (`DAYS_7("7d")`); a code is the constant's alone, never blank.
 *
 * What an address says is the user's: a code no constant has reads as none ([of]), and the place's default applies.
 */
interface Coded {

    /** The constant's code, as the address holds it. */
    val code: String

    companion object {
        /** [value]'s code: its own when it is [Coded], else its name in lower camel case. */
        fun codeOf(value: Enum<*>): String = if (value is Coded) value.code else lowerCamel(value.name)

        /** The constant of [constants] whose [code][codeOf] is [code], spaces around it aside; `null` for none. */
        fun <E : Enum<E>> of(constants: List<E>, code: String?): E? {
            val trimmed = code?.trim() ?: return null
            return constants.firstOrNull { codeOf(it) == trimmed }
        }

        /** `UNIT_PRICE` → `unitPrice`, `DAYS_7` → `days7`; a name not all in capitals stays as it is. */
        fun lowerCamel(name: String): String {
            if (name != name.uppercase()) return name
            return name.lowercase().split('_').filter { it.isNotEmpty() }.mapIndexed { i, part ->
                if (i == 0) part else part.replaceFirstChar { it.uppercaseChar() }
            }.joinToString("")
        }
    }
}
