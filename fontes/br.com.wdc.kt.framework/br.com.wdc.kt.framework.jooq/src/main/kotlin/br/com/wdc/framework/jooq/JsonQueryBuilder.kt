package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.criteria.TextCriterion
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.pagination.Counted
import br.com.wdc.framework.domain.repository.DistinctValues
import br.com.wdc.framework.domain.repository.QueryAmbient
import br.com.wdc.framework.domain.projection.HasCriteria
import br.com.wdc.framework.domain.projection.HasSlice
import br.com.wdc.framework.domain.repository.RowCap
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.jooq.InsertReturningStep
import java.util.UUID
import java.time.format.DateTimeParseException
import java.util.Base64
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Instant
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Param
import org.jooq.Record1
import org.jooq.SelectJoinStep
import org.jooq.SelectQuery
import org.jooq.SortField
import org.jooq.Table
import org.jooq.impl.DSL

/**
 * Declarative bean ↔ jOOQ table mapping, with JSON projection.
 *
 * Generates `SELECT <JSON object> FROM <table> WHERE …` — **one text column per row**, with the complete
 * object, including nested relations, which go in as a correlated scalar subquery (no N+1).
 *
 * - **Projection:** the projection bean says what to bring — non-null field = "include this column". The id is
 *   not forced here; the repository guarantees it.
 * - **Reflection-free reading:** each field registers how it is read from JSON; an unknown name, unexpected type
 *   or `null` is skipped (the field stays `null`).
 * - **[lazy]:** defers registering relations until first use, which breaks the circular dependency between
 *   the mappings of two entities that refer to each other.
 *
 * For writing, [JsonQuery.insert] builds the `INSERT` from the same fields ([JsonQuery.fields]) and reads the
 * inserted row back through this projection. `UPDATE` and `DELETE` use jOOQ directly.
 * ```
 * val QUERY: JsonQuery<User, EnUser> = JsonQueryBuilder<User, EnUser>()
 *     .setAlias("u").setBeanFactory(::User).setTableFactory(EN_USER::`as`).setDSLContextSupplier(::dsl)
 *     .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
 *     .addStr("name", { it.name }, { b, v -> b.name = v }, { it.NAME })
 *     .build()
 *
 * val users = QUERY.fetchToList(projection) { t, q -> q.where(t.NAME.like("A%")) }
 * ```
 *
 * @param B domain bean type
 * @param T jOOQ table type
 */
class JsonQueryBuilder<B : Any, T : Table<*>> {

    private var tableName: String = "t"
    private var beanFactory: (() -> B)? = null
    private var tableFactory: ((String) -> T)? = null
    private var dslContextSupplier: (() -> DSLContext)? = null
    private var projectionCheck: ((B) -> Unit)? = null

    /** Marks the scalar fields on a projection bean. */
    private val projectionFillers = ArrayList<(B) -> Unit>()

    /** Adds to the JSON object the fields the projection asks for. */
    private val fieldProjections = ArrayList<(fields: MutableList<JsonFieldEntry>, ctx: QueryContext, bean: B, table: T) -> Unit>()

    /** How to read each field from JSON. */
    private val fieldReaders = HashMap<String, (bean: B, reader: JsonReader) -> Unit>()

    /** The fields the insert sees ([JsonQuery.fields]), in declaration order. */
    private val queryFields = ArrayList<JsonQueryField<B, T>>()

    /** How to ask a projection bean whether each field was requested — scalar or relation. */
    private val fieldPresence = LinkedHashMap<String, (B) -> Any?>()

    /** Translation of this entity's criterion `OrderBy`; `null` when the entity did not register one. */
    private var ordering: ((T, Any?, QueryContext) -> List<SortField<*>>?)? = null

    /** A scalar field of the mapping: its column, read in the query's context, and its JSON type. */
    private class Scalar<T>(val column: (T, QueryContext) -> Field<*>, val type: JsonFieldType)

    /** The scalar fields by name: what an aggregate and the distinct values read a field by. */
    private val scalars = LinkedHashMap<String, Scalar<T>>()

    private val lazyInits = ArrayList<(JsonQueryBuilder<B, T>) -> Unit>()
    private val lazyLock = ReentrantLock()

    @Volatile
    private var lazyDone = false

    // :: Configuration

    /** Base alias of the main table (e.g. `"u"`). */
    fun setAlias(name: String) = apply { tableName = name }

    /** Domain bean factory (e.g. `::User`). */
    fun setBeanFactory(beanFactory: () -> B) = apply { this.beanFactory = beanFactory }

    /** Aliased table factory (e.g. `` EN_USER::`as` ``). */
    fun setTableFactory(tableFactory: (alias: String) -> T) = apply { this.tableFactory = tableFactory }

    /**
     * [DSLContext] supplier, resolved **on each execution** — each module injects its own, and the framework
     * does not depend on a global holder.
     */
    fun setDSLContextSupplier(dslContextSupplier: () -> DSLContext) = apply { this.dslContextSupplier = dslContextSupplier }

    /**
     * The check the repository of this mapping makes of every projection it is asked for, before a query **that
     * starts from it** is built: it refuses what must not be asked ([InvalidRequestException]) and otherwise does
     * nothing. It does not change the projection: asking for what cannot be given is an error, not something to trim.
     *
     * The repository a query starts from is the one that knows the shape of what it delivers: which relation is the
     * way back of which, and which nesting is a repetition or goes round without end (an item's purchase with all its
     * items again). The builder does not know that — to it, an entity met again in a projection is another place, not
     * the same rows — and so it decides nothing by the entities of a projection, and bounds no depth: **a repository
     * whose entities allow a projection that must not be built says so here**, and then it cannot be asked.
     *
     * The check is the root's, and of a projection that was asked for: it runs in `select(projection, where)` — and
     * so in `fetchOne` and `fetchToList` —, not where the mapping is reached as a relation of another (that query
     * started from another repository, whose check it follows, so **a shape reachable from several repositories is
     * checked in each**), not for the default projection (no projection given: the mapping's own fields), and not in
     * the methods that take a [QueryContext], which build a piece of someone else's query.
     */
    fun setProjectionCheck(check: (projection: B) -> Unit) = apply { this.projectionCheck = check }

    /**
     * How to translate this entity's criterion `OrderBy` into `ORDER BY`.
     *
     * Registered here, the child collection can be ordered with the same vocabulary as the root query. It
     * receives the criterion as `Any?` because the child collection carries the criterion of **its** entity,
     * which the caller does not know statically: the function checks the type and returns an empty list if it
     * does not recognize it.
     */
    fun setOrdering(ordering: (table: T, criteria: Any?) -> List<SortField<*>>?) =
        apply { this.ordering = { table, criteria, _ -> ordering(table, criteria) } }

    /** [setOrdering], the order made in the query's context (a translated column's, the ambient's, a join's). */
    fun setOrdering(ordering: (table: T, criteria: Any?, ctx: QueryContext) -> List<SortField<*>>?) =
        apply { this.ordering = ordering }

    // :: Scalar fields
    //
    // Each kind of field has two forms: the column of the table (`{ it.NAME }`), and the column read in the query's
    // context (`{ t, ctx -> … }`): a translated column picked by the ambient, a column of a join on demand. A field of
    // the second form is an expression to the writes (JsonQueryField.isColumnOf is false): the insert leaves it out,
    // even when the column it picks is a column of the table (see JsonQuery.insert).

