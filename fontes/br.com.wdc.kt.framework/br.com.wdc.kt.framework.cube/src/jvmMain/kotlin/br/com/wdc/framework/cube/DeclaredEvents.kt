package br.com.wdc.framework.cube

import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * The events a scope class declares, each with the property that holds it, for whoever generates the clients' side of
 * the contract. The scope is made once per class, with no arguments, and each of its properties that holds an event it
 * declared is read. The framework's dialogs ([ConfirmScope], [AlertScope]) take their values in the constructor, so
 * they are made with placeholders. This is a JVM tool: a running application never needs it,
 * since the scope keeps its own events.
 */
object DeclaredEvents {

    /**
     * One declared event: the property that holds it, its code, the names of its values in the order it takes them, the
     * names of those the client ciphers, and whether a remote view fires it without the user ([ScopeEvent.silent]).
     */
    data class Declared(
        val field: String,
        val code: Int,
        val params: List<String>,
        val ciphered: Set<String>,
        val silent: Boolean = false,
    )

    private val byClass = ConcurrentHashMap<Class<*>, Map<Int, Declared>>()

    /**
     * The events [scopeClass] declares, by code, in the order they were declared.
     *
     * @throws IllegalStateException if the scope cannot be made with no arguments, or if an event it declares is held
     *   by no property
     */
    fun of(scopeClass: Class<out Scope>): Map<Int, Declared> = byClass.computeIfAbsent(scopeClass) { read(it) }

    private fun read(scopeClass: Class<*>): Map<Int, Declared> {
        val scope = make(scopeClass)
        val fieldOf = IdentityHashMap<ScopeEvent, String>()
        var type: Class<*>? = scopeClass
        while (type != null && type != Scope::class.java) {
            for (field in type.declaredFields) {
                if (Modifier.isStatic(field.modifiers) || !ScopeEvent::class.java.isAssignableFrom(field.type)) continue
                field.isAccessible = true
                fieldOf.putIfAbsent(field.get(scope) as ScopeEvent, field.name)
            }
            type = type.superclass
        }
        // a live form field's event is the field's, named by it: [DeclaredFields]
        return scope.declaredEvents().filter { it !is FieldEvent<*> }.associate { event ->
            val field = fieldOf[event]
                ?: throw IllegalStateException("${scopeClass.simpleName}: event code ${event.code} is held by no property")
            event.code to Declared(
                field,
                event.code,
                event.formParams.map { it.name },
                event.formParams.filter { it.ciphered }.map { it.name }.toSet(),
                event.silent,
            )
        }
    }

    /** A scope of [scopeClass], made only to be described. */
    internal fun make(scopeClass: Class<*>): Scope = when (scopeClass) {
        ConfirmScope::class.java -> ConfirmScope("", null)
        AlertScope::class.java -> AlertScope(AlertSeverity.INFO, "", null)
        else -> try {
            val constructor = scopeClass.getDeclaredConstructor()
            constructor.isAccessible = true
            constructor.newInstance() as Scope
        } catch (e: ReflectiveOperationException) {
            throw IllegalStateException("${scopeClass.simpleName} cannot be made with no arguments", e)
        } catch (e: RuntimeException) {
            throw IllegalStateException("${scopeClass.simpleName} cannot be made with no arguments", e)
        }
    }
}

/**
 * The fields a scope class declares with `prop`, `keptProp` or `scopes`, for whoever generates the clients' side of
 * the contract: their names in declaration order, whether each goes to a remote view, and whether it is a list of
 * scopes. A scope's field is private to the framework, so this is how a tool reads them. A JVM tool, as [DeclaredEvents].
 */
object DeclaredProps {

    /** One declared field: its [name], whether it is [sent] to a remote view, and whether it holds a list of [scopes]. */
    data class Declared(val name: String, val sent: Boolean, val scopes: Boolean)

    private val byClass = ConcurrentHashMap<Class<*>, List<Declared>>()

    /**
     * The fields [scopeClass] declares, in declaration order (a superclass's first).
     *
     * @throws IllegalStateException if the scope cannot be made with no arguments
     */
    fun of(scopeClass: Class<out Scope>): List<Declared> = byClass.computeIfAbsent(scopeClass) { type ->
        DeclaredEvents.make(type).declaredProps().map { (name, sent, scopes) -> Declared(name, sent, scopes) }
    }
}

/**
 * The fields of a form a scope class declares ([Scope.field], [Scope.liveField]), for whoever generates the clients'
 * side of the contract: each one's name (its form data name too) and, for a live one, the code of the event it goes
 * as, and its mark ([Scope.markOf]). A live field's event is here, not among [DeclaredEvents]. A JVM tool, as
 * [DeclaredEvents].
 */
object DeclaredFields {

    /**
     * One declared form field: its [name], the [code] of its event when it goes at once (`null` otherwise), and the
     * name of its [mark] ([Scope.markOf]) when it has one.
     */
    data class Declared(val name: String, val code: Int?, val mark: String? = null) {
        /** Whether it goes at once, as a silent event of its own. */
        val live: Boolean get() = code != null
    }

    private val byClass = ConcurrentHashMap<Class<*>, List<Declared>>()

    /**
     * The form fields [scopeClass] declares, in declaration order (a superclass's first).
     *
     * @throws IllegalStateException if the scope cannot be made with no arguments
     */
    fun of(scopeClass: Class<out Scope>): List<Declared> = byClass.computeIfAbsent(scopeClass) { type ->
        DeclaredEvents.make(type).declaredFormFields().map { (name, code, mark) -> Declared(name, code, mark) }
    }
}
