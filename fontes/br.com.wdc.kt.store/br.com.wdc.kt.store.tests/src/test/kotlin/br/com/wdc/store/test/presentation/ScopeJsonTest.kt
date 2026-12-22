package br.com.wdc.store.test.presentation

import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorTooManySignInsSeconds
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.cart.CartItemScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.home.PurchasesPanelScope
import br.com.wdc.store.presentation.presenter.restricted.home.structs.PurchaseInfo
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptScope
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** The JSON each WDC Store scope sends to a remote view, as the React client reads it. */
class ScopeJsonTest {

    init {
        JsonOutputFactory.installCommon()
    }

    @Test
    fun login_hasNoPasswordToSend() {
        // the password reaches the presenter only as the argument of the login's event: the scope never holds it
        val scope = LoginScope().apply { userName = "admin"; loading = true }
        val json = scope.toJson("c:1")
        assertEquals("""{"#":"c:1","userName":"admin","loading":true}""", json)
        assertFalse("password" in json)
    }

    @Test
    fun anError_goesAsItsCodeAndItsMessage_together() {
        val scope = LoginScope().apply { error = ScopeError(6, Message.errorTooManySignInsSeconds(seconds = 30)) }
        assertEquals(
            """{"#":"c:1","error":{"code":6,"message":{"key":"error.tooManySignInsSeconds","args":{"seconds":"30"}}},"loading":false}""",
            scope.toJson("c:1"),
        )
    }

    @Test
    fun home_sendsTheScopesItHolds_asTheIdsOfTheirViews() {
        val product = ProductsPanelScope()
        val cart = CartScope()
        val views = mapOf<Scope, String>(cart to "p:7", product to "a:2")
        val scope = HomeScope().apply { content = cart; productsPanel = product; nickName = "John"; cartItemCount = 3 }
        assertEquals(
            """{"#":"h:1","contentViewId":"p:7","productsPanelViewId":"a:2","nickName":"John","cartItemCount":3}""",
            scope.toJson("h:1") { views.getValue(it) },
        )
    }

    @Test
    fun cart_sendsItsRows_asTheIdsOfTheirViews_andTheTotal() {
        val row = CartItemScope().apply { id = 4; name = "Ball"; price = 12.5; quantity = 2; image = "x.png" }
        val views = mapOf<Scope, String>(row to "i:9")
        assertEquals(
            """{"#":"c:2","rowsViewIds":["i:9"],"total":25.0}""",
            CartScope().apply { rows = listOf(row); total = 25.0 }.toJson("c:2") { views.getValue(it) },
        )
        assertEquals(
            """{"#":"i:9","id":4,"name":"Ball","image":"x.png","price":12.5,"quantity":2}""",
            row.toJson("i:9"),
        )
        assertEquals("""{"#":"c:2","rowsViewIds":[],"total":0.0}""", CartScope().toJson("c:2") { error("none") })
    }

    @Test
    fun productsPanel_notLoadedYet_sendsNoList() {
        // the React panel shows "Loading products..." for a missing list
        assertEquals("""{"#":"a:2"}""", ProductsPanelScope().toJson("a:2"))
    }

    @Test
    fun purchasesPanel_andReceipt_keepTheirShape() {
        val purchase = PurchaseInfo(id = 9, date = 1000, total = 7.5, items = listOf("Ball"))
        assertEquals(
            """{"#":"b:3","purchases":[{"id":9,"date":1000,"total":7.5,"items":["Ball"]}],"page":1,"pageSize":5,"totalCount":6}""",
            PurchasesPanelScope().apply { purchases = listOf(purchase); page = 1; pageSize = 5; totalCount = 6 }.toJson("b:3"),
        )
        val receipt = ReceiptForm(date = 1000, total = 7.5, items = listOf(ReceiptItem(description = "Ball", value = 7.5, quantity = 1)))
        assertEquals(
            """{"#":"r:4","notifySuccess":true,"receipt":{"date":1000,"total":7.5,"items":[{"description":"Ball","value":7.5,"quantity":1}]}}""",
            ReceiptScope().apply { notifySuccess = true; this.receipt = receipt }.toJson("r:4"),
        )
    }
}
