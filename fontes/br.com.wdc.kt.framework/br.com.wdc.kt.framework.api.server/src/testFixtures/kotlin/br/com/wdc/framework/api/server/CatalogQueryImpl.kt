package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.CatalogQuery

/** The catalog, the same for anybody. */
class CatalogQueryImpl(context: ApiContext<String>) : ApiCall<CatalogQuery, List<String>> {

    override suspend fun run(action: CatalogQuery): List<String> = listOf("coffee maker", "ball")
}
