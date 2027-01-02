package br.com.wdc.framework.api.processor

import com.google.devtools.ksp.isPrivate
import com.google.devtools.ksp.isProtected
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSValueParameter

/** Makes the [JsonRecordProcessor] of a build. */
class JsonRecordProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        JsonRecordProcessor(environment.codeGenerator, environment.logger)
}

/**
 * Writes the `JsonCodec` of each class marked `@JsonRecord` (`framework-api`): an object of the class's package, named
 * by the class's enclosing types and its own name followed by `Codec`, with a `write` that names each parameter of the
 * primary constructor and a `read` that takes them back through `CodecFields`. The code is plain Kotlin, with no
 * reflection, so it compiles for every target, and the class's companion hands it out
 * (`companion object Codec : JsonCodec<X> by XCodec`). A parameter of a type it cannot write is a compile error on that
 * parameter.
 */
internal class JsonRecordProcessor(private val codeGenerator: CodeGenerator, private val logger: KSPLogger) : SymbolProcessor {

    override fun process(resolver: Resolver): List<KSAnnotated> {
        for (symbol in resolver.getSymbolsWithAnnotation(JSON_RECORD)) {
            if (symbol !is KSClassDeclaration || symbol.classKind != ClassKind.CLASS) {
                logger.error("@JsonRecord marks a class", symbol)
                continue
            }
            try {
                write(symbol)
            } catch (refused: Refused) {
                logger.error(refused.message!!, refused.node)
            }
        }
        return emptyList()
    }

    private fun write(record: KSClassDeclaration) {
        val enclosing = generateSequence(record) { it.parentDeclaration as? KSClassDeclaration }.toList()
        if (enclosing.any { it.isPrivate() || it.isProtected() }) {
            throw Refused(record, "A @JsonRecord is not private: its codec, an object of its package, reads it")
        }
        if (record.typeParameters.isNotEmpty()) {
            throw Refused(record, "A @JsonRecord has no type parameters: its codec writes one type")
        }
        val pkg = record.packageName.asString()
        val codecName = codecNameOf(record)
        val recordType = ref(record, pkg)
        val constructor = record.primaryConstructor
            ?: throw Refused(record, "A @JsonRecord has a primary constructor: its codec reads its parameters")
        val fields = constructor.parameters.map { field(record, it, pkg) }
        fields.groupBy { it.name }.values.firstOrNull { it.size > 1 }?.let {
            throw Refused(it[1].parameter, "Two parameters of a @JsonRecord go under the JSON name '${it[0].name}'")
        }
        requireCodecCompanion(record, codecName)

        val out = StringBuilder()
        if (pkg.isNotEmpty()) out.append("package ").append(pkg).append("\n\n")
        out.append("import br.com.wdc.framework.api.CodecFields\n")
        out.append("import br.com.wdc.framework.api.Codecs\n")
        out.append("import br.com.wdc.framework.api.JsonCodec\n")
        out.append("import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput\n")
        out.append("import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput\n\n")
        out.append("/** The JSON of [").append(recordType)
            .append("], written by the framework's symbol processor from its constructor. */\n")
        out.append("internal object ").append(codecName).append(" : JsonCodec<").append(recordType).append("> {\n\n")
        out.append("    private const val WHAT = ").append(literal(what(record))).append("\n\n")

        // write
        out.append("    override fun write(out: ExtensibleObjectOutput, value: ").append(recordType).append(") {\n")
        out.append("        out.beginObject()\n")
        for (field in fields) out.append(field.write())
        out.append("        out.endObject()\n    }\n\n")

        // read
        out.append("    override fun read(input: ExtensibleObjectInput): ").append(recordType).append(" {\n")
        val nested = fields.mapNotNull { field -> field.nestedCodec?.let { literal(field.name) + " to " + it } }
        if (nested.isEmpty()) {
            out.append("        val fields = CodecFields(input, WHAT)\n")
        } else {
            out.append("        val fields = CodecFields(\n            input, WHAT,\n            mapOf(\n")
            for (entry in nested) out.append("                ").append(entry).append(",\n")
            out.append("            ),\n        )\n")
        }
        out.append("        return ").append(recordType).append("(\n")
        for (field in fields) {
            out.append("            ").append(identifier(field.parameterName)).append(" = ").append(field.read()).append(",\n")
        }
        out.append("        )\n    }\n}\n")

        val file = codeGenerator.createNewFile(Dependencies(false, record.containingFile!!), pkg, codecName)
        file.writer(Charsets.UTF_8).use { it.write(out.toString()) }
    }

