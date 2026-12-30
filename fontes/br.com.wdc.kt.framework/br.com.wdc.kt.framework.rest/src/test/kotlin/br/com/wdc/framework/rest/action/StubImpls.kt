package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.server.ApiCall

/** The implementation of a call that answers [answer], whatever the action: a stub of the tests. */
class Answering<B>(private val answer: B) : ApiCall<Any?, B> {

    override suspend fun run(action: Any?): B = answer
}

/**
 * The implementation of a call that fails with [failure], whatever the action: registered in place of the real one,
 * for a test of what the invoker makes of a failure.
 */
class Failing(private val failure: Throwable) : ApiCall<Any?, Nothing> {

    override suspend fun run(action: Any?): Nothing = throw failure
}