    /** `Long` field (BIGINT). */
    fun addI64(fn: String, getter: (B) -> Long?, setter: (B, Long) -> Unit, column: (T) -> Field<out Number?>) =
        i64(fn, getter, setter, Column.Plain(column))

    /** [addI64] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addI64(
        fn: String, getter: (B) -> Long?, setter: (B, Long) -> Unit, column: (T, QueryContext) -> Field<out Number?>,
    ) = i64(fn, getter, setter, Column.InContext(column))

    private fun i64(fn: String, getter: (B) -> Long?, setter: (B, Long) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, 0L, JsonFieldType.NUMBER, column, { it == JsonToken.NUMBER }) { it.nextLong() }

    /** `Int` field (INT). */
    fun addI32(fn: String, getter: (B) -> Int?, setter: (B, Int) -> Unit, column: (T) -> Field<out Number?>) =
        i32(fn, getter, setter, Column.Plain(column))

    /** [addI32] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addI32(
        fn: String, getter: (B) -> Int?, setter: (B, Int) -> Unit, column: (T, QueryContext) -> Field<out Number?>,
    ) = i32(fn, getter, setter, Column.InContext(column))

    private fun i32(fn: String, getter: (B) -> Int?, setter: (B, Int) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, 0, JsonFieldType.NUMBER, column, { it == JsonToken.NUMBER }) { it.nextInt() }

    /** `Double` field (DOUBLE PRECISION / NUMERIC). */
    fun addF64(fn: String, getter: (B) -> Double?, setter: (B, Double) -> Unit, column: (T) -> Field<out Number?>) =
        f64(fn, getter, setter, Column.Plain(column))

    /** [addF64] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addF64(
        fn: String, getter: (B) -> Double?, setter: (B, Double) -> Unit,
        column: (T, QueryContext) -> Field<out Number?>,
    ) = f64(fn, getter, setter, Column.InContext(column))

    private fun f64(fn: String, getter: (B) -> Double?, setter: (B, Double) -> Unit, column: Column<T>) = scalar(
        fn, getter, setter, 0.0, JsonFieldType.NUMBER, column, { it == JsonToken.NUMBER },
        toColumn = { DataGuard.decimal(it) },
    ) { it.nextDouble() }

    /** `BigDecimal` field (DECIMAL / NUMERIC). */
    fun addDec(
        fn: String, getter: (B) -> BigDecimal?, setter: (B, BigDecimal) -> Unit, column: (T) -> Field<out Number?>,
    ) = dec(fn, getter, setter, Column.Plain(column))

    /** [addDec] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addDec(
        fn: String, getter: (B) -> BigDecimal?, setter: (B, BigDecimal) -> Unit,
        column: (T, QueryContext) -> Field<out Number?>,
    ) = dec(fn, getter, setter, Column.InContext(column))

    private fun dec(fn: String, getter: (B) -> BigDecimal?, setter: (B, BigDecimal) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, BigDecimal.ZERO, JsonFieldType.NUMBER, column, { it == JsonToken.NUMBER }) {
            BigDecimal(it.nextString())
        }

    /** `String` field (VARCHAR). */
    fun addStr(fn: String, getter: (B) -> String?, setter: (B, String) -> Unit, column: (T) -> Field<out String?>) =
        str(fn, getter, setter, Column.Plain(column))

    /** [addStr] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addStr(
        fn: String, getter: (B) -> String?, setter: (B, String) -> Unit,
        column: (T, QueryContext) -> Field<out String?>,
    ) = str(fn, getter, setter, Column.InContext(column))

    private fun str(fn: String, getter: (B) -> String?, setter: (B, String) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, "", JsonFieldType.STRING, column, { it != JsonToken.NULL }) { it.nextString() }

    /**
     * Enum field (VARCHAR in the database, enum in the application).
     *
     * @param sentinel any constant of the enum, used to mark the field in the projection
     * @param parser   text → constant; must return `null` for an unknown value, never throw
     * @param toColumn constant → text written to the column (the inverse of [parser]); by default, the constant's name.
     *                 It is what [JsonQuery.insert] writes and what [JsonQueryField.toColumn] returns
     */
    fun <E : Enum<E>> addEnm(
        fn: String,
        getter: (B) -> E?,
        setter: (B, E?) -> Unit,
        sentinel: E,
        parser: (String) -> E?,
        column: (T) -> Field<out String?>,
        toColumn: (E) -> String = { it.name },
    ): JsonQueryBuilder<B, T> = enm(fn, getter, setter, sentinel, parser, Column.Plain(column), toColumn)

    /** [addEnm] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun <E : Enum<E>> addEnm(
        fn: String,
        getter: (B) -> E?,
        setter: (B, E?) -> Unit,
        sentinel: E,
        parser: (String) -> E?,
        column: (T, QueryContext) -> Field<out String?>,
        toColumn: (E) -> String = { it.name },
    ): JsonQueryBuilder<B, T> = enm(fn, getter, setter, sentinel, parser, Column.InContext(column), toColumn)

    private fun <E : Enum<E>> enm(
        fn: String,
        getter: (B) -> E?,
        setter: (B, E?) -> Unit,
        sentinel: E,
        parser: (String) -> E?,
        column: Column<T>,
        toColumn: (E) -> String,
    ): JsonQueryBuilder<B, T> {
        projectionFillers.add { setter(it, sentinel) }
        register(fn, getter, JsonFieldType.STRING, column)
        fieldReaders[fn] = { bean, reader ->
            if (reader.peek() != JsonToken.NULL) setter(bean, parser(reader.nextString())) else reader.skipValue()
        }
        @Suppress("UNCHECKED_CAST")
        queryFields += JsonQueryField(
            fn, column.forWrites(), getter, { b, v -> if (v != null) setter(b, v as E) }, { getter(it) != null },
            { setter(it, sentinel) }, { toColumn(it as E) }, contextual = column is Column.InContext,
        )
        return this
    }

    /** `Boolean` field. */
    fun addBit(fn: String, getter: (B) -> Boolean?, setter: (B, Boolean) -> Unit, column: (T) -> Field<out Boolean?>) =
        bit(fn, getter, setter, Column.Plain(column))

    /** [addBit] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addBit(
        fn: String, getter: (B) -> Boolean?, setter: (B, Boolean) -> Unit,
        column: (T, QueryContext) -> Field<out Boolean?>,
    ) = bit(fn, getter, setter, Column.InContext(column))

    private fun bit(fn: String, getter: (B) -> Boolean?, setter: (B, Boolean) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, false, JsonFieldType.BOOLEAN, column, { it == JsonToken.BOOLEAN }) {
            it.nextBoolean()
        }

    /** `OffsetDateTime` field (TIMESTAMP WITH TIME ZONE). */
    fun addOdt(
        fn: String, getter: (B) -> OffsetDateTime?, setter: (B, OffsetDateTime) -> Unit,
        column: (T) -> Field<out OffsetDateTime?>,
    ) = odt(fn, getter, setter, Column.Plain(column))

