package br.com.wdc.store.api.impl.product

import br.com.wdc.store.api.impl.product.ProductApiImpls.ProductImageUpdateImpl
import br.com.wdc.store.api.impl.product.ProductApiImpls.ProductPriceUpdateImpl
import br.com.wdc.store.api.product.ProductImageUpdate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the server takes for a product's price and image: the rules its implementations hold. */
class ProductValidityTest {

    @Test
    fun theValidPrices_areMoreThanZero_atMostAMillion_inWholeCents() {
        for (price in listOf(0.01, 0.29, 19.99, 45.3, 100.0, 999_999.99, 1_000_000.0)) {
            assertTrue(ProductPriceUpdateImpl.isValid(price), "$price")
        }
        // a fraction of a cent, however small, is refused: no tolerance lets it through
        for (price in listOf(0.0, 0.001, 19.995, 1.0000001, 19.990000001, 1_000_000.01, Double.NaN, Double.NEGATIVE_INFINITY)) {
            assertFalse(ProductPriceUpdateImpl.isValid(price), "$price")
        }
    }

    @Test
    fun aValidImage_isAPngOrAJpegByItsFirstBytes_withinTheLargestSize() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertTrue(ProductImageUpdateImpl.isValid(png))
        assertTrue(ProductImageUpdateImpl.isValid(jpeg))
        assertTrue(ProductImageUpdateImpl.isValid(png.copyOf(ProductImageUpdate.MAX_IMAGE)), "at the largest size")

        assertFalse(ProductImageUpdateImpl.isValid(png.copyOf(ProductImageUpdate.MAX_IMAGE + 1)), "a byte past it")
        assertFalse(ProductImageUpdateImpl.isValid(png.copyOf(3)), "shorter than a signature")
        assertFalse(ProductImageUpdateImpl.isValid("GIF89a".encodeToByteArray()), "another format")
        assertFalse(ProductImageUpdateImpl.isValid(ByteArray(0)))
    }
}
