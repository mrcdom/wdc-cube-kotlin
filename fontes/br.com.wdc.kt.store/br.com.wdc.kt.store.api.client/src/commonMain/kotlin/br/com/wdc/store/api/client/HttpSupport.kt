package br.com.wdc.store.api.client

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Header that identifies the client instance. */
const val CLIENT_HEADER = "X-Client-Id"

/** Header with the id of one call: the server carries a write out once per id, however many times it arrives. */
const val REQUEST_HEADER = "X-Request-Id"

/** A new identifier: of a transport instance, of a call. */
@OptIn(ExperimentalUuidApi::class)
internal fun newId(): String = Uuid.random().toString()
