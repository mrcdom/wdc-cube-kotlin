package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.criteria.Words
import br.com.wdc.framework.migration.Migration
import java.sql.Connection

/**
 * The database's side of folded text and of words ([Words]): the functions behind `TextCriterion.flike`,
 * `containingFolded`, `startingWithFolded` and `matchingWords`, and the indexes meant to serve them.
 *
 * An application lists [migration] in its migrations before any index that uses the functions, and then the indexes of
 * its own columns ([foldIndex], [wordsIndex]) as steps of its own migrations. Each step runs on the connection the
 * migration runner gives, so a step and its record in the log are one transaction.
 *
 * **PostgreSQL** gets three SQL functions written from the rule of [Words] — the classes of marks and of word
 * characters generated from the same regular expressions, by the JVM that runs the migration:
 * - `wdc_fold(text) → text`: the text without accents and in lower case, what the folded patterns compare;
 * - `wdc_words(text) → tsvector`: the words of a text, by the rule of [Words.split];
 * - `wdc_words_query(text) → tsquery`: the same words, each one as a prefix, all required.
 *
 * They are created in the first schema of the `search_path`, and the translation calls them unqualified, so the
 * session finds them through the same path. Inside, every name is qualified: since PostgreSQL 17 an index build runs
 * its expressions with a `search_path` of `pg_catalog` alone. They are `IMMUTABLE`, so that an index can be built
 * over them; whether the planner uses it is the planner's. It needs PostgreSQL 18 or later (the collation
 * `pg_unicode_fast`, the full lower case of Unicode whatever the column's collation) and a database in UTF8
 * (`normalize`); the trigram index needs the extension `pg_trgm`. A word of [Words.MAX_WORD] characters or more is
 * left out, as by the rule.
 *
 * **H2** gets `wdc_fold` and `wdc_words_match` as aliases of [Words.fold] and [Words.matchesText]: the rule itself. It
 * has no index of either.
 *
 * **The two sides can drift.** The SQL functions hold the classes of characters of the JVM that ran the migration,
 * written once; [Words] and the aliases of H2 follow the JVM that runs the application. After an upgrade of the JVM
 * whose Unicode knows new marks or letters, the two answer differently for those characters. The remedy is a new
 * migration step of the application that runs [functionsDdl] again (`CREATE OR REPLACE`) and then rebuilds the indexes
 * over the functions (`REINDEX INDEX …`), which hold the values of the old ones.
 *
 * **Limits.** The DDL takes plain names only (letters, digits, `_`), and writes them unquoted: a reserved word cannot
 * be the table or the column, and a name with upper-case letters is read in lower case. The indexes name the operator
 * class of `pg_trgm` in the schema given (`public` by default): `CREATE EXTENSION IF NOT EXISTS … SCHEMA public` does
 * nothing when the extension is already installed elsewhere, and the index then fails — pass that schema. Once
 * [wordsIndex] exists, a row whose `wdc_words` is larger than the most a `tsvector` holds (about 1 MB) cannot be
 * written.
 */
object FoldedText {

    /** The words of this many characters or more are left out of `wdc_words` and `wdc_words_query`, as by the rule. */
    private const val MAX_WORD = Words.MAX_WORD

    private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    /**
     * The functions, recorded as `FoldedText.step01_functions`, and on PostgreSQL the extension `pg_trgm` in
     * [trigramSchema], `FoldedText.step02_trigram`.
     */
    fun migration(connection: Connection, trigramSchema: String = "public"): Migration {
        requireName(trigramSchema, "schema")
        return object : Migration {
            override val name = "FoldedText"

            override fun steps() = listOf(
                Migration.step("step01_functions") { createFunctions(connection) },
                Migration.step("step02_trigram") {
                    if (isPostgres(connection)) connection.run(trigramDdl(trigramSchema))
                },
            )
        }
    }

