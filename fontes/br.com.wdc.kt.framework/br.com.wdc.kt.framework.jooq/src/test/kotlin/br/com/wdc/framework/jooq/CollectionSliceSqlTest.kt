package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.projection.ProjectionList
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.jooq.SQLDialect
import org.jooq.impl.DSL

/**
 * The SQL the builder makes is the best each database takes. The slice of a collection is cut in a derived table where
 * one may refer to the parent row — PostgreSQL: the rows are read once —, and by an `IN` over the primary key where it
 * may not (H2, which takes neither a correlated derived table nor `LATERAL`).
 */
class CollectionSliceSqlTest {

    /** The SQL of an author with a slice of their books, as the dialect renders it. */
    private fun slicedBooksSql(dialect: SQLDialect): String {
        val library = Library { DSL.using(dialect) }
        val projection = Author(
            id = 1L,
            books = ProjectionList(Book(id = 1L), BookCriteria().withOrderBy(BookCriteria.OrderBy.MOST_EXPENSIVE_FIRST), limit = 5, offset = 1),
        )
        return library.authorQuery.select(projection) { t, q -> q.where(t.ID.eq(1L)) }
            .getSQL()
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
    }

    @Test
    fun onPostgres_theSliceIsCutInADerivedTable_readOnce() {
        val sql = slicedBooksSql(SQLDialect.POSTGRES)
        assertTrue(sql.contains("from (select"), sql)
        assertFalse(sql.contains(" in (select"), "no second read by key: $sql")
        assertTrue(Regex(".*from \\(select .* order by .* offset .*\\) as .*").matches(sql), "ordered and cut in the derived table: $sql")
    }

    @Test
    fun onH2_theSliceIsAnInOverTheKey() {
        val sql = slicedBooksSql(SQLDialect.H2)
        assertTrue(sql.contains(" in (select"), sql)
        assertFalse(sql.contains("from (select"), sql)
    }
}
