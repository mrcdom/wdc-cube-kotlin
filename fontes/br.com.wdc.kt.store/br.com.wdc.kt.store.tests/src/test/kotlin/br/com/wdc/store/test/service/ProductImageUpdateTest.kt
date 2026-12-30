package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A product's image is replaced by an administrator or a manager, and refused to a customer, through the codecs. The
 * image is judged by its bytes: a PNG or a JPEG, of at most 2 MB. It reports the step it reached.
 */
class ProductImageUpdateTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-image")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 4, 5)
    }

    private fun runnerOf(vararg roles: String, userId: () -> Long = { DBReset.ADMIN_ID }) =
        LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { StoreCaller(userId(), roles.toSet()) }

    private val admin = runnerOf("ADMIN")
    private val manager = runnerOf("MANAGER", "CUSTOMER")
    private val customer = runnerOf("CUSTOMER") { DBReset.JOHN_DOE_ID }

    private fun errorOf(runner: LocalActionRunner<StoreCaller>, action: ApiAction<*>): ApiError =
        assertThrows(ApiException::class.java) { runBlocking { runner.run(action) } }.error

    private fun imageOf(productId: Long): ByteArray? = runBlocking { ProductRepository.BEAN.get().fetchImage(productId) }

    @Test
    fun anAdministrator_andAManager_replaceTheImage() = runBlocking {
        admin.run(ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, PNG))
        assertArrayEquals(PNG, imageOf(DBReset.FLASH_DRIVE_2GB_ID))

        manager.run(ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, JPEG))
        assertArrayEquals(JPEG, imageOf(DBReset.FLASH_DRIVE_2GB_ID))
    }

    @Test
    fun aCustomer_isForbidden_andTheImageStays() {
        val before = imageOf(DBReset.FLASH_DRIVE_2GB_ID)
        assertSame(Api.Error.FORBIDDEN, errorOf(customer, ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, PNG)))
        assertSame(
            Api.Error.FORBIDDEN, errorOf(customer, ProductImageUpdate(987_654L, "<svg/>".encodeToByteArray())),
            "the role is checked first: a caller who may not learns nothing about the product nor the image",
        )
        assertArrayEquals(before, imageOf(DBReset.FLASH_DRIVE_2GB_ID))
    }

    @Test
    fun anAdministrator_isRefusedWhatIsNoImage() {
        val before = imageOf(DBReset.FLASH_DRIVE_2GB_ID)
        val tooLarge = ByteArray(ProductImageUpdate.MAX_IMAGE + 1).also { PNG.copyInto(it) }
        for (image in listOf(ByteArray(0), "<svg/>".encodeToByteArray(), PNG.copyOf(3), tooLarge)) {
            assertSame(
                ProductStructs.Error.INVALID_IMAGE, errorOf(admin, ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, image)),
                "${image.size} bytes",
            )
        }
        assertArrayEquals(before, imageOf(DBReset.FLASH_DRIVE_2GB_ID))
    }

    @Test
    fun anAdministrator_findsNoProductThatDoesNotExist() {
        assertSame(ProductStructs.Error.NOT_FOUND, errorOf(admin, ProductImageUpdate(987_654L, PNG)))
    }

    @Test
    fun theChange_reportsTheStepsItReached_andAnImageRefused_onlyTheCheck() = runBlocking {
        val steps = mutableListOf<ProductImageUpdate.Step>()
        val sink = ProgressSink<ProductImageUpdate.Step> { steps += it }
        admin.run(ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, PNG), sink)
        assertEquals(listOf(ProductImageUpdate.Step.CHECKING, ProductImageUpdate.Step.SAVING), steps)

        steps.clear()
        val refused = assertThrows(ApiException::class.java) {
            runBlocking { admin.run(ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, ByteArray(0)), sink) }
        }
        assertSame(ProductStructs.Error.INVALID_IMAGE, refused.error)
        assertEquals(listOf(ProductImageUpdate.Step.CHECKING), steps)

        steps.clear()
        assertThrows(ApiException::class.java) {
            runBlocking { customer.run(ProductImageUpdate(DBReset.FLASH_DRIVE_2GB_ID, PNG), sink) }
        }
        assertEquals(emptyList<ProductImageUpdate.Step>(), steps, "a caller who may not is refused before any step")
    }
}
