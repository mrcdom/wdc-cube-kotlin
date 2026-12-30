package br.com.wdc.framework.domain.criteria

import platform.Foundation.NSString
import platform.Foundation.decomposedStringWithCanonicalMapping

@Suppress("CAST_NEVER_SUCCEEDS")
internal actual fun canonicalDecomposition(text: String): String =
    (text as NSString).decomposedStringWithCanonicalMapping