    /** [addOdt] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addOdt(
        fn: String, getter: (B) -> OffsetDateTime?, setter: (B, OffsetDateTime) -> Unit,
        column: (T, QueryContext) -> Field<out OffsetDateTime?>,
    ) = odt(fn, getter, setter, Column.InContext(column))

    private fun odt(
        fn: String, getter: (B) -> OffsetDateTime?, setter: (B, OffsetDateTime) -> Unit, column: Column<T>,
    ) = scalar(fn, getter, setter, OffsetDateTime.MIN, JsonFieldType.DATETIME, column, { it == JsonToken.STRING }) {
        parseTimestamp(it.nextString())
    }

    /**
     * An instant kept in a TIMESTAMP column **without** time zone as UTC: an `OffsetDateTime` in the domain, read in
     * UTC and written in UTC. Reading accepts full ISO-8601 and H2's form (`yyyy-MM-dd HH:mm:ss[.n]`).
     */
    fun addUtc(
        fn: String, getter: (B) -> OffsetDateTime?, setter: (B, OffsetDateTime) -> Unit,
        column: (T) -> Field<out LocalDateTime?>,
    ) = utc(fn, getter, setter, Column.Plain(column))

    /** [addUtc] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addUtc(
        fn: String, getter: (B) -> OffsetDateTime?, setter: (B, OffsetDateTime) -> Unit,
        column: (T, QueryContext) -> Field<out LocalDateTime?>,
    ) = utc(fn, getter, setter, Column.InContext(column))

    private fun utc(
        fn: String, getter: (B) -> OffsetDateTime?, setter: (B, OffsetDateTime) -> Unit, column: Column<T>,
    ) = scalar(
        fn, getter, setter, OffsetDateTime.MIN, JsonFieldType.DATETIME, column, { it == JsonToken.STRING },
        toColumn = { it.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime() },
    ) {
        parseTimestamp(it.nextString())
    }

    /**
     * [LocalDateTime] field (TIMESTAMP without time zone): the wall-clock time, with no zone, read and written as it
     * is to the microsecond. The insert cuts it to the microsecond, and to the digits of a column that keeps fewer
     * (`TIMESTAMP(0)`: the second), and refuses a year outside 1 to 9999 ([DataGuard.timestamp], [DataGuard.cut]);
     * the JSON is the ISO form (`2026-01-15T09:30:00.000001`; H2's space before the time is accepted), read back
     * exactly.
     */
    fun addLdt(
        fn: String, getter: (B) -> LocalDateTime?, setter: (B, LocalDateTime) -> Unit,
        column: (T) -> Field<out LocalDateTime?>,
    ) = ldt(fn, getter, setter, Column.Plain(column))

    /** [addLdt] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addLdt(
        fn: String, getter: (B) -> LocalDateTime?, setter: (B, LocalDateTime) -> Unit,
        column: (T, QueryContext) -> Field<out LocalDateTime?>,
    ) = ldt(fn, getter, setter, Column.InContext(column))

    private fun ldt(
        fn: String, getter: (B) -> LocalDateTime?, setter: (B, LocalDateTime) -> Unit, column: Column<T>,
    ) = scalar(
        fn, getter, setter, LOCAL_DATE_TIME_SENTINEL, JsonFieldType.DATETIME, column, { it == JsonToken.STRING },
        toColumn = { DataGuard.timestamp(it) },
    ) {
        LocalDateTime.parse(it.nextString().replace(' ', 'T'))
    }

    /**
     * [LocalTime] field (TIME): a time of day, with no date and no zone (opening hours). The insert cuts it to the
     * microsecond, and to the digits of a column that keeps fewer ([DataGuard.time], [DataGuard.cut]), so the column
     * never rounds it up to `24:00:00`; the JSON is the ISO form (`08:30:00`, `08:30:15.000001`), read back exactly
     * to the microsecond.
     */
    fun addTim(
        fn: String, getter: (B) -> LocalTime?, setter: (B, LocalTime) -> Unit, column: (T) -> Field<out LocalTime?>,
    ) = tim(fn, getter, setter, Column.Plain(column))

    /** [addTim] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addTim(
        fn: String, getter: (B) -> LocalTime?, setter: (B, LocalTime) -> Unit,
        column: (T, QueryContext) -> Field<out LocalTime?>,
    ) = tim(fn, getter, setter, Column.InContext(column))

    private fun tim(fn: String, getter: (B) -> LocalTime?, setter: (B, LocalTime) -> Unit, column: Column<T>) =
        scalar(
            fn, getter, setter, LocalTime.MIDNIGHT, JsonFieldType.TIME, column, { it == JsonToken.STRING },
            toColumn = { DataGuard.time(it) },
        ) {
            LocalTime.parse(it.nextString())
        }

    /**
     * DATE column (day, no time) mapped to [LocalDate]. The database writes it in JSON as ISO text (`2024-01-15`);
     * whatever comes after the day (a time, if the dialect adds one) is ignored.
     */
    fun addDay(
        fn: String, getter: (B) -> LocalDate?, setter: (B, LocalDate) -> Unit, column: (T) -> Field<out LocalDate?>,
    ) = day(fn, getter, setter, Column.Plain(column))

    /** [addDay] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addDay(
        fn: String, getter: (B) -> LocalDate?, setter: (B, LocalDate) -> Unit,
        column: (T, QueryContext) -> Field<out LocalDate?>,
    ) = day(fn, getter, setter, Column.InContext(column))

    private fun day(fn: String, getter: (B) -> LocalDate?, setter: (B, LocalDate) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, LOCAL_DATE_SENTINEL, JsonFieldType.DATE, column, { it == JsonToken.STRING }) {
            LocalDate.parse(it.nextString().take(10))
        }

    /** UUID column mapped to [UUID]. The database writes it in JSON as text (`123e4567-e89b-...`). */
    fun addUid(fn: String, getter: (B) -> UUID?, setter: (B, UUID) -> Unit, column: (T) -> Field<out UUID?>) =
        uid(fn, getter, setter, Column.Plain(column))

    /** [addUid] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addUid(
        fn: String, getter: (B) -> UUID?, setter: (B, UUID) -> Unit, column: (T, QueryContext) -> Field<out UUID?>,
    ) = uid(fn, getter, setter, Column.InContext(column))

    private fun uid(fn: String, getter: (B) -> UUID?, setter: (B, UUID) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, UUID_SENTINEL, JsonFieldType.STRING, column, { it == JsonToken.STRING }) {
            UUID.fromString(it.nextString())
        }

    /** TIMESTAMP WITH TIME ZONE column mapped to [Instant] in the domain. */
    fun addIzt(
        fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit,
        column: (T) -> Field<out OffsetDateTime?>,
    ) = izt(fn, getter, setter, Column.Plain(column))

    /** [addIzt] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addIzt(
        fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit,
        column: (T, QueryContext) -> Field<out OffsetDateTime?>,
    ) = izt(fn, getter, setter, Column.InContext(column))

    private fun izt(fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit, column: Column<T>) = scalar(
        fn, getter, setter, INSTANT_SENTINEL, JsonFieldType.DATETIME, column, { it == JsonToken.STRING },
        toColumn = {
            OffsetDateTime.ofInstant(
                java.time.Instant.ofEpochSecond(it.epochSeconds, it.nanosecondsOfSecond.toLong()),
                ZoneOffset.UTC,
            )
        },
    ) {
        parseInstant(it.nextString())
    }

    /**
     * TIMESTAMP column **without** time zone mapped to [Instant] in the domain. Convention: the column value is
     * in UTC, on read and on write.
     */
    fun addIlt(
        fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit,
        column: (T) -> Field<out LocalDateTime?>,
    ) = ilt(fn, getter, setter, Column.Plain(column))

