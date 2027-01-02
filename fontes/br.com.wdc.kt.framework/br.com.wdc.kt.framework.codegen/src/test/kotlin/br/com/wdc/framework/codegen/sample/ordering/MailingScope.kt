package br.com.wdc.framework.codegen.sample.ordering

import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope

/** A sample application: its package holds a list ordered by terms. */
class MailingApp

/** What the mailings order by. */
enum class MailingSort {
    /** By name. */
    NAME,

    /** By when it went out. */
    SENT_AT,
}

/** The mailings, ordered by the columns the user picked. */
class MailingScope : Scope() {
    companion object {
        const val CLASS_ID = "0f5e7a2c91d4"
    }

    /** The order shown. */
    var sort: List<SortTerm<MailingSort>> by prop(emptyList())

    /** The first term alone, as a header shows it. */
    var first: SortTerm<MailingSort>? by prop(null)

    /** Orders the list by the terms, from the first page. */
    val onSort = eventOf(1, FormParam.asSort<MailingSort>("p.sort"))
}
