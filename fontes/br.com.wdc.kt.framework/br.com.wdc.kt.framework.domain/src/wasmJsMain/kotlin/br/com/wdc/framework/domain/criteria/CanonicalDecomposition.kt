package br.com.wdc.framework.domain.criteria

internal actual fun canonicalDecomposition(text: String): String = normalizeNfd(text)

private fun normalizeNfd(text: String): String = js("text.normalize('NFD')")