    /** [addIlt] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addIlt(
        fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit,
        column: (T, QueryContext) -> Field<out LocalDateTime?>,
    ) = ilt(fn, getter, setter, Column.InContext(column))

    private fun ilt(fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit, column: Column<T>) = scalar(
        fn, getter, setter, INSTANT_SENTINEL, JsonFieldType.DATETIME, column, { it == JsonToken.STRING },
        toColumn = { DataGuard.timestamp(it) },
    ) {
        parseInstant(it.nextString())
    }

    @Deprecated("Renamed to addDay; removed in the next version", ReplaceWith("addDay(fn, getter, setter, column)"))
    fun addLocalDate(fn: String, getter: (B) -> LocalDate?, setter: (B, LocalDate) -> Unit, column: (T) -> Field<out LocalDate?>) =
        addDay(fn, getter, setter, column)

    @Deprecated("Renamed to addUid; removed in the next version", ReplaceWith("addUid(fn, getter, setter, column)"))
    fun addUuid(fn: String, getter: (B) -> UUID?, setter: (B, UUID) -> Unit, column: (T) -> Field<out UUID?>) =
        addUid(fn, getter, setter, column)

    @Deprecated("Renamed to addIzt; removed in the next version", ReplaceWith("addIzt(fn, getter, setter, column)"))
    fun addInstantFromOdt(fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit, column: (T) -> Field<out OffsetDateTime?>) =
        addIzt(fn, getter, setter, column)

    @Deprecated("Renamed to addIlt; removed in the next version", ReplaceWith("addIlt(fn, getter, setter, column)"))
    fun addInstantFromLdt(fn: String, getter: (B) -> Instant?, setter: (B, Instant) -> Unit, column: (T) -> Field<out LocalDateTime?>) =
        addIlt(fn, getter, setter, column)

    /** `ByteArray` field (BINARY / BLOB), carried as Base64 in JSON. */
    fun addBin(
        fn: String, getter: (B) -> ByteArray?, setter: (B, ByteArray) -> Unit, column: (T) -> Field<out ByteArray?>,
    ) = bin(fn, getter, setter, Column.Plain(column))

    /** [addBin] with the column read in the query's context: `{ t, ctx -> column }`. */
    fun addBin(
        fn: String, getter: (B) -> ByteArray?, setter: (B, ByteArray) -> Unit,
        column: (T, QueryContext) -> Field<out ByteArray?>,
    ) = bin(fn, getter, setter, Column.InContext(column))

    private fun bin(fn: String, getter: (B) -> ByteArray?, setter: (B, ByteArray) -> Unit, column: Column<T>) =
        scalar(fn, getter, setter, ByteArray(0), JsonFieldType.BINARY, column, { it == JsonToken.STRING }) {
            // MIME decoder: tolerates the line breaks PostgreSQL's encode() inserts
            Base64.getMimeDecoder().decode(it.nextString())
        }

    /** The column of a scalar field: of the table, or read in the query's context. */
    private sealed interface Column<T> {
        fun of(table: T, ctx: QueryContext): Field<*>

        class Plain<T>(val column: (T) -> Field<*>) : Column<T> {
            override fun of(table: T, ctx: QueryContext): Field<*> = column(table)
        }

        class InContext<T>(val column: (T, QueryContext) -> Field<*>) : Column<T> {
            override fun of(table: T, ctx: QueryContext): Field<*> = column(table, ctx)
        }
    }

    /**
     * The column as [JsonQueryField] gives it, outside a query: a column of the second form is read in a context of
     * its own, without ambient values.
     */
    private fun Column<T>.forWrites(): (T) -> Field<*> = when (this) {
        is Column.Plain -> column
        is Column.InContext -> { table -> column(table, QueryContext(requireDsl())) }
    }

    private fun requireDsl(): DSLContext =
        (dslContextSupplier ?: error("JsonQueryBuilder: setDSLContextSupplier(...) was not configured"))()

    private fun <V : Any> scalar(
        fn: String,
        getter: (B) -> V?,
        setter: (B, V) -> Unit,
        sentinel: V,
        type: JsonFieldType,
        column: Column<T>,
        accepts: (JsonToken) -> Boolean,
        toColumn: (V) -> Any? = { it },
        read: (JsonReader) -> V,
    ): JsonQueryBuilder<B, T> {
        projectionFillers.add { setter(it, sentinel) }
        register(fn, getter, type, column)
        fieldReaders[fn] = { bean, reader ->
            if (accepts(reader.peek())) setter(bean, read(reader)) else reader.skipValue()
        }
        @Suppress("UNCHECKED_CAST")
        queryFields += JsonQueryField(
            fn, column.forWrites(), getter, { b, v -> if (v != null) setter(b, v as V) }, { getter(it) != null },
            { setter(it, sentinel) }, { toColumn(it as V) }, contextual = column is Column.InContext,
        )
        return this
    }

    private fun register(fn: String, getter: (B) -> Any?, type: JsonFieldType, column: Column<T>) {
        fieldPresence[fn] = getter
        scalars[fn] = Scalar(column::of, type)
        fieldProjections.add { fields, ctx, bean, table ->
            if (getter(bean) != null) {
                fields.add(JsonFieldEntry(fn, column.of(table, ctx), type))
            }
        }
    }

    // :: Lazy

    /**
     * Defers registering fields (typically relations) until first use, run only once. Use it for **all**
     * relations: it is what lets two mappings refer to each other.
     */
    fun lazy(init: (JsonQueryBuilder<B, T>) -> Unit) = apply { lazyInits.add(init) }

    private fun runLazyInit() {
        if (!lazyDone) {
            lazyLock.withLock {
                if (!lazyDone) {
                    lazyInits.forEach { it(this) }
                    lazyDone = true
                }
            }
        }
    }

    // :: 1:1 relation

