package br.com.wdc.store.view.compose.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.BetaInteropApi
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
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSObject
import platform.posix.memcpy

/** Answers the document picker: the files picked, or none when it was cancelled. */
private class PickerAnswer(val answered: (List<NSURL>) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        answered(didPickDocumentsAtURLs.filterIsInstance<NSURL>())
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
        answered(emptyList())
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

private fun pickedFile(url: NSURL): PickedFile {
    val size = url.path?.let { NSFileManager.defaultManager.attributesOfItemAtPath(it, null)?.get(NSFileSize) as? NSNumber }
    val type = url.pathExtension?.let { UTType.typeWithFilenameExtension(it)?.preferredMIMEType }
    return PickedFile(url.lastPathComponent ?: "file", type, size?.longLongValue ?: 0L) {
        withContext(Dispatchers.IO) {
            bytesOf(NSData.dataWithContentsOfURL(url) ?: error("${url.lastPathComponent}: cannot be read"))
        }
    }
}

@Composable
actual fun rememberFilePicker(types: List<String>, onPicked: (PickedFile) -> Unit): () -> Unit {
    val controller = LocalUIViewController.current
    val picked = rememberUpdatedState(onPicked)
    val answer = remember { PickerAnswer { urls -> urls.firstOrNull()?.let { picked.value(pickedFile(it)) } } }
    return remember(types, controller) {
        {
            val contentTypes = types.mapNotNull { UTType.typeWithMIMEType(it) }
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = contentTypes, asCopy = true)
            picker.delegate = answer
            picker.allowsMultipleSelection = false
            controller.presentViewController(picker, animated = true, completion = null)
        }
    }
}

@Composable
internal actual fun rememberFileSaver(): suspend (name: String, type: String, content: ByteArray) -> Boolean {
    val controller = LocalUIViewController.current
    // The answer of the export picker that is open; a delegate is held weakly, so it is kept here.
    val pending = remember { arrayOfNulls<CompletableDeferred<Boolean>>(1) }
    val answer = remember { PickerAnswer { urls -> pending[0]?.complete(urls.isNotEmpty()); pending[0] = null } }
    return remember(controller) {
        { name, _, content ->
            val file = NSURL.fileURLWithPath(NSTemporaryDirectory() + name)
            withContext(Dispatchers.IO) { dataOf(content).writeToURL(file, atomically = true) }
            val done = CompletableDeferred<Boolean>()
            pending[0]?.complete(false)
            pending[0] = done
            withContext(Dispatchers.Main) {
                val picker = UIDocumentPickerViewController(forExportingURLs = listOf(file), asCopy = true)
                picker.delegate = answer
                controller.presentViewController(picker, animated = true, completion = null)
            }
            done.await()
        }
    }
}
