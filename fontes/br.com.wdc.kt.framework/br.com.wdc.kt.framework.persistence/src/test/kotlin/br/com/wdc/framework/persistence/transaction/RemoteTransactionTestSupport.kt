package br.com.wdc.framework.persistence.transaction

import java.util.UUID

/** A begin under an id made here, as a client does: for the tests of what comes after it. */
internal fun RemoteTransactionCoordinator.open(ownerKey: String?, quotaKey: String? = ownerKey): String =
    begin(UUID.randomUUID().toString(), ownerKey, quotaKey)