    /**
     * Registers an associated bean (1:1 relation), loaded by a correlated subquery.
     *
     * @param childWhereClause writes the correlation (and the child's criterion) into the child query
     * @param key declares **which column of this table holds the key** of the associated entity. With it, a
     *            projection that asks for nothing beyond the key is built from the row itself, without a subquery —
     *            the common case of `ownFieldsProjection()`, which brings the association only to load the id. The
     *            declared names are those of the **child's JSON**; the columns, those of **this** table. `null`
     *            turns the shortcut off. A key whose every column is `NULL` reads as no bean, as the subquery
     *            would; a key of several columns with one of them set reads as a bean with the others `null`.
     */
    fun <C : Any, U : Table<*>> addBeanField(
        fn: String,
        getter: (B) -> C?,
        setter: (B, C) -> Unit,
        childQuery: JsonQuery<C, U>,
        childWhereClause: (JsonChildQueryBuilder<T, U>) -> Unit,
        key: ((RelationKey<T>) -> Unit)? = null,
    ): JsonQueryBuilder<B, T> {
        fieldPresence[fn] = getter
        val relationKey = key?.let { RelationKey<T>().also(it) }
        relationKey?.columns()?.forEach { (part, partColumn) -> queryFields += keyField(fn, getter, setter, childQuery, part, partColumn) }
        fieldProjections.add { fields, ctx, bean, table ->
            val childPrjBean = getter(bean) ?: return@add
            // The key is already in this row: if the associated projection asks for nothing else, building it here
            // avoids a subquery that would only rediscover the foreign key column. A key whose every column is NULL
            // names no row, so the object is absent, as the subquery finds none.
            val keyOnly = relationKey != null && !relationKey.isEmpty() &&
                !childQuery.projectsBeyond(childPrjBean, relationKey.names())
            if (keyOnly) {
                val dialect = JsonDialect.of(ctx.dsl().dialect())
                val entries = relationKey!!.entries(table)
                val noKey = DSL.and(entries.map { it.field.isNull })
                val keyObject =
                    DSL.`when`(noKey, DSL.castNull(String::class.java)).otherwise(dialect.jsonObject(entries))
                fields.add(JsonFieldEntry(fn, keyObject, JsonFieldType.RAW_JSON))
                return@add
            }
            val childBuilder = JsonChildQueryBuilder<T, U>(ctx, table)
            val clause: JsonWhereClause<U> = { tbChild, q ->
                childBuilder.bind(tbChild, q)
                childWhereClause(childBuilder)
            }
            val child = childQuery.select(ctx, childPrjBean, clause, false)
            fields.add(JsonFieldEntry(fn, DSL.field(child), JsonFieldType.RAW_JSON))
        }
        fieldReaders[fn] = { bean, reader ->
            if (reader.peek() == JsonToken.BEGIN_OBJECT) setter(bean, childQuery.parseJson(reader)) else reader.skipValue()
        }
        return this
    }

    /**
     * A part of an association's key, as a field of this mapping: this table's foreign key column, read and
     * written on the associated entity. The associated entity's field is resolved on first use, because the
     * mappings of two entities may refer to each other.
     */
    private fun <C : Any, U : Table<*>> keyField(
        fn: String,
        getter: (B) -> C?,
        setter: (B, C) -> Unit,
        childQuery: JsonQuery<C, U>,
        part: String,
        partColumn: (T) -> Field<*>,
    ): JsonQueryField<B, T> {
        val childField by kotlin.lazy {
            childQuery.fields().firstOrNull { it.name == part }
                ?: throw IllegalStateException("the key of '$fn' declares '$part', which is not a field of the associated entity")
        }
        val childOf = { bean: B -> getter(bean) ?: childQuery.newBean().also { setter(bean, it) } }
        return JsonQueryField(
            "$fn.$part", partColumn,
            get = { bean -> getter(bean)?.let { childField.get(it) } },
            set = { bean, value -> if (value != null) childField.set(childOf(bean), value) },
            projected = { getter(it) != null },
            mark = { bean -> childField.mark(childOf(bean)) },
            toColumn = { childField.toColumn(it) },
        )
    }

    // :: Child collection (1:N)

