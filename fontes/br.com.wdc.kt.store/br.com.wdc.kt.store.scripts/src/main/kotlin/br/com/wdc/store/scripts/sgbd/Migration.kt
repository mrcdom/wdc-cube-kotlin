package br.com.wdc.store.scripts.sgbd

/**
 * A migration: the steps that bring a database made before it to the schema [DBCreate] makes. Each step runs once, in
 * the order listed, and is recorded in `EN_MIGRATION_LOG` under the migration's name and its own ([MigrationRunner]).
 * The names are what the log keeps: a step's name never changes once released.
 *
 * A step finds out whether there is anything for it to do: it also runs on a database [DBCreate] has just made, where
 * it changes nothing, and on one made before the log, which already has some of what it brings.
 */
interface Migration {

    /** The name its steps are recorded under: the class's. */
    val name: String get() = this::class.java.simpleName

    /** The steps, in the order they run. */
    fun steps(): List<Step>

    /** A step: the name it is recorded under, and what it does. */
    class Step(val name: String, val work: () -> Unit)

    companion object {
        /** A step named [name] that runs [work]. */
        fun step(name: String, work: () -> Unit) = Step(name, work)
    }
}
