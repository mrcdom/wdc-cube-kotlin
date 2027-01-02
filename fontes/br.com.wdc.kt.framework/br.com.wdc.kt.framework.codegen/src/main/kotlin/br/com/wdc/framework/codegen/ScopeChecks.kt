package br.com.wdc.framework.codegen

import br.com.wdc.framework.codegen.GenerateViewContract.AnyMap
import br.com.wdc.framework.codegen.GenerateViewContract.EnumRef
import br.com.wdc.framework.codegen.GenerateViewContract.FileRef
import br.com.wdc.framework.codegen.GenerateViewContract.ListOf
import br.com.wdc.framework.codegen.GenerateViewContract.Scalar
import br.com.wdc.framework.codegen.GenerateViewContract.SortOf
import br.com.wdc.framework.codegen.GenerateViewContract.Struct
import br.com.wdc.framework.codegen.GenerateViewContract.StructRef
import br.com.wdc.framework.codegen.GenerateViewContract.WireType
import br.com.wdc.framework.commons.lang.IsoText
import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.ScopeValue
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.KVisibility
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * What a test checks of the structures the presentation's scopes carry, beyond the freshness of their contract:
 * - each is equal by value, so a field that compares a new value with the one it holds finds a list of equal items
 *   loaded again no change, and a remote client does not get it again. A [Download] is the exception: each is one offer
 *   of a file, equal only to itself;
 * - each writes what the contract says: every field of it, of its type, and no other, a `null` left out. A
 *   [br.com.wdc.framework.cube.ScopeStruct] does by its making; a `writeJson` written by hand may not.
 * ```
 * val model = GenerateViewContract.model(config)
 * ScopeChecks.assertStructsEqualByValue(model)
 * ScopeChecks.assertStructsWriteTheContract(model)
 * ```
 */
object ScopeChecks {

