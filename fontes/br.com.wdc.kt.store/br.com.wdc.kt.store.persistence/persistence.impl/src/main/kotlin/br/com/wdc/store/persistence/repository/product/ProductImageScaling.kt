package br.com.wdc.store.persistence.repository.product

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** A product's image made smaller, for a page that shows it small: what [ProductRepositoryImpl.fetchImage] keeps. */
internal object ProductImageScaling {

    /**
     * [image] scaled to [size] pixels on its longer side, as a PNG. An image already within [size], or one that cannot
     * be read as an image, is answered as it is.
     */
    fun scaled(image: ByteArray, size: Int): ByteArray {
        val original = ImageIO.read(ByteArrayInputStream(image)) ?: return image
        val w = original.width
        val h = original.height
        val scale = size.toDouble() / maxOf(w, h)
        if (scale >= 1.0) return image
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        val resized = BufferedImage(newW, newH, BufferedImage.TYPE_INT_ARGB)
        val g = resized.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.drawImage(original, 0, 0, newW, newH, null)
        g.dispose()
        val out = ByteArrayOutputStream()
        ImageIO.write(resized, "PNG", out)
        return out.toByteArray()
    }
}