    /** What the class declares: `companion object Codec : JsonCodec<X> by XCodec`. */
    private fun requireCodecCompanion(record: KSClassDeclaration, codecName: String) {
        if (!hasCodecCompanion(record)) {
            throw Refused(
                record,
                "A @JsonRecord hands out its codec: declare companion object Codec : JsonCodec<${record.simpleName.asString()}> by $codecName",
            )
        }
    }

    private fun field(record: KSClassDeclaration, parameter: KSValueParameter, pkg: String): Field {
        val parameterName = parameter.name!!.asString()
        if (!parameter.isVal) {
            throw Refused(
                parameter,
                if (parameter.isVar) {
                    "A parameter of a @JsonRecord is a val, not a var: a structure does not change once read"
                } else {
                    "A parameter of a @JsonRecord is a val: its codec reads it back to write it"
                },
            )
        }
        val property = record.getAllProperties().firstOrNull { it.simpleName.asString() == parameterName }
        val annotation = (parameter.annotations + (property?.annotations ?: emptySequence())).firstOrNull { isAnnotation(it, JSON_FIELD) }
        val jsonName = annotation?.let { argument(it, "name") as? String }?.takeIf { it.isNotBlank() } ?: parameterName
        val required = annotation?.let { argument(it, "required") as? Boolean } ?: false
        val omitNull = annotation?.let { argument(it, "omitNull") as? Boolean } ?: false

        val type = parameter.type.resolve()
        if (type.isError) throw Refused(parameter, "The type of '$parameterName' does not resolve")
        val nullable = type.isMarkedNullable
        if (required && nullable) {
            throw Refused(parameter, "A nullable parameter is not required: `null` is one of its values")
        }
        if (omitNull && !nullable) {
            throw Refused(parameter, "Only a nullable parameter leaves its `null` out: '$parameterName' is never `null`")
        }
        val declaration = declarationOf(type)
        val kind = when (declaration.qualifiedName?.asString()) {
            "kotlin.String" -> Kind.Scalar("string")
            "kotlin.Long" -> Kind.Scalar("long")
            "kotlin.Int" -> Kind.Scalar("int")
            "kotlin.Double" -> Kind.Scalar("double")
            "kotlin.Boolean" -> Kind.Scalar("boolean")
            "kotlin.ByteArray" -> Kind.Scalar("bytes")
            "kotlin.collections.List" -> {
                val item = type.arguments.single().type?.resolve() ?: throw refused(type, parameter)
                if (item.isMarkedNullable) {
                    throw Refused(parameter, "A list of a @JsonRecord never holds `null`: its item type is not nullable")
                }
                Kind.ListOf(itemCodecOf(item, parameter, pkg))
            }
            else -> Kind.Nested(codecOf(type, parameter, pkg))
        }
        if (required && kind is Kind.Nested) {
            throw Refused(
                parameter,
                "A structure is not required: one that is not nullable is already refused when it is missing",
            )
        }
        if (annotation?.let { argument(it, "nullable") as? Boolean } == true && !(nullable && kind is Kind.ListOf)) {
            throw Refused(parameter, "Only a nullable list tells its `null` from an empty one: '$parameterName' is no `List<…>?`")
        }
        // on a number, a boolean or bytes, the mark only says so in the API's document: the codec already refuses one
        // that is missing
        val checked = required && (kind is Kind.ListOf || (kind is Kind.Scalar && kind.method == "string"))
        return Field(parameter, parameterName, jsonName, kind, nullable, checked, omitNull)
    }

