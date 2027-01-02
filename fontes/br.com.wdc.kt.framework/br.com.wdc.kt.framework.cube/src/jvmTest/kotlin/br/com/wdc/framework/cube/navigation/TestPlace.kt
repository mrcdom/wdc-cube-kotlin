package br.com.wdc.framework.cube.navigation

import br.com.wdc.framework.cube.CubePlace

/**
 * Test places, made in this order so their ids grow from [ROOT] to [SETTINGS]. Each one's presenter is what the
 * application makes for it ([TestApp.make]): a [TestPresenter], unless the test says otherwise.
 */
object TestPlace {
    val ROOT: CubePlace = CubePlace.root("root") { app: TestApp -> app.make(TestPlace.ROOT) }
    val HOME: CubePlace = ROOT.child("home") { app: TestApp -> app.make(TestPlace.HOME) }
    val PRODUCTS: CubePlace = ROOT.child("products") { app: TestApp -> app.make(TestPlace.PRODUCTS) }
    val PRODUCT_DETAIL: CubePlace = PRODUCTS.child("detail") { app: TestApp -> app.make(TestPlace.PRODUCT_DETAIL) }
    val CART: CubePlace = ROOT.child("cart") { app: TestApp -> app.make(TestPlace.CART) }
    val RECEIPT: CubePlace = ROOT.child("receipt") { app: TestApp -> app.make(TestPlace.RECEIPT) }
    val SETTINGS: CubePlace = ROOT.child("settings") { app: TestApp -> app.make(TestPlace.SETTINGS) }
}
