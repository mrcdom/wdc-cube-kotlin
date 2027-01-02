package br.com.wdc.framework.processor

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getDeclaredProperties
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
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Variance

/** Makes the [ScopeStructProcessor] of a build. */
class ScopeStructProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        ScopeStructProcessor(environment.codeGenerator, environment.logger)
}

/**
 * Writes the JSON of each class marked `@ScopeStruct` (`framework-cube`): an object of the class's package, named by
 * the class's enclosing types and its own name followed by `Json`, whose `write` names each parameter of the primary
 * constructor, a `null` left out. The code is plain Kotlin, with no reflection, so it compiles for every target, and
 * the class's own `writeJson` calls it. A parameter a remote view cannot be sent is a compile error on that parameter.
 */
internal class ScopeStructProcessor(private val codeGenerator: CodeGenerator, private val logger: KSPLogger) : SymbolProcessor {

    private val names = GeneratedNames("Json")

    override fun process(resolver: Resolver): List<KSAnnotated> {
        for (symbol in resolver.getSymbolsWithAnnotation(SCOPE_STRUCT)) {
            try {
                write(symbol)
            } catch (refused: Refused) {
                logger.error(refused.message!!, refused.node)
            }
        }
        return emptyList()
    }

    private fun write(symbol: KSAnnotated) {
        if (symbol !is KSClassDeclaration || symbol.classKind != ClassKind.CLASS || Modifier.DATA !in symbol.modifiers) {
            throw Refused(symbol, "@ScopeStruct marks a data class: a scope's field tells a change by its equality")
        }
        if (generateSequence(symbol) { it.parentDeclaration as? KSClassDeclaration }.any { it.isPrivate() || it.isProtected() }) {
            throw Refused(symbol, "A @ScopeStruct is not private: the object that writes it, of its package, reads it")
        }
        if (symbol.typeParameters.isNotEmpty()) {
            throw Refused(symbol, "A @ScopeStruct has no type parameters: what one holds is not known to be data")
        }
        val jsonName = names.take(symbol)
        if (!isA(symbol, SCOPE_VALUE) || symbol.getDeclaredFunctions().none { it.simpleName.asString() == "writeJson" }) {
            throw Refused(
                symbol,
                "A @ScopeStruct is a ScopeValue written by its generated object: declare " +
                    "override fun writeJson(json: ExtensibleObjectOutput) = $jsonName.write(json, this)",
            )
        }
        val pkg = symbol.packageName.asString()
        val type = ref(symbol, pkg)
        val body = symbol.primaryConstructor!!.parameters.joinToString("") { write(symbol, it) }

        val out = StringBuilder()
        if (pkg.isNotEmpty()) out.append("package ").append(packageOf(symbol)).append("\n\n")
        out.append("import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput\n")
        if ("ScopeValue." in body) out.append("import br.com.wdc.framework.cube.ScopeValue\n")
        out.append("\n/** The JSON of [").append(type)
            .append("], written by the framework's symbol processor from its constructor. */\n")
        out.append("internal object ").append(jsonName).append(" {\n\n")
        out.append("    fun write(json: ExtensibleObjectOutput, value: ").append(type).append(") {\n")
        out.append("        json.beginObject()\n").append(body).append("        json.endObject()\n    }\n}\n")

        val file = codeGenerator.createNewFile(Dependencies(false, symbol.containingFile!!), pkg, jsonName)
        file.writer(Charsets.UTF_8).use { it.write(out.toString()) }
    }

    /** The lines that write a parameter of [struct]. */
    private fun write(struct: KSClassDeclaration, parameter: KSValueParameter): String {
        val name = parameter.name!!.asString()
        if (parameter.isVar) {
            throw Refused(parameter, "A parameter of a @ScopeStruct is a val: changed in place, no field would tell the change")
        }
        val property = struct.getDeclaredProperties().first { it.simpleName.asString() == name }
        if (property.isPrivate() || property.isProtected()) {
            throw Refused(parameter, "'$name' is private, and every parameter of a @ScopeStruct goes to the client")
        }
        val type = expanded(parameter.type.resolve())
        if (type.isError) throw Refused(parameter, "The type of '$name' does not resolve")
        requireData(type, parameter, name)
        val of = if (type.isMarkedNullable) "it" else "value.${identifier(name)}"
        val written = when (type.declaration.qualifiedName?.asString()) {
            "kotlin.String", "kotlin.Boolean", "kotlin.Long", "kotlin.Double" -> "json.name(${literal(name)}).value($of)"
            "kotlin.Int" -> "json.name(${literal(name)}).value($of.toLong())"
            else -> null
        }
        val lines = if (written != null) listOf(written) else listOf("json.name(${literal(name)})", "ScopeValue.write(json, $of)")
        if (of != "it") return lines.joinToString("") { "        $it\n" }
        val given = "        value.${identifier(name)}?.let {"
        return if (written != null) "$given $written }\n" else given + lines.joinToString("") { "\n            $it" } + "\n        }\n"
    }

    /** Refuses a type a scope does not write, in [type] or in the items of a list. What a map holds the contract checks. */
    private fun requireData(type: KSType, where: KSNode, name: String) {
        val open = expanded(type)
        val declaration = open.declaration as? KSClassDeclaration
        val items = declaration != null && isA(declaration, "kotlin.collections.Collection")
        val data = declaration != null && (
            items || declaration.qualifiedName?.asString() in PLAIN || declaration.classKind == ClassKind.ENUM_CLASS ||
                isA(declaration, "kotlin.collections.Map") || (isA(declaration, SCOPE_VALUE) && !isA(declaration, SCOPE))
            )
        if (!data) {
            throw Refused(
                where,
                "'$name' holds a ${open.declaration.simpleName.asString()}, which does not go to a remote view: a text, a number, " +
                    "a Boolean, an enum, a day, a moment, a time, a SortTerm, a Download, a ScopeValue, or a list or a map of them does",
            )
        }
        val sort = declaration.qualifiedName?.asString() == SORT_TERM
        if (items || sort) for (argument in open.arguments) {
            val held = argument.type?.resolve()?.takeIf { argument.variance != Variance.STAR }
                ?: throw Refused(where, "'$name' does not say what its ${declaration.simpleName.asString()} holds")
            if (items) requireData(held, where, name)
        }
    }

    private fun isA(type: KSClassDeclaration, name: String): Boolean = type.qualifiedName?.asString() == name ||
        type.getAllSuperTypes().any { it.declaration.qualifiedName?.asString() == name }

    private companion object {
        const val CUBE = "br.com.wdc.framework.cube"
        const val SCOPE_STRUCT = "$CUBE.ScopeStruct"
        const val SCOPE_VALUE = "$CUBE.ScopeValue"

        const val SCOPE = "$CUBE.Scope"
        const val SORT_TERM = "br.com.wdc.framework.commons.lang.SortTerm"

        /** What a scope writes as one plain value, besides an enum; a download, with its address. */
        val PLAIN = setOf(
            "kotlin.String", "kotlin.Boolean", "kotlin.Long", "kotlin.Int", "kotlin.Short", "kotlin.Byte", "kotlin.Double",
            "kotlin.Float", "kotlinx.datetime.LocalDate", "kotlinx.datetime.LocalDateTime", "kotlinx.datetime.LocalTime",
            "$CUBE.Download", SORT_TERM,
        )
    }
}
