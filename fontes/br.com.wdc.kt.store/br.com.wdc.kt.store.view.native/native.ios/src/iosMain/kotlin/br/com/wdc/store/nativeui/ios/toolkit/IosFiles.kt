package br.com.wdc.store.nativeui.ios.toolkit

import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Download
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.writeToURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSObject
import platform.posix.memcpy

/** Answers the document picker: the files picked, or none when it was cancelled. */
private class PickerAnswer(private val answered: (List<NSURL>) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        answered(didPickDocumentsAtURLs.filterIsInstance<NSURL>())
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        answered(emptyList())
    }
}

/**
 * The system's document picker, for the views: a file the user picks is kept for a presenter to read
 * ([CubeApplication.keepClientFile]); a [Download] is exported where the user says.
 */
@OptIn(ExperimentalForeignApi::class)
object IosFiles {

    // a picker holds its delegate weakly: the one that is open is held here
    private var answer: PickerAnswer? = null

    /** Opens the picker over [from] for one file of one of the media [types]; [onPicked] gets it, kept by [app]. */
    fun pick(app: CubeApplication, from: UIView, types: List<String>, onPicked: (ChosenFile) -> Unit) {
        val controller = topController(from) ?: return
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = types.mapNotNull { UTType.typeWithMIMEType(it) }, asCopy = true)
        picker.allowsMultipleSelection = false
        val delegate = PickerAnswer { urls ->
            answer = null
            urls.firstOrNull()?.let { onPicked(keep(app, it)) }
        }
        answer = delegate
        picker.delegate = delegate
        controller.presentViewController(picker, animated = true, completion = null)
    }

    /** Exports [download] where the user says, over [from]; answers whether it was saved. */
    suspend fun save(from: UIView, download: Download): Boolean {
        val content = download.content()
        val file = NSURL.fileURLWithPath(NSTemporaryDirectory() + download.name)
        withContext(Dispatchers.IO) { dataOf(content).writeToURL(file, atomically = true) }
        val done = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            val controller = topController(from)
            if (controller == null) {
                done.complete(false)
            } else {
                val picker = UIDocumentPickerViewController(forExportingURLs = listOf(file), asCopy = true)
                val delegate = PickerAnswer { urls ->
                    answer = null
                    done.complete(urls.isNotEmpty())
                }
                answer = delegate
                picker.delegate = delegate
                controller.presentViewController(picker, animated = true, completion = null)
            }
        }
        return done.await()
    }

    private fun topController(from: UIView): UIViewController? {
        var top = from.window?.rootViewController ?: return null
        while (true) top = top.presentedViewController ?: return top
    }

    private fun keep(app: CubeApplication, url: NSURL): ChosenFile {
        val size = url.path?.let { NSFileManager.defaultManager.attributesOfItemAtPath(it, null)?.get(NSFileSize) as? NSNumber }
        val type = url.pathExtension?.let { UTType.typeWithFilenameExtension(it)?.preferredMIMEType }
        val name = url.lastPathComponent ?: "file"
        return app.keepClientFile(name, type, size?.longLongValue ?: 0L) {
            withContext(Dispatchers.IO) {
                bytesOf(NSData.dataWithContentsOfURL(url) ?: error("$name: cannot be read"))
            }
        }
    }

    private fun bytesOf(data: NSData): ByteArray {
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    @OptIn(BetaInteropApi::class)
    private fun dataOf(bytes: ByteArray): NSData =
        if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
}
