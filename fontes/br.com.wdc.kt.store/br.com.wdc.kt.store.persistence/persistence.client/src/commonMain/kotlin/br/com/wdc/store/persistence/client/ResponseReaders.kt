package br.com.wdc.store.persistence.client

import br.com.wdc.framework.domain.exception.BusinessException

/**
 * The failure for an answer that is not what the operation answers — its field missing, or of another type. It is not
 * an `HTTP <status>` failure: the server answered 200, and what it did is not known from what it said.
 */
internal fun unexpectedAnswer(path: String, problem: String): BusinessException =
    BusinessException("Unexpected answer from $path: $problem")
