package br.com.wdc.store.view.compose.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files

/** The media types the desktop knows by a file's extension; any other is asked of the system. */
private val typesByExtension = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "txt" to "text/plain")

private fun typeOf(file: File): String? =
    typesByExtension[file.extension.lowercase()] ?: runCatching { Files.probeContentType(file.toPath()) }.getOrNull()

@Composable
actual fun rememberFilePicker(types: List<String>, onPicked: (PickedFile) -> Unit): () -> Unit {
    val picked = rememberUpdatedState(onPicked)
    return remember(types) {
        {
            val dialog = FileDialog(null as Frame?, null, FileDialog.LOAD)
            dialog.setFilenameFilter { dir, name -> typeOf(File(dir, name)) in types }
            dialog.isVisible = true
            val chosen = dialog.files.firstOrNull()
            if (chosen != null) {
                picked.value(PickedFile(chosen.name, typeOf(chosen), chosen.length()) {
                    withContext(Dispatchers.IO) { chosen.readBytes() }
                })
            }
        }
    }
}

@Composable
internal actual fun rememberFileSaver(): suspend (name: String, type: String, content: ByteArray) -> Boolean = remember {
    { name, _, content ->
        val target = withContext(Dispatchers.Main) {
            val dialog = FileDialog(null as Frame?, null, FileDialog.SAVE)
            dialog.file = name
            dialog.isVisible = true
            dialog.files.firstOrNull()
        }
        if (target != null) withContext(Dispatchers.IO) { target.writeBytes(content) }
        target != null
    }
}
