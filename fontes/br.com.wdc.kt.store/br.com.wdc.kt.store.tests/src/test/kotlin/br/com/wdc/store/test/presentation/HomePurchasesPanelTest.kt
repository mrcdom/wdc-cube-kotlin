package br.com.wdc.store.test.presentation

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.store.api.purchase.PurchasesPageQuery
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.presentation.presenter.restricted.home.PurchasesPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.ProductKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.CartViewMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.ReceiptViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The home's purchases panel: which page of the user's statement it shows, as the view tells how many purchases it
 * fits, the user turns the page and the address asks for one. The seed gives admin two purchases.
 */
class HomePurchasesPanelTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-home-purchases")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val app = StoreApplicationMock()

    @AfterEach
    fun tearDown() {
        app.release()
    }

    private fun home() = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private fun panel(): PurchasesPanelScope = home().getPurchasesPanelScope()

    private suspend fun signInAsAdmin() {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView)
        login.scope.userName = "admin"
        login.scope.onEnter(login.scope.userName, "admin")
        home()
    }

    private val seededPurchases get() = setOf(DBReset.ADMIN_FIRST_PURCHASE_ID, DBReset.ADMIN_SECOND_PURCHASE_ID)

    @Test
    fun untilTheViewTellsItsCapacity_nothingIsLoaded_andTheFirstCapacityKeepsThePageOfTheAddress() {
        runBlocking {
            signInAsAdmin()
            HomeKeys(app).apply { purchasesPage = 2 }.flip()

            val panel = panel()
            assertEquals(2, panel.page, "the page the address asked for")
            assertTrue(panel.purchases.isEmpty(), "how many fit is not known yet")
            assertEquals(0, panel.totalCount)

            panel.onItemSizeCapacityChanged(1)

            assertEquals(1, panel.pageSize)
            assertEquals(2, panel.page, "the first capacity does not turn the page")
            assertEquals(2, panel.totalCount)
            val onTheSecondPage = panel.purchases.single().id

            // a view that now fits more starts over: the page it was on means something else
            panel.onItemSizeCapacityChanged(2)

            assertEquals(2, panel.pageSize)
            assertEquals(1, panel.page)
            assertEquals(seededPurchases, panel.purchases.map { it.id }.toSet())
            assertEquals(onTheSecondPage, panel.purchases[1].id, "the same order, cut in pages")
        }
    }

    @Test
    fun onceTheCapacityIsKnown_thePageOfAnAddress_isLoaded_evenWhenTheAddressIsOfAPlaceInsideTheHome() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(1)
            assertEquals(1, panel().page)
            val onTheFirstPage = panel().purchases.single().id

            // the address of a product, with the page of the panel behind it
            ProductKeys(app).apply {
                productId = DBReset.WILSON_BALL_ID
                purchasesPage = 2
            }.flip()

            assertEquals(DBReset.WILSON_BALL_ID, ProductViewMock.cast(home().contentView).scope.product!!.id)
            assertEquals(2, panel().page)
            val onTheSecondPage = panel().purchases.single().id
            assertEquals(seededPurchases, setOf(onTheFirstPage, onTheSecondPage))

            // and an address without a page is the first one (a navigation made inside the app starts from the
            // address it is at, page included: the page is taken out)
            HomeKeys(app).apply { purchasesPage = 1 }.flip()

            assertEquals(1, panel().page)
            assertEquals(onTheFirstPage, panel().purchases.single().id)
        }
    }

    @Test
    fun aPageJustPastTheEnd_isTheLastOne_withItsPurchases() {
        runBlocking {
            signInAsAdmin()
            val panel = panel()

            // two purchases, one per page: pages 1 and 2
            panel.onItemSizeCapacityChanged(1)
            panel.onPageChange(3)
            assertEquals(2, panel.page)
            assertEquals(1, panel.purchases.size)

            // two purchases, two per page: page 1 alone
            panel.onItemSizeCapacityChanged(2)
            panel.onPageChange(2)
            assertEquals(1, panel.page)
            assertEquals(2, panel.purchases.size)
            assertEquals(2, panel.totalCount)
        }
    }

    @Test
    fun aPageOrACapacityThatDidNotCome_changesNothing_andOneBelowTheFirst_isTheFirst() {
        runBlocking {
            signInAsAdmin()
            val panel = panel()

            panel.onItemSizeCapacityChanged(1)
            val before = panel.pageSize
            panel.onItemSizeCapacityChanged(null)
            assertEquals(before, panel.pageSize, "a capacity the view did not name changes nothing")

            panel.onPageChange(2)
            assertEquals(2, panel.page)
            panel.onPageChange(null)
            assertEquals(2, panel.page, "a page the view did not name changes nothing")

            panel.onPageChange(-3)
            assertEquals(1, panel.page)
            panel.onPageChange(2)
            panel.onPageChange(0)
            assertEquals(1, panel.page, "pages count from 1: page 0 is none, and the first is shown")
            assertEquals(1, panel.purchases.size)

            panel.onItemSizeCapacityChanged(-5)
            assertEquals(1, panel.pageSize, "a view fits one purchase at least")
        }
    }

    /** The purchases are read again when the Home's content goes back to empty, not on every navigation that ends there. */
    @Test
    fun thePurchasesAreReadAgain_whenTheUserComesBackToTheHome_notOnEveryNavigationToIt() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(1)

            var reads = 0
            val real = app.actions
            app.actions = object : ActionRunner {
                override suspend fun <O> run(action: ApiAction<O>): O {
                    if (action is PurchasesPageQuery) reads++
                    return real.run(action)
                }
            }

            // the Home again, its content already empty
            HomeKeys(app).flip()
            assertEquals(0, reads)

            // back from a product
            home().getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
            assertEquals(0, reads)
            HomeKeys(app).flip()
            assertEquals(1, reads)
        }
    }

    /** A load of the purchases that fails goes to the log: the user did nothing, so no toast, and the panel keeps what it had. */
    @Test
    fun aLoadThatFails_leavesThePanelAsItWas_withNoToast() {
        runBlocking {
            signInAsAdmin()
            val panel = panel()
            panel.onItemSizeCapacityChanged(1)
            val shown = panel.purchases
            val errors = app.rootScope.errorSeq

            val real = app.actions
            app.actions = object : ActionRunner {
                override suspend fun <O> run(action: ApiAction<O>): O =
                    if (action is PurchasesPageQuery) throw ApiException(Api.Error.UNAVAILABLE) else real.run(action)
            }
            panel.onPageChange(2)

            assertEquals(shown, panel.purchases)
            assertEquals(errors, app.rootScope.errorSeq, "no toast")
            assertEquals(null, app.rootScope.errorMessage)
        }
    }

    @Test
    fun eachPurchaseOfThePanel_showsItsDate_itsTotal_andWhatWasBought() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(10)

            val shown = panel().purchases
            assertEquals(seededPurchases, shown.map { it.id }.toSet())
            for (info in shown) {
                val purchase = env.purchaseRepo.fetchById(info.id)!!
                val items = env.purchaseItemRepo.fetch(PurchaseItemCriteria().withPurchaseId(info.id))
                // the day of the purchase where the client is
                assertEquals(purchase.buyDate!!.toLocalDateTime(app.timeZone).date, info.date, "purchase ${info.id}")
                assertEquals(items.sumOf { it.price!! * it.amount!! }, info.total, 1e-9, "purchase ${info.id}")
                assertEquals(items.size, info.items.size, "one name per item: ${info.items}")
                assertTrue(info.items.none { it.isBlank() }, "${info.items}")
            }
            // the most recent first
            assertTrue(shown[0].date!! >= shown[1].date!!, "${shown.map { it.date }}")
        }
    }

    @Test
    fun afterBuying_thePanelIsBackOnItsFirstPage_withTheNewPurchaseOnTop() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(1)
            panel().onPageChange(2)
            assertEquals(2, panel().page)

            home().getProductsPanelScope().onOpenProduct(DBReset.THREAD_SEAL_TAPE_ID)
            ProductViewMock.cast(home().contentView).scope.onAddToCart(2)
            CartViewMock.cast(home().contentView).scope.onBuy()
            ReceiptViewMock.cast(home().contentView)

            val panel = panel()
            assertEquals(1, panel.page)
            assertEquals(3, panel.totalCount)
            assertFalse(panel.purchases.single().id in seededPurchases, "the purchase just made is the most recent")
        }
    }

    @Test
    fun aPageFarBeyondAnyStatement_inTheAddress_showsTheLastPageThatExists() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(1)

            // an address is whatever the user types: a number past the most, or too large for one, is the same
            for (page in listOf("99999999", "${Int.MAX_VALUE}", "2147483648", "9".repeat(30))) {
                panel().onPageChange(1)
                assertTrue(app.flip("home?hm-page=$page"), page)

                assertEquals(2, panel().page, "two purchases, one per page: the second page is the last ($page)")
                assertEquals(1, panel().purchases.size, page)
                assertEquals(2, panel().totalCount, page)

                // and the address the application publishes from now on is one it can open again
                assertEquals(2, HomeKeys(app).purchasesPage, page)
                assertEquals("home?hm-page=2", app.newIntent().toString(), page)
            }
        }
    }

    @Test
    fun aPageOrACapacityFarBeyondAnyStatement_fromTheView_isBroughtBackToWhatThePanelTakes() {
        runBlocking {
            signInAsAdmin()

            panel().onItemSizeCapacityChanged(Int.MAX_VALUE)

            assertEquals(HomePresenter.MAX_PAGE_SIZE, panel().pageSize)
            assertEquals(seededPurchases, panel().purchases.map { it.id }.toSet())

            panel().onPageChange(Int.MAX_VALUE)

            assertEquals(1, panel().page, "both purchases fit the first page: it is the last one")
            assertEquals(seededPurchases, panel().purchases.map { it.id }.toSet())
            assertNull(home().scope.error)
            assertEquals(null, app.rootScope.errorMessage)
        }
    }

    /** Signing out from a screen inside the Home ends the session first: no page of purchases loads on the way out. */
    @Test
    fun signingOut_loadsNoPurchasesOnTheWayOut() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(5)
            home().getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)

            var reads = 0
            val real = app.actions
            app.actions = object : ActionRunner {
                override suspend fun <O> run(action: ApiAction<O>): O {
                    if (action is PurchasesPageQuery) reads++
                    return real.run(action)
                }
            }
            home().scope.onExit()
            app.answer(true)

            assertEquals(0, reads)
            assertNull(app.subject)
        }
    }

    @Test
    fun aPageAskedPastTheMost_isWrittenAsTheMost() {
        val keys = HomeKeys(app).apply { purchasesPage = Int.MAX_VALUE }
        val address = keys.intent.toString()
        assertTrue(address.contains("-page=" + HomeKeys.MAX_PURCHASES_PAGE), address)
    }

    @Test
    fun withNoPurchase_aPagePastTheEnd_isTheFirst() {
        runBlocking {
            // the seed gives jdoe no purchase: there is no page, and the panel shows the first, empty
            LoginKeys(app).flip()
            val login = LoginViewMock.cast(app.getRootView()!!.contentView)
            login.scope.onEnter("jdoe", "jdoe")
            val panel = panel()

            panel.onItemSizeCapacityChanged(1)
            panel.onPageChange(3)
            assertEquals(1, panel.page)
            assertTrue(panel.purchases.isEmpty())
            assertEquals(0, panel.totalCount)
        }
    }

    /** An address is whatever the user types: a page that is none is the first, never an error. */
    @Test
    fun aPageThatIsNone_inTheAddress_isTheFirst() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(1)
            for (page in listOf("0", "-1", "abc", "1e3", "")) {
                panel().onPageChange(2)
                assertTrue(app.flip("home?hm-page=$page"), page)
                assertEquals(1, panel().page, "hm-page=$page")
                assertEquals(1, panel().purchases.size, "hm-page=$page")
                assertEquals("home", app.newIntent().toString(), "hm-page=$page")
                assertNull(home().scope.error, "hm-page=$page")
            }
        }
    }

    /**
     * The days are the client's: a page that tells its time zone after the Home loaded has the purchases and the
     * receipt read again in it. Admin's second purchase was made at 9:15 a.m. UTC on 04/03/2011: 11:15 p.m. the day
     * before in Honolulu.
     */
    @Test
    fun aTimeZoneToldLater_madeTheDaysOnScreenAgain() {
        runBlocking {
            signInAsAdmin()
            panel().onItemSizeCapacityChanged(10)
            fun shownDay() = panel().purchases.single { it.id == DBReset.ADMIN_SECOND_PURCHASE_ID }.date
            assertEquals(LocalDate(2011, 4, 3), shownDay(), "the test host's client is in UTC")

            app.setClientLocale(ClientLocale(null, "Pacific/Honolulu"))
            assertEquals(LocalDate(2011, 4, 2), shownDay())

            home().getPurchasesPanelScope().onOpenReceipt(DBReset.ADMIN_SECOND_PURCHASE_ID)
            val receipt = ReceiptViewMock.cast(home().contentView).scope
            assertEquals(LocalDate(2011, 4, 2), receipt.receipt!!.date)

            app.setClientLocale(ClientLocale(null, "UTC"))
            assertEquals(LocalDate(2011, 4, 3), receipt.receipt!!.date, "the receipt on screen is read again")
            assertEquals(LocalDate(2011, 4, 3), shownDay())
        }
    }
}