    /** The structures the scopes carry that are no interface and do not declare `equals` and `hashCode`. */
    fun structsWithoutValueEquality(model: GenerateViewContract.Model): List<String> =
        // a download is one offer of a file: offered again, even with the same bytes, it is saved again
        model.structs.keys.filter { it != Download::class }.map { it.java }.filter { !it.isInterface }.mapNotNull { type ->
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

    /**
     * The structures the scopes carry that do not write what the contract says, each with what it does. Each is made
     * by its primary constructor, every parameter and every `var` given. [samples] has a value, with every field given,
     * of each class that cannot be made so: one that refuses the values made up, or an interface that a structure
     * holds. What a sample writes for a `null` is not checked, and an interface is not checked by itself.
     */
    fun structsThatWriteOtherwise(model: GenerateViewContract.Model, vararg samples: ScopeValue): List<String> {
        val making = Samples(model, samples.associateBy { it::class })
        // a download is written by the scope that holds it, with its address; an interface, by its classes
        return model.structs.values.filter { it.type != Download::class && !it.type.java.isInterface }.flatMap { struct -> making.problemsOf(struct) }
    }

    /** Fails, naming each, unless every structure the scopes carry writes what the contract says. */
    fun assertStructsWriteTheContract(model: GenerateViewContract.Model, vararg samples: ScopeValue) {
        val problems = structsThatWriteOtherwise(model, *samples)
        if (problems.isNotEmpty()) throw AssertionError(problems.joinToString("\n"))
    }

    /** Makes a value of each structure and compares what it writes with its fields in the contract. */
    private class Samples(private val model: GenerateViewContract.Model, private val given: Map<KClass<out ScopeValue>, ScopeValue>) {

        /** The structures being made, one inside the other. */
        private val open = ArrayList<KClass<*>>()

        fun problemsOf(struct: Struct): List<String> {
            val name = struct.type.simpleName
            val made = try {
                sample(struct.type)
            } catch (failed: Exception) {
                return listOf("${struct.type.qualifiedName} cannot be made to be checked, give a value of it: ${reason(failed)}")
            }
            val full = try {
                written(made)
            } catch (failed: Exception) {
                return listOf("$name does not write itself: ${reason(failed)}")
            }
            val out = ArrayList<String>()
            val expected = struct.fields.map { it.name }.toSet()
            if (full.keySet() != expected) out += "$name writes ${full.keySet()}, and the contract says $expected"
            for (field in struct.fields) full.get(field.name)?.let { check(it, field.type, "$name.${field.name}", out) }

            val nullable = struct.fields.filter { it.nullable }.map { it.name }
            if (struct.type !in given && nullable.isNotEmpty()) {
                val bare = try {
                    written(sample(struct.type, nulls = true))
                } catch (failed: Exception) {
                    return out + "$name does not write itself with its nullable values null: ${reason(failed)}"
                }
                for (field in nullable) if (bare.has(field)) out += "$name writes $field when it is null"
            }
            return out
        }

        /** What made [failed], not the reflection that called it. */
        private fun reason(failed: Throwable): Throwable = (failed as? java.lang.reflect.InvocationTargetException)?.cause ?: failed

        private fun written(value: Any): JsonObject {
            val json = JsonStreamWriter()
            (value as ScopeValue).writeJson(json)
            return JsonParser.parseString(json.result()).asJsonObject
        }

        /** A value of [type] with every parameter given, or its nullable ones `null` when [nulls]. */
        private fun sample(type: KClass<*>, nulls: Boolean = false): Any {
            (given[type] ?: given.values.firstOrNull { type.isInstance(it) })?.let { return it }
            val constructor = checkNotNull(type.primaryConstructor) { "it has no primary constructor" }
            check(!type.isAbstract) { "it is abstract" }
            constructor.isAccessible = true
            val fields = model.structs[type]?.fields?.associateBy { it.name }.orEmpty()
            open += type
            try {
                fun valueFor(name: String?, type: KType) = if (nulls && type.isMarkedNullable) null else valueOf(type, fields[name]?.type)
                val made = constructor.callBy(constructor.parameters.associateWith { valueFor(it.name, it.type) })
                for (property in type.memberProperties.filterIsInstance<KMutableProperty1<*, *>>()) {
                    if (property.name !in fields || property.setter.visibility != KVisibility.PUBLIC) continue
                    property.setter.call(made, valueFor(property.name, property.returnType))
                }
                return made
            } finally {
                open.removeAt(open.lastIndex)
            }
        }

        private fun valueOf(type: KType, wire: WireType?): Any? {
            val classifier = type.classifier
            // the message of a ScopeError<M>, which the contract knows
            if (classifier is KTypeParameter) return if (wire is StructRef) sample(wire.type) else "text"
            classifier as KClass<*>
            return when {
                classifier == String::class -> "text"
                classifier == Int::class -> 3
                classifier == Long::class -> 7L
                classifier == Short::class -> 3.toShort()
                classifier == Byte::class -> 3.toByte()
                classifier == Double::class -> 1.5
                classifier == Float::class -> 1.5f
                classifier == Boolean::class -> true
                classifier == LocalDate::class -> LocalDate(2026, 12, 29)
                classifier == LocalDateTime::class -> LocalDateTime(2026, 12, 29, 9, 30)
                classifier == LocalTime::class -> LocalTime(9, 30)
                classifier == Download::class -> Download.of("text.txt", "text/plain", byteArrayOf(1))
                classifier == SortTerm::class ->
                    SortTerm::class.primaryConstructor!!.call(constantOf(type.arguments.single().type!!.classifier as KClass<*>), true)
                classifier.java.isEnum -> constantOf(classifier)
                // a structure that holds itself (a tree) ends one level down
                classifier.isSubclassOf(Collection::class) -> {
                    val item = type.arguments.single().type!!
                    val items = if (endsHere(item)) emptyList() else listOf(valueOf(item, (wire as? ListOf)?.item))
                    if (classifier.isSubclassOf(Set::class)) items.toSet() else items
                }
                classifier.isSubclassOf(Map::class) -> mapOf("name" to "value")
                type.isMarkedNullable && endsHere(type) -> null
                else -> sample(classifier)
            }
        }

        private fun endsHere(type: KType) = open.count { it == type.classifier } > 1

        private fun constantOf(type: KClass<*>): Enum<*> =
            checkNotNull(type.java.enumConstants.firstOrNull()) { "${type.simpleName} has no constants" } as Enum<*>

        private fun check(value: JsonElement, type: WireType, where: String, out: MutableList<String>) {
            fun require(holds: Boolean, what: String) {
                if (!holds) out += "$where is no $what: $value"
            }
            val plain = value.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
            val text = plain?.takeIf { it.isString }?.asString
            when (type) {
                is Scalar -> when (type.kind) {
                    Scalar.Kind.STRING -> require(text != null, "string")
                    // the one ISO text the contract's clients read back
                    Scalar.Kind.DATE -> require(IsoText.date(text) != null, "day")
                    Scalar.Kind.DATE_TIME -> require(IsoText.dateTime(text) != null, "moment")
                    Scalar.Kind.TIME -> require(IsoText.time(text) != null, "time")
                    Scalar.Kind.BOOLEAN -> require(plain?.isBoolean == true, "boolean")
                    Scalar.Kind.INT, Scalar.Kind.LONG, Scalar.Kind.DOUBLE -> require(plain?.isNumber == true, "number")
                }
                is ListOf -> {
                    // every value is given: an empty list is one the structure did not write
                    require(value.isJsonArray && !value.asJsonArray.isEmpty, "list of what it holds")
                    if (value.isJsonArray) value.asJsonArray.forEach { check(it, type.item, "$where[]", out) }
                }
                AnyMap, is StructRef -> require(value.isJsonObject, "object")
                is EnumRef -> require(text != null && type.type.java.enumConstants.any { (it as Enum<*>).name == text }, type.type.simpleName!!)
                is SortOf -> {
                    val term = value.takeIf { it.isJsonObject }?.asJsonObject
                    require(term?.keySet() == setOf("field", "descending"), "term of an order")
                    term?.get("field")?.let { check(it, type.field, "$where.field", out) }
                    term?.get("descending")?.let { check(it, Scalar(Scalar.Kind.BOOLEAN), "$where.descending", out) }
                }
                FileRef -> out += "$where: a chosen file is an event's value, never a field"
            }
        }
    }
}