    /**
     * The step that makes the index answering the folded patterns on a column (the condition
     * `wdc_fold(column) LIKE wdc_fold(?)`): on PostgreSQL a trigram index of the folded text, with `pg_trgm` in
     * [trigramSchema]; elsewhere nothing. The index is meant for patterns with runs of three characters or more;
     * whether it is used is the planner's, and the answer is the same either way.
     */
    fun foldIndex(
        connection: Connection,
        index: String,
        table: String,
        column: String,
        trigramSchema: String = "public",
    ): Migration.Step {
        val ddl = foldIndexDdl(index, table, column, trigramSchema)
        return Migration.step(index) { if (isPostgres(connection)) connection.run(ddl) }
    }

    /**
     * The step that makes the index answering `matchingWords` on a column: on PostgreSQL a GIN index of
     * `wdc_words(column)`; elsewhere nothing. Without it the search still answers right, reading every row. With it,
     * a row whose words make a `tsvector` larger than about 1 MB is refused on write.
     */
    fun wordsIndex(connection: Connection, index: String, table: String, column: String): Migration.Step {
        val ddl = wordsIndexDdl(index, table, column)
        return Migration.step(index) { if (isPostgres(connection)) connection.run(ddl) }
    }

    // :: The DDL

    /**
     * The PostgreSQL functions `wdc_fold`, `wdc_words` and `wdc_words_query`. The text is built on the first use,
     * from about a million code points: some tens of milliseconds, once.
     */
    val functionsDdl: String by lazy {
        val prefix = escapedText("'\\&':*") // each word quoted, as a prefix
        "CREATE OR REPLACE FUNCTION wdc_fold(t text) RETURNS text\n" +
            "    LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT\n" +
            "    AS $$ SELECT ${foldSql("t")} $$;\n" +
            "CREATE OR REPLACE FUNCTION wdc_words(t text) RETURNS tsvector\n" +
            "    LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT\n" +
            "    AS $$ SELECT (${wordsSql("t")})::pg_catalog.tsvector $$;\n" +
            "CREATE OR REPLACE FUNCTION wdc_words_query(t text) RETURNS tsquery\n" +
            "    LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT\n" +
            "    AS $$ SELECT pg_catalog.replace(pg_catalog.regexp_replace(${wordsSql("t")}, '[^ ]+', $prefix, 'g')," +
            " ' ', ' & ')::pg_catalog.tsquery $$;\n"
    }

    /** The extension `pg_trgm`, in the schema given. */
    fun trigramDdl(schema: String): String =
        "CREATE EXTENSION IF NOT EXISTS pg_trgm SCHEMA ${requireName(schema, "schema")};\n"

    /** `CREATE INDEX … USING gin (wdc_fold(column) <schema>.gin_trgm_ops)`. */
    fun foldIndexDdl(index: String, table: String, column: String, trigramSchema: String = "public"): String =
        "CREATE INDEX IF NOT EXISTS ${requireName(index, "index")} ON ${requireName(table, "table")}" +
            " USING gin (wdc_fold(${requireName(column, "column")})" +
            " ${requireName(trigramSchema, "schema")}.gin_trgm_ops);"

    /** `CREATE INDEX … USING gin (wdc_words(column))`. */
    fun wordsIndexDdl(index: String, table: String, column: String): String =
        "CREATE INDEX IF NOT EXISTS ${requireName(index, "index")} ON ${requireName(table, "table")}" +
            " USING gin (wdc_words(${requireName(column, "column")}));"

    // :: Internals

    private fun createFunctions(connection: Connection) {
        val product = connection.metaData.databaseProductName
        when {
            product.contains("PostgreSQL", ignoreCase = true) -> connection.run(functionsDdl)
            product.contains("H2", ignoreCase = true) -> {
                val words = Words::class.java.name
                connection.run(
                    "CREATE ALIAS IF NOT EXISTS wdc_fold DETERMINISTIC FOR '$words.fold'",
                    "CREATE ALIAS IF NOT EXISTS wdc_words_match DETERMINISTIC FOR '$words.matchesText'",
                )
            }
            else -> throw UnsupportedOperationException("folded text has no functions for $product")
        }
    }

    private fun isPostgres(connection: Connection): Boolean =
        connection.metaData.databaseProductName.contains("PostgreSQL", ignoreCase = true)

