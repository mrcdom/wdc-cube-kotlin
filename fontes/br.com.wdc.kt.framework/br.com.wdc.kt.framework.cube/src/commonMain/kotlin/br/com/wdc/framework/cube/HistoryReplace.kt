package br.com.wdc.framework.cube

/**
 * What the next address the application publishes does to the history, as the application asked: it takes the place
 * of the current entry ([CubeApplication.replaceHistoryEntry]), and of the entries just before it whose place is
 * under [upTo] ([CubeApplication.replaceHistoryEntries]): a record deleted from a dialog over it leaves none of its
 * entries behind. A host with a history takes it once per publication ([CubeApplication.takeHistoryReplacement]) and
 * applies it with [entriesBefore].
 *
 * @param placesUnder the names of the application's places under [upTo], itself among them; none without it
 */
class HistoryReplace(
    /** The place whose entries go too; `null` for the current entry alone. */
    val upTo: CubeTreePlace?,
    placesUnder: Set<String>,
) {

    /** The names of the application's places under [upTo], itself among them; none without it. */
    val placesUnder: Set<String> = placesUnder.toSet()

    /** Whether the address names a place under [upTo]: its name is the text before its `'?'`. */
    fun covers(address: String?): Boolean {
        if (address == null || placesUnder.isEmpty()) return false
        return address.substringBefore('?') in placesUnder
    }

    /**
     * How many of the entries before the current one the address takes the place of too: of [before], the first to
     * the last (the one just before the current), those at its end that are under [upTo]. The address lands on the
     * earliest of them; when it equals the entry before them, the host steps back onto that one instead.
     */
    fun entriesBefore(before: List<String>): Int = before.asReversed().takeWhile { covers(it) }.size

    override fun equals(other: Any?): Boolean =
        other is HistoryReplace && other.upTo === upTo && other.placesUnder == placesUnder

    override fun hashCode(): Int = 31 * (upTo?.hashCode() ?: 0) + placesUnder.hashCode()

    override fun toString(): String = "HistoryReplace(upTo=$upTo, placesUnder=$placesUnder)"

    companion object {
        /** The current entry alone. */
        val CURRENT: HistoryReplace = HistoryReplace(null, emptySet())
    }
}
