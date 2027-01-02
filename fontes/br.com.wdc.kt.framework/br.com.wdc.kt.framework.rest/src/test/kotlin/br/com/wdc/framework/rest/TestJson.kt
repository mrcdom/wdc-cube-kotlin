package br.com.wdc.framework.rest

import br.com.wdc.framework.rest.testing.TestResponse
import com.google.gson.JsonElement
import com.google.gson.JsonParser

/** The answer's body read as JSON, for the tests to look into. */
fun TestResponse.json(): JsonElement = JsonParser.parseString(body)
