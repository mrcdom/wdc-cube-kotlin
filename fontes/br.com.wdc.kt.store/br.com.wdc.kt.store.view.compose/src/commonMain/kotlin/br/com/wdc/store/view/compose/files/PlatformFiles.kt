package br.com.wdc.store.view.compose.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Download
import br.com.wdc.store.view.compose.bridge.safeCall

/**
 * A file the user picked with the platform's chooser: its name, its media type (`null` when the platform knows none),
 * its size in bytes and a call that reads it. A view hands it to the application
 * ([br.com.wdc.framework.cube.CubeApplication.keepClientFile]) and sends the answer in its event.
 */
class PickedFile(val name: String, val type: String?, val size: Long, val read: suspend () -> ByteArray)

/**
 * A call that opens the platform's file chooser, for one file of one of the media [types] (`image/png`); [onPicked]
 * gets the file the user picked, and nothing happens when they pick none.
 */
@Composable
expect fun rememberFilePicker(types: List<String>, onPicked: (PickedFile) -> Unit): () -> Unit

/**
 * Saves [content] as a file named [name], where the platform keeps what the user downloads: a browser downloads it,
 * a desktop or a phone asks where. Answers whether it was saved.
 */
@Composable
internal expect fun rememberFileSaver(): suspend (name: String, type: String, content: ByteArray) -> Boolean

/**
 * Saves a [Download] a scope offers ([br.com.wdc.framework.cube.Scope.downloadProp]) once it appears, then tells it
 * was fetched, in a turn of [app]'s actions, so the field empties; also when the user saves it nowhere.
 */
@Composable
fun SaveDownload(app: CubeApplication, download: Download?) {
    val save = rememberFileSaver()
    LaunchedEffect(download) {
        if (download == null) return@LaunchedEffect
        try {
            save(download.name, download.type, download.content())
        } finally {
            safeCall { app.runAction { download.fetched() } }
        }
    }
}