    /** The codec of an item of a list. */
    private fun itemCodecOf(item: KSType, where: KSNode, pkg: String): String =
        when (declarationOf(item).qualifiedName?.asString()) {
            "kotlin.String" -> "Codecs.STRING"
            "kotlin.Long" -> "Codecs.LONG"
            "kotlin.Int" -> "Codecs.INT"
            "kotlin.Double" -> "Codecs.DOUBLE"
            "kotlin.Boolean" -> "Codecs.BOOLEAN"
            else -> codecOf(item, where, pkg)
        }

    /** The expression of the codec of a value of [type], a class with a codec of its own or an enum. */
    private fun codecOf(type: KSType, where: KSNode, pkg: String): String {
        val declaration = declarationOf(type) as? KSClassDeclaration ?: throw refused(type, where)
        if (hasCodecCompanion(declaration)) return ref(declaration, pkg)
        if (declaration.classKind == ClassKind.ENUM_CLASS) return "Codecs.enumOf(${ref(declaration, pkg)}::valueOf)"
        // its own processing says what it lacks
        if (declaration.annotations.any { isAnnotation(it, JSON_RECORD) }) return ref(declaration, pkg)
        throw refused(type, where)
    }

    private fun refused(type: KSType, where: KSNode) = Refused(
        where,
        "No codec for ${type.declaration.qualifiedName?.asString() ?: type}: a parameter of a @JsonRecord is a String, a Long, an Int, " +
            "a Double, a Boolean, a ByteArray, an enum, a class whose companion is its JsonCodec, or a List of them; a " +
            "class with another keeps a codec written by hand",
    )

    private fun hasCodecCompanion(declaration: KSClassDeclaration): Boolean =
        declaration.declarations.filterIsInstance<KSClassDeclaration>().any { companion ->
            companion.isCompanionObject && companion.superTypes.any {
                declarationOf(it.resolve()).qualifiedName?.asString() == JSON_CODEC
            }
        }

    private fun declarationOf(type: KSType): KSDeclaration {
        var declaration = type.declaration
        while (declaration is KSTypeAlias) declaration = declaration.type.resolve().declaration
        return declaration
    }

    /** The class's name as this package's code writes it: relative to [pkg] when it is there, qualified when not. */
    private fun ref(declaration: KSDeclaration, pkg: String): String {
        val names = generateSequence(declaration) { it.parentDeclaration }.map { identifier(it.simpleName.asString()) }
            .toList().reversed().joinToString(".")
        val itsPackage = declaration.packageName.asString()
        return if (itsPackage == pkg || itsPackage.isEmpty()) names else itsPackage + "." + names
    }

    private fun isAnnotation(annotation: KSAnnotation, qualifiedName: String): Boolean =
        annotation.shortName.asString() == qualifiedName.substringAfterLast('.') &&
            annotation.annotationType.resolve().declaration.qualifiedName?.asString() == qualifiedName

    private fun argument(annotation: KSAnnotation, name: String): Any? =
        annotation.arguments.firstOrNull { it.name?.asString() == name }?.value

    /** `@JsonRecord(what)`, or the class's name in words: `PurchaseLine` → `"the purchase line"`. */
    private fun what(record: KSClassDeclaration): String {
        val given = record.annotations.firstOrNull { isAnnotation(it, JSON_RECORD) }?.let { argument(it, "what") as? String }
        if (!given.isNullOrBlank()) return given
        val words = StringBuilder("the")
        for (c in record.simpleName.asString()) {
            if (c.isUpperCase()) words.append(' ').append(c.lowercaseChar()) else words.append(c)
        }
        return words.toString()
    }

