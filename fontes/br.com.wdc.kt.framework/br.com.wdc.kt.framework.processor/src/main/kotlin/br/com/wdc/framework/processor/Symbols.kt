package br.com.wdc.framework.processor

import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeArgument
import com.google.devtools.ksp.symbol.KSTypeParameter

// What the processors read of the symbols, and how they write a name

/** What a processor refuses, on the node that causes it. */
internal class Refused(val node: KSNode, message: String) : RuntimeException(message)

/** [type] with its aliases opened, each one's arguments in place, `null` where any of them takes it. */
internal fun expanded(type: KSType): KSType {
    val alias = type.declaration as? KSTypeAlias ?: return type
    val arguments = alias.typeParameters.map { it.name.asString() }.zip(type.arguments).toMap()
    val open = expanded(placed(alias.type.resolve(), arguments))
    return if (type.isMarkedNullable) open.makeNullable() else open
}

/** [type], written over an alias's parameters, with its [arguments]. */
private fun placed(type: KSType, arguments: Map<String, KSTypeArgument>): KSType =
    if (arguments.isEmpty() || type.arguments.isEmpty()) type else type.replace(
        type.arguments.map { argument ->
            val held = argument.type?.resolve()?.declaration
            if (held is KSTypeParameter) arguments[held.simpleName.asString()] ?: argument else argument
        },
    )

internal fun declarationOf(type: KSType): KSDeclaration = expanded(type).declaration

/** The class's name as this package's code writes it: relative to [pkg] when it is there, qualified when not. */
internal fun ref(declaration: KSDeclaration, pkg: String): String {
    val names = generateSequence(declaration) { it.parentDeclaration }.map { identifier(it.simpleName.asString()) }
        .toList().reversed().joinToString(".")
    val itsPackage = declaration.packageName.asString()
    return if (itsPackage == pkg || itsPackage.isEmpty()) names else packageOf(declaration) + "." + names
}

/** The package of [declaration] as code writes it. */
internal fun packageOf(declaration: KSDeclaration): String =
    declaration.packageName.asString().split('.').joinToString(".", transform = ::identifier)

/** Refuses the second of two classes whose generated objects would have one name in one package. */
internal class GeneratedNames(private val suffix: String) {
    private val taken = HashMap<String, KSClassDeclaration>()

    fun take(type: KSClassDeclaration): String {
        val name = nameOf(type, suffix)
        val other = taken.putIfAbsent(type.packageName.asString() + "." + name, type)
        if (other != null) {
            throw Refused(type, "$name is already the generated object of ${ref(other, other.packageName.asString())}: rename one of the two")
        }
        return name
    }
}

internal fun isAnnotation(annotation: KSAnnotation, qualifiedName: String): Boolean =
    annotation.shortName.asString() == qualifiedName.substringAfterLast('.') &&
        annotation.annotationType.resolve().declaration.qualifiedName?.asString() == qualifiedName

/** The object generated for a class: its enclosing types and its own name, then [suffix] (`ProductStructsProductItemCodec`). */
internal fun nameOf(type: KSClassDeclaration, suffix: String): String =
    generateSequence<KSDeclaration>(type) { it.parentDeclaration }.map { it.simpleName.asString() }
        .toList().reversed().joinToString("") + suffix

private val KEYWORDS = setOf(
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is",
    "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof",
    "val", "var", "when", "while",
)

private val PLAIN_NAME = Regex("[\\p{L}_][\\p{L}\\p{Nd}_]*")

/** A name as code writes it: between backticks when it is a keyword, or no plain name. */
internal fun identifier(name: String) = if (name in KEYWORDS || !PLAIN_NAME.matches(name)) "`$name`" else name

internal fun literal(text: String): String {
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
