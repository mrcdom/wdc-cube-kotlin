package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ActionContract

/** Every contract of the shop's orders. */
val ORDER_CONTRACTS: List<ActionContract<*, *, *>> =
    listOf(
        PlaceOrder.Contract,
        OrderQuery.Contract,
        OrdersQuery.Contract,
        OrderForget.Contract,
        CatalogQuery.Contract,
        LogoQuery.Contract,
    )
