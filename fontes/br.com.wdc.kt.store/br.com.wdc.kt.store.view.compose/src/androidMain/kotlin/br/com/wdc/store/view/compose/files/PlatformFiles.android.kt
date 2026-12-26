package br.com.wdc.store.view.compose.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun pickedFile(context: Context, uri: Uri): PickedFile {
    val resolver = context.contentResolver
    var name = uri.lastPathSegment ?: "file"
    var size = 0L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
        if (row.moveToFirst()) {
            row.getString(0)?.let { name = it }
            if (!row.isNull(1)) size = row.getLong(1)
        }
    }
    return PickedFile(name, resolver.getType(uri), size) {
        withContext(Dispatchers.IO) {
            resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("$name: cannot be read")
        }
    }
}

@Composable
actual fun rememberFilePicker(types: List<String>, onPicked: (PickedFile) -> Unit): () -> Unit {
    val context = LocalContext.current
    val picked = rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) picked.value(pickedFile(context, uri))
    }
    return remember(types, launcher) { { launcher.launch(types.toTypedArray()) } }
}

@Composable
internal actual fun rememberFileSaver(): suspend (name: String, type: String, content: ByteArray) -> Boolean {
    val context = LocalContext.current
    // The place the document creator answers for the save that opened it, while one is open.
    val answer = remember { arrayOfNulls<CompletableDeferred<Uri?>>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        answer[0]?.complete(uri)
        answer[0] = null
    }
    return remember(launcher) {
        { name, _, content ->
            val place = CompletableDeferred<Uri?>()
            answer[0]?.complete(null)
            answer[0] = place
            withContext(Dispatchers.Main) { launcher.launch(name) }
            val uri = place.await()
            uri != null && withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(content) } != null
            }
        }
    }
}