    private fun Connection.run(vararg statements: String) {
        createStatement().use { statement -> statements.forEach { statement.execute(it) } }
    }

    /**
     * [Words.fold] in SQL, over the expression [arg]: the canonical decomposition, the marks removed, the lower case,
     * then the letters of [Words.FOLDS] (one `translate` for those that become one letter, a `replace` for each of the
     * others). The rule folds the letters before the lower case; here the lower case comes first, so that only the
     * lower-case letters of `FOLDS` are looked for, with the same result (the lower case of each upper-case letter of
     * `FOLDS` is one of them).
     */
    private fun foldSql(arg: String): String {
        val lowerCase = Words.FOLDS.entries.filter { (letter, _) -> letter == letter.lowercase() }
        val (single, multi) = lowerCase.partition { (_, folded) -> folded.length == 1 }
        val decomposed = "pg_catalog.normalize($arg, 'NFD')"
        val marks = escapedText("[" + codePoints(Words.MARK) + "]")
        val unmarked = "pg_catalog.regexp_replace($decomposed, $marks, '', 'g')"
        val lowered = "pg_catalog.lower($unmarked COLLATE pg_catalog.pg_unicode_fast)"
        val from = single.joinToString("") { it.key }
        val to = single.joinToString("") { it.value }
        var acc = "pg_catalog.translate($lowered, ${text(from)}, ${text(to)})"
        for ((letter, folded) in multi) {
            acc = "pg_catalog.replace($acc, ${text(letter)}, ${text(folded)})"
        }
        return acc
    }

    /**
     * The words of the folded text [arg], separated by one space, with none at either end, and none of [MAX_WORD]
     * characters or more.
     */
    private fun wordsSql(arg: String): String {
        val notAWord = "[^" + codePoints(Words.WORD_CHARACTER) + "]+"
        val cut = "pg_catalog.regexp_replace(${foldSql(arg)}, ${escapedText(notAWord)}, ' ', 'g')"
        // a word of MAX_WORD characters or more, with the space before it (a bound of PostgreSQL's regular
        // expressions is at most 255)
        val longWord = "(?:^| )(?:[^ ]{${MAX_WORD / 4}}){4}[^ ]*"
        return "pg_catalog.btrim(pg_catalog.regexp_replace($cut, ${escapedText(longWord)}, '', 'g'))"
    }

    /**
     * The code points the pattern accepts, as the ranges of a bracket expression (`̀-ͯ…`), from the rule
     * itself (the JVM's regular expressions).
     */
    private fun codePoints(accepts: Regex): String {
        val matcher = accepts.toPattern().matcher("")
        val out = StringBuilder()
        var from = -1
        var last = -2
        var cp = 0
        while (cp <= Character.MAX_CODE_POINT) {
            if (cp == Character.MIN_SURROGATE.code) {
                cp = Character.MAX_SURROGATE.code + 1 // no surrogate is a character of a text
                continue
            }
            if (matcher.reset(String(Character.toChars(cp))).matches()) {
                if (cp != last + 1) {
                    if (from >= 0) range(out, from, last)
                    from = cp
                }
                last = cp
            }
            cp++
        }
        if (from >= 0) range(out, from, last)
        return out.toString()
    }

    private fun range(out: StringBuilder, from: Int, to: Int) {
        out.append(escaped(from))
        if (to != from) out.append('-').append(escaped(to))
    }

    /** A code point as an escape of PostgreSQL's regular expressions: `́`, `\U0001d165`. */
    private fun escaped(cp: Int): String = if (cp <= 0xffff) "\\u%04x".format(cp) else "\\U%08x".format(cp)

    private fun text(value: String): String = "'" + value.replace("'", "''") + "'"

    /** A text with backslashes, the same whatever `standard_conforming_strings`. */
    private fun escapedText(value: String): String = "E'" + value.replace("\\", "\\\\").replace("'", "''") + "'"

    private fun requireName(name: String, what: String): String {
        require(NAME.matches(name)) { "not a plain SQL name for the $what: $name" }
        return name
    }
}
