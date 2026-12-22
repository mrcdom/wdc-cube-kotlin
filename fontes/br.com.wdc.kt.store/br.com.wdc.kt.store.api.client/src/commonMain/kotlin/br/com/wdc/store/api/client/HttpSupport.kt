package br.com.wdc.store.api.client

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** A new identifier: of a transport instance, of a call. */
@OptIn(ExperimentalUuidApi::class)
internal fun newId(): String = Uuid.random().toString()
