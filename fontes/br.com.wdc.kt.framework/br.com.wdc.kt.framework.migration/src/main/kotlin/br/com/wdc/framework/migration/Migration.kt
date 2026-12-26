package br.com.wdc.framework.migration

/**
 * A migration: the steps that bring a database made before it to the schema the application makes now. Each step runs
 * once, in order, and is recorded in the log ([MigrationLog]) under the migration's name and its own
 * ([MigrationRunner]). The names are what the log keeps: a step's name never changes once released.
 *
 * A step finds out whether there is anything for it to do: it also runs on a database the application has just made,
 * where it changes nothing, and on one made before the log, which already has some of what it brings.
 */
interface Migration {

    /** The name its steps are recorded under: the class's. */
    val name: String get() = this::class.java.simpleName

    /** The steps, in the order they run. */
    fun steps(): List<Step>

    /** A step: the name it is recorded under, and what it does, on the connection of the migration. */
    class Step(val name: String, val work: () -> Unit)

    companion object {
        /** A step named [name] that runs [work]. */
        fun step(name: String, work: () -> Unit) = Step(name, work)
    }
}