    /**
     * Registers a list of child beans (1:N relation), loaded by an aggregated correlated subquery.
     *
     * The projection collection must have at least one element — the first one gives the item's shape. If it is
     * `HasCriteria`, the criterion reaches [childWhereClause]; if it is `HasSlice`, it gives the slice. The order is
     * the child's (`setOrdering`), from that criterion or, without one, its default.
     *
     * **A `limit` above [RowCap.MAX_ROWS] is refused** ([InvalidRequestException]). Without a limit the collection comes
     * whole: the SQL counts nothing. Which collection of its data may grow and must be asked with a limit is the
     * repository's to say, in its projection check ([setProjectionCheck], with [RowCap.requireLimit]).
     *
     * A projection may reach the same entity more than once, by any relations: an entity met again is not taken for
     * the same rows (an operator, the operator who changed it, and the operators that one changed are three different
     * things). What a projection must not ask for, by the meaning of the relations — a repetition, a way round the
     * model followed again and again —, is refused by the repository the query starts from: [setProjectionCheck].
     */
    fun <C : Any, U : Table<*>> addBeanListField(
        fn: String,
        getter: (B) -> List<C>?,
        setter: (B, MutableList<C>) -> Unit,
        childQuery: JsonQuery<C, U>,
        childWhereClause: (JsonChildQueryBuilder<T, U>) -> Unit,
    ): JsonQueryBuilder<B, T> {
        fieldPresence[fn] = getter
        fieldProjections.add { fields, ctx, bean, table ->
            childCollectionEntry(fn, getter(bean), ctx, table, childQuery, childWhereClause)?.let(fields::add)
        }
        fieldReaders[fn] = { bean, reader ->
            if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                val list = ArrayList<C>()
                reader.beginArray()
                while (reader.hasNext()) {
                    list.add(childQuery.parseJson(reader))
                }
                reader.endArray()
                setter(bean, list)
            } else {
                reader.skipValue()
            }
        }
        return this
    }

    /** The JSON entry of a child collection, with the order and slice the collection itself declares. */
    private fun <C : Any, U : Table<*>> childCollectionEntry(
        fn: String,
        childPrjBeans: Collection<C>?,
        ctx: QueryContext,
        table: T,
        childQuery: JsonQuery<C, U>,
        childWhereClause: (JsonChildQueryBuilder<T, U>) -> Unit,
    ): JsonFieldEntry? {
        val childPrjBean = childPrjBeans?.firstOrNull() ?: return null
        val childBuilder = JsonChildQueryBuilder<T, U>(ctx, table)
        val listCriteria = (childPrjBeans as? HasCriteria)?.criteria
        childBuilder.criteria = listCriteria
        val clause: JsonWhereClause<U> = { tbChild, q ->
            childBuilder.bind(tbChild, q)
            childWhereClause(childBuilder)
        }
        // Order and slice come from what the collection itself declares: the criterion it carries brings the child
        // entity's OrderBy, and HasSlice brings the limit and offset. The child's ordering is asked even without a
        // criterion: it is where its default order lives, and rows aggregated in no order come however the database
        // finds them — not the same from one read to the next.
        val order: ((U) -> List<SortField<*>>)? =
            if (childQuery.hasOrdering()) ({ tb -> childQuery.orderingOf(tb, listCriteria, ctx) }) else null
        val slice = childPrjBeans as? HasSlice
        val child = childQuery.selectOrdered(ctx, childPrjBean, clause, order, slice?.limit, slice?.offset)
        return JsonFieldEntry(fn, DSL.field(child), JsonFieldType.RAW_JSON)
    }

    // :: Build

    /** Builds the mapping, ready to run. */
    fun build(): JsonQuery<B, T> = Built(null)

    /** The query, its statements asked with the ambient values given (`null`: none). */
    private inner class Built(override val ambient: QueryAmbient?) : JsonQuery<B, T> {

        override fun withAmbient(ambient: QueryAmbient?): JsonQuery<B, T> = Built(ambient)

        override fun newContext(): QueryContext = QueryContext(dsl(), ambient)

        private fun beans() = beanFactory ?: error("JsonQueryBuilder: setBeanFactory(...) was not configured")
        private fun tables() = tableFactory ?: error("JsonQueryBuilder: setTableFactory(...) was not configured")
        private fun dsl() = requireDsl()

        override fun newBean(): B = beans()()

        override fun newProjectionBean(adapt: ((B) -> Unit)?): B {
            val bean = beans()()
            projectionFillers.forEach { it(bean) }
            adapt?.invoke(bean)
            return bean
        }

        override fun newTable(alias: String): T = tables()(alias)

        private val fieldList: List<JsonQueryField<B, T>> by kotlin.lazy {
            runLazyInit()
            queryFields.toList()
        }

        override fun fields(): List<JsonQueryField<B, T>> = fieldList

        override fun insert(bean: B, projection: B?, onConflictDoNothing: Boolean): Boolean {
            val dsl = dsl()
            val inserted = tables()(INSERTED_ALIAS)
            val target = unaliased(inserted)
            val identity = target.identity?.field?.name
            val primaryKey = target.primaryKey?.fields.orEmpty().map { it.name }.toSet()
            val columns = fields().filter { it.isColumnOf(inserted) }

            // What goes into the INSERT: what the projection marks (without one, what has a value) and the given primary key.
            // Never the identity: the database generates it. Two declarations of the same column: the first with a value wins.
            val values = LinkedHashMap<Field<*>, Any?>()
            for (field in columns) {
                val name = field.column(inserted).name
                if (name == identity) continue
                val value = field.get(bean)
                val wanted = if (projection != null) field.projected(projection) else value != null
                if (!wanted && !(name in primaryKey && value != null)) continue
                val column = target.field(name) ?: continue
                if (values[column] != null) continue
                values[column] = value?.let {
                    // a moment or a time of day cut at the digits the column keeps, never rounded by the database
                    // (23:59:59.7 into the next day in a TIMESTAMP(0)); a day or a wall-clock time bound as it is
                    // (Zoneless): jOOQ's own binding passes it through the JVM's zone
                    when (val written = DataGuard.cut(DSL.`val`(field.toColumn(it), column).value, column)) {
                        is LocalDateTime, is LocalDate -> DSL.`val`(written, Zoneless.of(column))
                        else -> written
                    }
                }
            }

            // Back to the bean goes every column, as the database holds it: column defaults, identity, triggers, and
            // also what was written — a column keeps its own form of a value (a price at its scale, a date at its
            // precision), and the bean would otherwise differ from the next read of the same row.
            val readBack = newBean()
            columns.forEach { it.mark(readBack) }

            @Suppress("UNCHECKED_CAST")
            val insert = (if (values.isEmpty()) dsl.insertInto(target).defaultValues() else dsl.insertInto(target).set(values as Map<Field<*>, *>))
                .let { if (onConflictDoNothing) it.onConflictDoNothing() else it } as InsertReturningStep<*>
            val ctx = QueryContext(dsl, ambient)
            val row = projection(ctx, inserted, readBack)
            val writtenKey = values.entries.filter { it.key.name in primaryKey }
                .associate { (column, value) -> column.name to if (value is Param<*>) value.value else value }
            val json = JsonDialect.of(dsl.dialect()).insertAndSelect(dsl, insert, inserted, INSERTED_ALIAS, row, writtenKey)
                ?: return false
            val stored = parseJson(json)
            for (field in columns) {
                field.set(bean, field.get(stored))
            }
            return true
        }

        override fun select(prjBean: B?, whereClause: JsonWhereClause<T>): SelectQuery<Record1<String>> {
            if (prjBean != null) projectionCheck?.invoke(prjBean)
            val ctx = newContext()
            val query = select(ctx, prjBean, whereClause, false)
            ctx.checkJoins()
            return query
        }

        override fun select(prjBean: B?, whereClause: JsonContextWhereClause<T>): SelectQuery<Record1<String>> {
            if (prjBean != null) projectionCheck?.invoke(prjBean)
            val ctx = newContext()
            val query = select(ctx, prjBean, { t, q -> whereClause(t, q, ctx) }, false)
            ctx.checkJoins()
            return query
        }

        override fun select(
            ctx: QueryContext, prjBean: B?, whereClause: JsonWhereClause<T>, isAgg: Boolean,
        ): SelectQuery<Record1<String>> {
            runLazyInit()
            val tbRoot = tables()(tableName + ctx.nextUniqueInt())
            val row = projection(ctx, tbRoot, prjBean)
            val field = if (isAgg) JsonDialect.of(ctx.dsl().dialect()).jsonArrayAgg(row) else row
            val joinStep = ctx.dsl().select(field.`as`(tableName + "_json")).from(tbRoot)
            ctx.attachJoins(joinStep.query, tbRoot)
            whereClause(tbRoot, joinStep)
            return joinStep.query
        }

        override fun projection(ctx: QueryContext, table: T, prjBean: B?): Field<String> {
            runLazyInit()
            val entries = ArrayList<JsonFieldEntry>()
            val bean = prjBean ?: newProjectionBean()
            fieldProjections.forEach { it(entries, ctx, bean, table) }
            return JsonDialect.of(ctx.dsl().dialect()).jsonObject(entries)
        }

        override fun hasOrdering(): Boolean = ordering != null

        override fun orderingOf(table: T, criteria: Any?, ctx: QueryContext): List<SortField<*>> =
            ordering?.invoke(table, criteria, ctx) ?: emptyList()

        override fun selectOrdered(
            ctx: QueryContext,
            prjBean: B?,
            whereClause: JsonWhereClause<T>,
            order: ((T) -> List<SortField<*>>)?,
            limit: Int?,
            offset: Int?,
        ): SelectQuery<Record1<String>> {
            runLazyInit()
            if (limit != null && limit > RowCap.MAX_ROWS) {
                throw InvalidRequestException("'limit' of a collection above the maximum of ${RowCap.MAX_ROWS} rows")
            }
            val tbRoot = tables()(tableName + ctx.nextUniqueInt())
            val dialect = JsonDialect.of(ctx.dsl().dialect())
            val sort = order?.invoke(tbRoot)
            if (!sort.isNullOrEmpty() && !dialect.supportsOrderedAggregation()) {
                // Refuse instead of returning the collection out of the requested order: a wrongly ordered result passes for right.
                throw UnsupportedOperationException(
                    "dialect ${ctx.dsl().dialect()} cannot order inside the aggregation; order the collection on the application side"
                )
            }
            if ((limit != null || offset != null) && dialect.supportsCorrelatedDerivedTable()) {
                return selectSliced(ctx, prjBean, whereClause, order, limit, offset, dialect)
            }
            // The order goes INSIDE the aggregation. Wrapping this query in a derived table — where a plain
            // ORDER BY would fit — would put the correlation with the parent row out of reach where the dialect does
            // not let a derived table see the outer scope (H2 answers "column parent.id not found").
            val rows = dialect.jsonArrayAgg(projection(ctx, tbRoot, prjBean), sort)
            val agg = ctx.dsl()
                .select(rows.`as`(tableName + "_json"))
                .from(tbRoot)
            ctx.attachJoins(agg.query, tbRoot)
            whereClause(tbRoot, agg)
            val aggQuery = agg.query

            // The slice does not fit in the aggregation, and there not in a derived table. It comes out as an IN over
            // the primary key: a correlated subquery — this one does see the parent — that repeats the same filter,
            // orders and cuts, returning the keys of the rows that stay.
            if (limit != null || offset != null) {
                val tbSlice = tables()(tableName + ctx.nextUniqueInt())
                val keep = ctx.dsl().select(primaryKeyOf(tbSlice)).from(tbSlice)
                ctx.attachJoins(keep.query, tbSlice)
                // The clause is typed on the projection column because that is how the rest of the API uses it; here
                // it only adds conditions, and the type of the selected column does not reach it.
                @Suppress("UNCHECKED_CAST")
                whereClause(tbSlice, keep as SelectJoinStep<Record1<String>>)
                val keepQuery = keep.query
                order?.invoke(tbSlice)?.takeIf { it.isNotEmpty() }?.let { keepQuery.addOrderBy(it) }
                limit?.let { keepQuery.addLimit(it) }
                offset?.let { keepQuery.addOffset(it) }
                aggQuery.addConditions(primaryKeyOf(tbRoot).`in`(keepQuery))
            }
            return aggQuery
        }

        /**
         * The slice of a collection where a derived table may refer to the parent row (PostgreSQL): the rows are read
         * once — filtered, ordered and cut in the derived table — and aggregated from it. The other form, an `IN` over
         * the primary key, reads them to choose the keys and then again, one by one, by key.
         */
        private fun selectSliced(
            ctx: QueryContext,
            prjBean: B?,
            whereClause: JsonWhereClause<T>,
            order: ((T) -> List<SortField<*>>)?,
            limit: Int?,
            offset: Int?,
            dialect: JsonDialect,
        ): SelectQuery<Record1<String>> {
            val tbSlice = tables()(tableName + ctx.nextUniqueInt())
            val slice = ctx.dsl().select(*tbSlice.fields()).from(tbSlice)
            ctx.attachJoins(slice.query, tbSlice)
            // The clause is typed on the projection column because that is how the rest of the API uses it; here it
            // only adds conditions, and the type of the selected columns does not reach it.
            @Suppress("UNCHECKED_CAST")
            whereClause(tbSlice, slice as SelectJoinStep<Record1<String>>)
            val sliceQuery = slice.query
            order?.invoke(tbSlice)?.takeIf { it.isNotEmpty() }?.let { sliceQuery.addOrderBy(it) }
            limit?.let { sliceQuery.addLimit(it) }
            offset?.let { sliceQuery.addOffset(it) }

            // The rows that stay, under the alias the projection reads its columns from. The order is said again inside
            // the aggregation: only there is it the order of the array.
            val tbRoot = tables()(tableName + ctx.nextUniqueInt())
            val sort = order?.invoke(tbRoot)
            val rows = ctx.dsl()
                .select(dialect.jsonArrayAgg(projection(ctx, tbRoot, prjBean), sort).`as`(tableName + "_json"))
                .from(sliceQuery.asTable(tbRoot.name))
                .query
            return ctx.attachJoins(rows, tbRoot)
        }

        override fun projectsBeyond(prjBean: B?, fields: Collection<String>): Boolean {
            runLazyInit()
            if (prjBean == null) {
                return false
            }
            return fieldPresence.any { (name, present) -> name !in fields && present(prjBean) != null }
        }

        override fun parseJson(json: String): B {
            try {
                JsonReader(StringReader(json)).use { reader ->
                    reader.setStrictness(Strictness.LENIENT)
                    return parseJson(reader)
                }
            } catch (e: IOException) {
                throw IllegalStateException("JSON parse error", e)
            }
        }

        override fun parseJson(reader: JsonReader): B {
            runLazyInit()
            val bean = beans()()
            try {
                reader.beginObject()
                while (reader.hasNext()) {
                    val read = fieldReaders[reader.nextName()]
                    if (read != null) read(bean, reader) else reader.skipValue()
                }
                reader.endObject()
            } catch (e: IOException) {
                throw IllegalStateException("JSON parse error", e)
            }
            return bean
        }

        override fun fetchOne(prjBean: B?, whereClause: JsonWhereClause<T>): B? =
            select(prjBean, whereClause).fetchOne()?.value1()?.let(::parseJson)

        override fun fetchToList(prjBean: B?, whereClause: JsonWhereClause<T>): List<B> =
            select(prjBean, whereClause).fetch().mapNotNull { rec -> rec.value1()?.let(::parseJson) }

        override fun fetchOne(prjBean: B?, whereClause: JsonContextWhereClause<T>): B? =
            select(prjBean, whereClause).fetchOne()?.value1()?.let(::parseJson)

        override fun fetchToList(prjBean: B?, whereClause: JsonContextWhereClause<T>): List<B> =
            select(prjBean, whereClause).fetch().mapNotNull { rec -> rec.value1()?.let(::parseJson) }

        override fun fetchAndCount(
            prjBean: B?,
            where: JsonConditions<T>,
            order: JsonOrder<T>?,
            offset: Int,
            limit: Int,
        ): Counted<B> {
            if (prjBean != null) projectionCheck?.invoke(prjBean)
            runLazyInit()
            val ctx = newContext()
            val dsl = ctx.dsl()

            // The count: a select of its own, with its own alias, in the slice's select list as an uncorrelated scalar
            // subquery, which the database may run once and plan apart from the slice. A window count was set aside:
            // it shares one scan, so the count would read in the slice's order and the slice would wait for the
            // count's full read.
            val tbCount = tables()(tableName + ctx.nextUniqueInt())
            val count = dsl.selectCount().from(tbCount).query
            ctx.attachJoins(count, tbCount)
            where(tbCount, ctx)?.let(count::addConditions)

            val tbRoot = tables()(tableName + ctx.nextUniqueInt())
            val json = projection(ctx, tbRoot, prjBean).`as`(tableName + "_json")
            val query = dsl.select(json, DSL.field(count).`as`(TOTAL_COLUMN)).from(tbRoot).query
            ctx.attachJoins(query, tbRoot)
            where(tbRoot, ctx)?.let(query::addConditions)
            order?.invoke(tbRoot, ctx)?.takeIf { it.isNotEmpty() }?.let { query.addOrderBy(it) }
            if (limit > 0) query.addLimit(limit)
            if (offset > 0) query.addOffset(offset)
            ctx.checkJoins()

            val items = ArrayList<B>()
            var totalItems: Int? = null
            for (rec in query.fetch()) {
                totalItems = rec.get(TOTAL_COLUMN, Int::class.java)
                rec.get(0, String::class.java)?.let { items.add(parseJson(it)) }
            }
            // No row brought the total: none match (when nothing was skipped), or the slice starts past the last one
            // — the one case that asks again.
            val total = totalItems ?: if (offset > 0) count.fetchOne()!!.value1() else 0
            return Counted(items, total)
        }

        override fun aggregate(spec: AggregateSpec<T>): List<AggregateRow> {
            runLazyInit()
            val ctx = newContext()
            val table = tables()(ctx.alias(tableName))
            return Aggregates.run(spec, ctx, table, ::sourceOf)
        }

        override fun distinctValues(
            field: String,
            where: JsonConditions<T>?,
            options: DistinctValues.Options,
        ): DistinctValues {
            runLazyInit()
            val checked = DistinctValues.check(options)
            val what = "$tableName.$field"
            val scalar = scalars[field]
                ?: throw InvalidRequestException("distinct values: $what is not a scalar field of the mapping")
            if (scalar.type == JsonFieldType.BINARY || scalar.type == JsonFieldType.DATETIME ||
                scalar.type == JsonFieldType.RAW_JSON
            ) {
                throw InvalidRequestException("distinct values of $what, a field of type ${scalar.type}")
            }
            val labelName = checked.label
            val label = labelName?.let { scalars[it] }
            if (labelName != null && (label == null || label.type != JsonFieldType.STRING || labelName == field)) {
                throw InvalidRequestException(
                    "distinct values of $what labelled by $labelName, which is not another text field of the mapping"
                )
            }
            val text = checked.text
            if (text == "") return DistinctValues(emptyList(), false)
            // a text is looked for in the label, when there is one
            if (text != null && label == null && scalar.type != JsonFieldType.STRING) {
                throw InvalidRequestException("distinct values of $what by a text need a text field")
            }
            val labelled = label != null
            val size = DistinctValues.candidates(checked.limit)

            class Read(val values: List<DistinctValues.Value>, val more: Boolean)
            val read = { extra: JsonConditions<T> ->
                val spec = AggregateSpec<T>()
                if (labelled) spec.groupBy("l", labelName!!).orderBy("l")
                spec.groupBy("v", field)
                    .orderBy("v")
                    .measure("n", Measure.count())
                    .where { t, ctx ->
                        DSL.and(conditionOf(where, t, ctx), scalar.column(t, ctx).isNotNull, extra(t, ctx))
                    }
                    .limit(size + 1)
                val rows = aggregate(spec)
                val values = rows.take(size).map {
                    val labelOf = if (labelled) it.get("l", String::class) else null
                    DistinctValues.Value(it["v"], it.get("n", Long::class)!!, labelOf)
                }
                Read(values, rows.size > size)
            }

            if (text == null) {
                val all = read { _, _ -> DSL.noCondition() }
                val values = ArrayList(all.values)
                if (checked.blank) {
                    val blank = aggregate(
                        AggregateSpec<T>().measure("n", Measure.count())
                            .where { t, ctx -> DSL.and(conditionOf(where, t, ctx), scalar.column(t, ctx).isNull) }
                    )
                    val n = blank.firstOrNull()?.get("n", Long::class) ?: 0L
                    if (n > 0) values.add(0, DistinctValues.Value(null, n, null))
                }
                return DistinctValues.answer(values, checked, all.more, labelled)
            }

            // the values that start with the text first; those that have it elsewhere, if the first do not fill
            val pattern = TextCriterion.escape(text)
            val searched = { t: T, ctx: QueryContext ->
                @Suppress("UNCHECKED_CAST")
                CriterionTranslator.folded((if (labelled) label!! else scalar).column(t, ctx) as Field<String?>)
            }
            val starts: JsonConditions<T> = { t, ctx -> searched(t, ctx).like("$pattern%", TextCriterion.ESCAPE) }
            val first = read(starts)
            if (first.values.size > checked.limit) {
                return DistinctValues.answer(first.values, checked, true, labelled)
            }
            val rest = read { t, ctx ->
                DSL.and(searched(t, ctx).like("%$pattern%", TextCriterion.ESCAPE), DSL.not(starts(t, ctx)!!))
            }
            return DistinctValues.answer(first.values + rest.values, checked, first.more || rest.more, labelled)
        }
    }

    /** The expression of a field of the mapping (by name) or of an expression of its table. */
    private fun sourceOf(source: Measure.Source<T>, table: T, ctx: QueryContext): Field<*> {
        source.expression?.let { return it(table, ctx) }
        val scalar = scalars[source.field]
            ?: throw InvalidRequestException(
                "aggregate: ${source.field} is not a scalar field of the mapping $tableName",
            )
        return scalar.column(table, ctx)
    }

    /** The caller's conditions, none when it gives none. */
    private fun conditionOf(where: JsonConditions<T>?, table: T, ctx: QueryContext): Condition =
        where?.invoke(table, ctx) ?: DSL.noCondition()

    private companion object {
        /** The column of `fetchAndCount`'s total, beside each row's JSON. */
        const val TOTAL_COLUMN = "_total"

        val INSTANT_SENTINEL: Instant = Instant.fromEpochMilliseconds(0L)
        val LOCAL_DATE_SENTINEL: LocalDate = LocalDate.of(1970, 1, 1)
        val LOCAL_DATE_TIME_SENTINEL: LocalDateTime = LocalDateTime.of(1970, 1, 1, 0, 0)
        val UUID_SENTINEL: UUID = UUID(0L, 0L)

        /**
         * Reads what the database puts in JSON for a date/time column: ISO-8601 with offset, or the form without
         * offset (`2024-01-15T10:30:00` or `2024-01-15 10:30:00[.n]`), assumed in UTC.
         */
        fun parseTimestamp(text: String): OffsetDateTime {
            // Without offset (the plain TIMESTAMP column) the attempt with offset would always fail: read directly, without
            // the exception, which in a large collection cost more than the query itself (50k dates: 164 ms via exception, 23 ms direct).
            if (!hasOffset(text)) {
                return LocalDateTime.parse(text.replace(' ', 'T')).atOffset(ZoneOffset.UTC)
            }
            return try {
                OffsetDateTime.parse(text)
            } catch (_: DateTimeParseException) {
                LocalDateTime.parse(text.replace(' ', 'T')).atOffset(ZoneOffset.UTC)
            }
        }

        /** Whether the text carries an offset: `Z`, or `+`/`-` after the date (the date has hyphens; the time does not). */
        fun hasOffset(text: String): Boolean {
            val time = text.indexOfAny(charArrayOf('T', ' '))
            if (time < 0) return false
            for (i in time + 1 until text.length) {
                val c = text[i]
                if (c == 'Z' || c == 'z' || c == '+' || c == '-') return true
            }
            return false
        }

        fun parseInstant(text: String): Instant {
            val instant = parseTimestamp(text).toInstant()
            return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
        }

        /**
         * The table's primary key, resolved on the given instance (which has its own alias).
         *
         * It comes from the jOOQ-generated table, not from a declaration. Serves the child collection slice, which
         * needs something to say "these rows, and not the others" by.
         *
         * @throws IllegalStateException if the table declares no primary key, or if it is composite — a
         *         single-column `IN` cannot express it, and approximate SQL would silently return the wrong collection
         */
        /** The alias of the inserted row, in the query that reads it back. */
        private const val INSERTED_ALIAS = "inserted"

        /** The table behind an aliased instance (the `INSERT` goes to the table, not the alias). */
        private fun unaliased(table: Table<*>): Table<*> = (table as? org.jooq.impl.TableImpl<*>)?.`$aliased`() ?: table

        fun primaryKeyOf(table: Table<*>): Field<Any?> {
            val pk = table.primaryKey
            if (pk == null || pk.fields.isEmpty()) {
                throw IllegalStateException("collection slice requires a primary key, and ${table.name} declares none")
            }
            if (pk.fields.size > 1) {
                throw IllegalStateException(
                    "collection slice does not support a composite primary key: ${table.name} has ${pk.fields.size} key columns"
                )
            }
            val column = pk.fields[0]
            @Suppress("UNCHECKED_CAST")
            return (table.field(column) ?: column) as Field<Any?>
        }
    }
}
