package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiCall

/** The catalog, the same for anybody. */
class CatalogQueryImpl(context: ApiContext<String>) : ApiCall<CatalogQuery, List<String>> {

    override suspend fun run(action: CatalogQuery): List<String> = listOf("coffee maker", "ball")
}
