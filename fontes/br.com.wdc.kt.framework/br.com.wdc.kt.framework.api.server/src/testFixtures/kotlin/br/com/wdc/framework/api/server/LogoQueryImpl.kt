package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.LogoQuery

/** The shop's logo, the same for anybody. */
class LogoQueryImpl(context: ApiContext<String>) : ApiCall<LogoQuery, ByteArray> {

    override suspend fun run(action: LogoQuery): ByteArray = byteArrayOf(1, 2, 3)
}
