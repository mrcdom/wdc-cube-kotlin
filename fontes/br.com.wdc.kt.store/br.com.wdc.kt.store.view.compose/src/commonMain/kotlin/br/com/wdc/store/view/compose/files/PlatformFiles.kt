package br.com.wdc.store.view.compose.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.Scope
import kotlin.reflect.KMutableProperty0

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
 * Saves a [Download] a scope offers in [field] ([br.com.wdc.framework.cube.Scope.downloadProp]) once it appears. The
 * view takes it in its drawing, with [Scope.setSilently]: the field empties at once, a later drawing does not save it
 * twice, and [Download.fetched] is left to the hosts that serve a file at an address. It empties the field only while
 * the field still holds what it read, so a download offered meanwhile is saved at the next drawing; one offered while
 * another saves is saved too.
 */
@Composable
fun SaveDownload(scope: Scope, field: KMutableProperty0<Download?>) {
    val save = rememberFileSaver()
    var taken by remember { mutableStateOf<Download?>(null) }
    val offered = field.get()
    if (offered != null) {
        SideEffect {
            if (field.get() === offered) scope.setSilently(field, null)
            taken = offered
        }
    }
    LaunchedEffect(taken) {
        val download = taken ?: return@LaunchedEffect
        try {
            save(download.name, download.type, download.content())
        } finally {
            if (taken === download) taken = null
        }
    }
}
