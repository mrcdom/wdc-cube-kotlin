package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiCall

/** The shop's logo, the same for anybody. */
class LogoQueryImpl(context: ApiContext<String>) : ApiCall<LogoQuery, ByteArray> {

    override suspend fun run(action: LogoQuery): ByteArray = byteArrayOf(1, 2, 3)
}
