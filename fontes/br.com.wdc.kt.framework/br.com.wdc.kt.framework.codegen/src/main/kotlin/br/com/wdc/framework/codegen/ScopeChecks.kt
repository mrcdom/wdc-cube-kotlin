package br.com.wdc.framework.codegen

/**
 * What a test checks of the presentation's scopes, beyond the freshness of their contract: that each structure a scope
 * carries is equal by value, so a field that compares a new value with the one it holds finds a list of equal items
 * loaded again no change, and a remote client does not get it again. A [br.com.wdc.framework.cube.Download] is the
 * exception: each is one offer of a file, equal only to itself.
 * ```
 * ScopeChecks.assertStructsEqualByValue(GenerateViewContract.model(config))
 * ```
 */
object ScopeChecks {

    /** The structures the scopes carry that are no interface and do not declare `equals` and `hashCode`. */
    fun structsWithoutValueEquality(model: GenerateViewContract.Model): List<String> =
        // a download is one offer of a file: offered again, even with the same bytes, it is saved again
        model.structs.keys.filter { it != br.com.wdc.framework.cube.Download::class }.map { it.java }.filter { !it.isInterface }.mapNotNull { type ->
            val equals = type.getMethod("equals", Any::class.java).declaringClass != Any::class.java
            val hashCode = type.getMethod("hashCode").declaringClass != Any::class.java
            when {
                !equals -> "${type.name} needs equals: an equal value set again would go to the client again"
                !hashCode -> "${type.name} needs hashCode, with its equals"
                else -> null
            }
        }

    /** Fails, naming each, unless every structure the scopes carry is equal by value. */
    fun assertStructsEqualByValue(model: GenerateViewContract.Model) {
        val problems = structsWithoutValueEquality(model)
        if (problems.isNotEmpty()) throw AssertionError(problems.joinToString("\n"))
    }
}
