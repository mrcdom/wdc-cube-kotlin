package br.com.wdc.store.test

import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.scripts.codegen.GenerateViewContract
import br.com.wdc.store.scripts.codegen.GenerateViewContract.AnyMap
import br.com.wdc.store.scripts.codegen.GenerateViewContract.ListOf
import br.com.wdc.store.scripts.codegen.GenerateViewContract.Scalar
import br.com.wdc.store.scripts.codegen.GenerateViewContract.StructRef
import br.com.wdc.store.scripts.codegen.GenerateViewContract.WireType
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.full.createInstance
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The remote views' contract (`GenerateViewContract`) is what the presentation's scopes are now, and what the scopes
 * send is what the contract says.
 */
class ViewContractTest {

    init {
        JsonOutputFactory.installCommon()
    }

    private val fontes: Path = Path.of("../..").toAbsolutePath().normalize()

    @Test
    fun theCommittedContract_isWhatTheScopesAre() {
        val expected = GenerateViewContract.files(fontes)
        val roots = listOf(GenerateViewContract.TS_ROOT, GenerateViewContract.KT_ROOT)
        val existing = roots.flatMap { GenerateViewContract.existing(fontes, it) }.toSet()
        val problems = mutableListOf<String>()
        for ((path, text) in expected) {
            val file = fontes.resolve(path)
            when {
                !Files.isRegularFile(file) -> problems += "missing: $path"
                Files.readString(file) != text -> problems += "stale: $path"
            }
        }
        for (path in existing - expected.keys) problems += "left over: $path"
        assertTrue(
            problems.isEmpty(),
            "the view contract differs from the scopes; run ./gradlew :store-scripts:generateViewContract and commit:\n" +
                problems.joinToString("\n"),
        )
    }

    @Test
    fun eachStructure_writesExactlyTheFieldsOfTheContract() {
        val model = GenerateViewContract.model(fontes)
        assertTrue(model.structs.size >= 5, "the scopes carry structures: ${model.structs.keys}")
        for (struct in model.structs.values) {
            val written = JsonParser.parseString(json(sample(struct.type) as ScopeValue)).asJsonObject
            val name = struct.type.simpleName
            assertEquals(
                struct.fields.map { it.name }.toSet(), written.keySet(),
                "$name writes other fields than the contract says, with every value given",
            )
            for (field in struct.fields) {
                check(written.get(field.name), field.type, "$name.${field.name}")
            }
        }
    }

    @Test
    fun aNullFieldOfAStructure_isLeftOut_asInJava() {
        // a structure arrives whole and replaces the one before, so a null in it has no use: it is not written
        val model = GenerateViewContract.model(fontes)
        for (struct in model.structs.values) {
            val constructor = struct.type.primaryConstructor ?: continue
            val nullable = constructor.parameters.filter { it.type.isMarkedNullable }
            if (nullable.isEmpty()) continue
            constructor.isAccessible = true
            val made = constructor.callBy(constructor.parameters.associateWith { if (it.type.isMarkedNullable) null else sampleOf(it.type) })
            val written = JsonParser.parseString(json(made as ScopeValue)).asJsonObject
            val name = struct.type.simpleName
            for (parameter in nullable) {
                assertTrue(!written.has(parameter.name), "$name writes ${parameter.name} when it is null: $written")
            }
            assertTrue(written.entrySet().none { it.value.isJsonNull }, "$name writes a null: $written")
        }
    }

    private fun check(value: JsonElement, type: WireType, where: String) {
        when (type) {
            is Scalar -> when (type.kind) {
                Scalar.Kind.STRING -> assertTrue(value.isJsonPrimitive && value.asJsonPrimitive.isString, "$where is no string: $value")
                Scalar.Kind.BOOLEAN -> assertTrue(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean, "$where is no boolean: $value")
                else -> assertTrue(value.isJsonPrimitive && value.asJsonPrimitive.isNumber, "$where is no number: $value")
            }
            is ListOf -> {
                assertTrue(value.isJsonArray && value.asJsonArray.size() > 0, "$where is no list: $value")
                value.asJsonArray.forEach { check(it, type.item, "$where[]") }
            }
            AnyMap -> assertTrue(value.isJsonObject, "$where is no object: $value")
            is StructRef -> assertTrue(value.isJsonObject, "$where is no object: $value")
        }
    }

    private fun json(value: ScopeValue): String {
        val out = JsonOutputFactory.createStringOutput()
        value.writeJson(out.output)
        return out.resultString()
    }

    /** A value of [type] with every field given, none of them empty. */
    private fun sample(type: KClass<*>): Any {
        if (type == Message::class) return message()
        val constructor = type.primaryConstructor ?: fail("${type.simpleName} has no primary constructor")
        constructor.isAccessible = true
        val made = if (constructor.parameters.isEmpty()) {
            type.createInstance()
        } else {
            constructor.callBy(constructor.parameters.associateWith { sampleOf(it.type) })
        }
        for (property in type.memberProperties) {
            if (property is KMutableProperty1<*, *> && property.setter.parameters.size == 2) {
                @Suppress("UNCHECKED_CAST")
                (property as KMutableProperty1<Any, Any?>).set(made, sampleOf(property.returnType))
            }
        }
        return made
    }

    private fun sampleOf(type: KType): Any {
        val classifier = type.classifier
        if (classifier is KTypeParameter) return message()
        classifier as KClass<*>
        return when {
            classifier == String::class -> "text"
            classifier == Int::class -> 3
            classifier == Long::class -> 7L
            classifier == Double::class -> 1.5
            classifier == Boolean::class -> true
            classifier.java.isEnum -> classifier.java.enumConstants.first()
            classifier.isSubclassOf(List::class) -> listOf(sampleOf(type.arguments.single().type!!))
            classifier.isSubclassOf(Set::class) -> setOf(sampleOf(type.arguments.single().type!!))
            classifier.isSubclassOf(Map::class) -> mapOf("name" to "value")
            else -> sample(classifier)
        }
    }

    private fun message(): Message {
        val constructor = Message::class.primaryConstructor!!
        constructor.isAccessible = true
        return constructor.call("cart.title", mapOf("count" to "2"))
    }
}
