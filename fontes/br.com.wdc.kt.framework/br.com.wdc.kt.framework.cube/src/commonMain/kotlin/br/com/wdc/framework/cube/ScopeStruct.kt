package br.com.wdc.framework.cube

/**
 * A structure of a scope whose JSON is generated from its primary constructor, at compile time, by the framework's
 * symbol processor (`framework-api-processor`, run by KSP): plain Kotlin with no reflection, the same on every
 * platform. The generated code is an object of the class's package, named by the class's enclosing types and its own
 * name followed by `Json`, and the class writes itself through it:
 *
 * ```kotlin
 * @ScopeStruct
 * data class PetCard(val id: Long, val name: String, val picture: Download? = null) : ScopeValue {
 *     override fun writeJson(json: ExtensibleObjectOutput) = PetCardJson.write(json, this)
 * }
 * ```
 *
 * It marks a `data class`, so the structure is equal by value, as a scope's field needs to tell a change. Each
 * parameter of the constructor, each a `val`, goes under its name, in their order, written as a scope's field writes
 * it ([ScopeValue.write]); a `null` is left out, since a structure arrives whole and absent and `null` read the same.
 * A property of the body does not go. A parameter of a type a remote view cannot be sent is a compile error on the
 * parameter. A structure that is no `data class`, or is generic, keeps a `writeJson` written by hand.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
@MustBeDocumented
annotation class ScopeStruct
