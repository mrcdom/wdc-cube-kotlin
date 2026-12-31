package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract

/**
 * The name of the action: the simple name of the class the contract is the companion of (`ProductQuery`), or the
 * contract's own class name when it is the companion of none. The contract is common code, where a class has no
 * enclosing class to ask, so the name is read here, on the JVM.
 */
internal val ActionContract<*, *, *>.actionName: String
    get() = this::class.java.enclosingClass?.simpleName ?: this::class.java.simpleName
