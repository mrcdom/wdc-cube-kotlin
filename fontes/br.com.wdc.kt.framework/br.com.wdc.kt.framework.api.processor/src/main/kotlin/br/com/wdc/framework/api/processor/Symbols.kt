package br.com.wdc.framework.api.processor

import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias

// What the processors read of the symbols, and how they write a name

/** What a processor refuses, on the node that causes it. */
internal class Refused(val node: KSNode, message: String) : RuntimeException(message)

/** [type] with its aliases opened. */
internal fun expanded(type: KSType): KSType {
    var open = type
    while (true) open = (open.declaration as? KSTypeAlias ?: return open).type.resolve()
}

internal fun declarationOf(type: KSType): KSDeclaration = expanded(type).declaration

/** The class's name as this package's code writes it: relative to [pkg] when it is there, qualified when not. */
internal fun ref(declaration: KSDeclaration, pkg: String): String {
    val names = generateSequence(declaration) { it.parentDeclaration }.map { identifier(it.simpleName.asString()) }
        .toList().reversed().joinToString(".")
    val itsPackage = declaration.packageName.asString()
    return if (itsPackage == pkg || itsPackage.isEmpty()) names else itsPackage + "." + names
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

/** A name as code writes it: a keyword between backticks. */
internal fun identifier(name: String) = if (name in KEYWORDS) "`$name`" else name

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