    /** A parameter, as the codec writes and reads it. */
    private class Field(
        val parameter: KSValueParameter,
        val parameterName: String,
        val name: String,
        val kind: Kind,
        val nullable: Boolean,
        val required: Boolean,
        val omitNull: Boolean,
    ) {
        /** The codec CodecFields reads the field with, for an object or an array. */
        val nestedCodec: String?
            get() = when (kind) {
                is Kind.Scalar -> null
                // an enum's name this side does not know reads as `null` where the type has one
                is Kind.Nested -> if (nullable) "Codecs.knownOrNull(${kind.codec})" else "Codecs.nullable(${kind.codec})"
                is Kind.ListOf -> listCodec()
            }

        private fun listCodec() = "Codecs.listOf(${(kind as Kind.ListOf).item}, ${literal(name)}, WHAT)"

        fun write(): String {
            val get = "value." + identifier(parameterName)
            val name = literal(name)
            return when (kind) {
                is Kind.Scalar -> {
                    fun encoded(of: String) = if (kind.method == "bytes") "kotlin.io.encoding.Base64.encode($of)" else of
                    when {
                        required -> "        out.name($name).value(Codecs.required($get, $name, WHAT))\n"
                        !nullable -> "        out.name($name).value(${encoded(get)})\n"
                        omitNull -> "        $get?.let { out.name($name).value(${encoded("it")}) }\n"
                        else -> "        $get.let { if (it == null) out.name($name).nullValue() else out.name($name).value(${encoded("it")}) }\n"
                    }
                }
                is Kind.Nested -> when {
                    !nullable -> "        out.name($name)\n        ${kind.codec}.write(out, $get)\n"
                    omitNull -> "        $get?.let {\n            out.name($name)\n            ${kind.codec}.write(out, it)\n        }\n"
                    else -> "        out.name($name)\n        Codecs.nullable(${kind.codec}).write(out, $get)\n"
                }
                is Kind.ListOf -> when {
                    omitNull -> "        $get?.let {\n            out.name($name)\n            ${listCodec()}.write(out, it)\n        }\n"
                    else -> "        out.name($name)\n        ${listCodec()}.write(out, $get)\n"
                }
            }
        }

        fun read(): String {
            val name = literal(name)
            return when (kind) {
                is Kind.Scalar -> when {
                    required -> "fields.requiredString($name)"
                    nullable -> "fields.${kind.method}OrNull($name)"
                    else -> "fields.${kind.method}($name)"
                }
                is Kind.Nested -> if (nullable) "fields.nestedOrNull($name)" else "fields.nested($name)"
                is Kind.ListOf -> when {
                    nullable -> "fields.nestedOrNull($name)"
                    required -> "fields.nested($name)"
                    else -> "fields.list($name)"
                }
            }
        }
    }

    /** How a field is written and read. */
    private sealed interface Kind {
        /** A text, a number, a flag or bytes: read by CodecFields' [method] (`long`, `longOrNull`, …). */
        class Scalar(val method: String) : Kind

        /** An object or an enum, read and written by [codec]. */
        class Nested(val codec: String) : Kind

        /** A list of values, each read and written by [item]. */
        class ListOf(val item: String) : Kind
    }

    /** What the processor refuses, on the node that causes it. */
    private class Refused(val node: KSNode, message: String) : RuntimeException(message)

    private companion object {
        const val API = "br.com.wdc.framework.api"
        const val JSON_RECORD = "$API.JsonRecord"
        const val JSON_FIELD = "$API.JsonField"
        const val JSON_CODEC = "$API.JsonCodec"

        /** `ProductStructs.ProductItem` → `ProductStructsProductItemCodec`. */
        fun codecNameOf(record: KSClassDeclaration): String =
            generateSequence<KSDeclaration>(record) { it.parentDeclaration }.map { it.simpleName.asString() }
                .toList().reversed().joinToString("") + "Codec"

        private val KEYWORDS = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is",
            "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof",
            "val", "var", "when", "while",
        )

        /** A name as code writes it: a keyword between backticks. */
        fun identifier(name: String) = if (name in KEYWORDS) "`$name`" else name

        fun literal(text: String): String {
            val out = StringBuilder("\"")
            for (c in text) {
                when (c) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '$' -> out.append("\\$")
                    else -> out.append(c)
                }
            }
            return out.append('"').toString()
        }
    }
}
