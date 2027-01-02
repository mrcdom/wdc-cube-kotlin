package br.com.wdc.framework.domain.criteria

internal actual fun canonicalDecomposition(text: String): String = text.asDynamic().normalize("NFD") as String
