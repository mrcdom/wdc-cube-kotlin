package br.com.wdc.store.nativeui.web.util

import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.Download
import br.com.wdc.store.nativeui.web.bridge.ViewUpdateScheduler
import br.com.wdc.store.nativeui.web.bridge.safeCall
import kotlinx.browser.document
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag
import kotlin.js.Promise

/**
 * Keeps a file the user chose in an `<input type="file">` for a presenter to read
 * ([br.com.wdc.framework.cube.CubeApplication.keepClientFile]), and answers what the event takes.
 */
fun keepChosenFile(file: web.file.File): ChosenFile {
    val blob = file.asDynamic()
    val type = (blob.type as String).ifEmpty { null }
    return ViewUpdateScheduler.app.keepClientFile(blob.name as String, type, (blob.size as Number).toLong()) {
        val buffer = (blob.arrayBuffer() as Promise<org.khronos.webgl.ArrayBuffer>).await()
        org.khronos.webgl.Int8Array(buffer).unsafeCast<ByteArray>()
    }
}

/**
 * Saves a [Download] the view took from its scope while drawing ([br.com.wdc.framework.cube.Scope.setSilently]): the
 * browser downloads its content.
 */
@OptIn(DelicateCoroutinesApi::class)
fun saveDownload(download: Download) {
    GlobalScope.launch {
        safeCall {
            val content = download.content()
            val url = URL.createObjectURL(Blob(arrayOf(content), BlobPropertyBag(type = download.type)))
            val anchor = document.createElement("a") as HTMLAnchorElement
            anchor.href = url
            anchor.download = download.name
            anchor.rel = "noopener"
            document.body?.appendChild(anchor)
            anchor.click()
            anchor.remove()
            kotlinx.browser.window.setTimeout({ URL.revokeObjectURL(url) }, 0)
        }
    }
}
