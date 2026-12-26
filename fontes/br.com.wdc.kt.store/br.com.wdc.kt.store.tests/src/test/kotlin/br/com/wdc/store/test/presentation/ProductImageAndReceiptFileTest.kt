package br.com.wdc.store.test.presentation

import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.apiErrorApiForbidden
import br.com.wdc.store.presentation.i18n.errorProductImageInvalid
import br.com.wdc.store.presentation.i18n.productImageChanged
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.ReceiptViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.BasePresentationTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The files of the Store's screens: an administrator replaces a product's image with a file chosen on the client, a
 * file that is no image is refused before it is read, and a receipt is offered as a text file in the user's language.
 */
class ProductImageAndReceiptFileTest : BasePresentationTest() {

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A, 7)

    private suspend fun signIn(userName: String) {
        LoginKeys(app).flip()
        val loginView = LoginViewMock.cast(app.getRootView()!!.contentView)
        loginView.scope.userName = userName
        loginView.scope.onEnter(loginView.scope.userName, userName)
    }

    private fun restricted() = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private suspend fun openTheFlashDrive(userName: String): ProductScope {
        signIn(userName)
        restricted().getProductsPanelScope().onOpenProduct(DBReset.FLASH_DRIVE_2GB_ID)
        return ProductViewMock.cast(restricted().contentView).scope
    }

    private fun chosen(name: String, type: String, bytes: ByteArray, read: () -> Unit = {}): Map<String, Any?> {
        val file = app.keepClientFile(name, type, bytes.size.toLong()) { read(); bytes }
        return mapOf("p.image" to listOf(mapOf("id" to file.id, "name" to file.name, "size" to file.size, "type" to file.type)))
    }

    private suspend fun recordedImage(): ByteArray? = ProductRepository.BEAN.get().fetchImage(DBReset.FLASH_DRIVE_2GB_ID)

    @Test
    fun anAdministrator_replacesTheImage_withAFileChosenOnTheClient() = runBlocking {
        val product = openTheFlashDrive("admin")
        assertTrue(product.imageEditable)

        product.dispatch(4, chosen("drive.png", "image/png", png))

        assertEquals(AlertSeverity.SUCCESS, app.alert.severity)
        assertEquals(Message.productImageChanged("2GB Flash Drive"), app.closeAlert().message)
        assertNull(product.imageProgress, "no step is shown once the image is saved")
        assertEquals(1, product.imageVersion, "the views fetch the image again")
        assertNull(product.error)
        assertArrayEquals(png, recordedImage())
    }

    @Test
    fun aFileThatIsNoImage_isRefused_beforeItIsRead() = runBlocking {
        val product = openTheFlashDrive("admin")
        val before = recordedImage()
        var reads = 0

        product.dispatch(4, chosen("notes.txt", "text/plain", "hello".encodeToByteArray()) { reads++ })

        assertEquals(6, product.error?.code)
        assertEquals(Message.errorProductImageInvalid(), product.error?.message)
        assertEquals(0, reads, "what the client says of the file spares a read that would be refused")
        assertArrayEquals(before, recordedImage())
    }

    @Test
    fun aFileThatSaysItIsAnImage_isJudgedByItsBytes() = runBlocking {
        val product = openTheFlashDrive("admin")
        val before = recordedImage()

        product.dispatch(4, chosen("fake.png", "image/png", "<svg/>".encodeToByteArray()))

        assertEquals(7, product.error?.code, "the server refused the bytes")
        assertNull(product.imageProgress)
        assertEquals(0, product.imageVersion, "an image refused leaves the one shown")
        assertArrayEquals(before, recordedImage())
    }

    @Test
    fun aCustomer_isNotOffered_andIsRefusedWhenSendingAnyway() = runBlocking {
        val product = openTheFlashDrive("jdoe")
        assertFalse(product.imageEditable)
        val before = recordedImage()

        product.dispatch(4, chosen("drive.png", "image/png", png))

        assertEquals(7, product.error?.code)
        assertEquals(Message.apiErrorApiForbidden(), product.error?.message)
        assertFalse(product.imageEditable)
        assertArrayEquals(before, recordedImage())
    }

    @Test
    fun aReceipt_isOfferedAsATextFile_inTheUsersLanguage_andEmptiesOnceFetched() = runBlocking {
        app.setClientLocale(ClientLocale("pt-BR", "America/Sao_Paulo"))
        signIn("admin")
        restricted().getPurchasesPanelScope().onOpenReceipt(DBReset.ADMIN_SECOND_PURCHASE_ID)
        val receipt = ReceiptViewMock.cast(restricted().contentView).scope
        assertNull(receipt.download)

        receipt.dispatch(2, emptyMap())

        val download = receipt.download!!
        assertEquals("receipt-${DBReset.ADMIN_SECOND_PURCHASE_ID}.txt", download.name)
        assertTrue(download.type.startsWith("text/plain"))
        val text = download.content().decodeToString()
        assertTrue(text.startsWith("Recibo da compra "), text)
        assertTrue(text.contains("TOTAL: $"), text)

        download.fetched()
        assertNull(receipt.download, "a download fetched is taken out of its field")
    }
}
