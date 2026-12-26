package br.com.wdc.store.nativeui.android.toolkit

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Download
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The system's document picker and creator, for the views: a file the user picks is kept for a presenter to read
 * ([CubeApplication.keepClientFile]); a [Download] is saved where the user says. The activity installs them in its
 * `onCreate` ([install]), as the system asks of what waits for an answer of another activity.
 */
object AndroidFiles {

    private var context: Context? = null
    private var picker: ActivityResultLauncher<Array<String>>? = null
    private var creator: ActivityResultLauncher<String>? = null
    private var picked: ((Uri) -> Unit)? = null
    private var created: CompletableDeferred<Uri?>? = null

    fun install(activity: ComponentActivity) {
        context = activity
        picker = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val answer = picked
            picked = null
            if (uri != null) answer?.invoke(uri)
        }
        creator = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
            created?.complete(uri)
            created = null
        }
    }

    /** Opens the picker for one file of one of the media [types]; [onPicked] gets it, kept by [app]. */
    fun pick(app: CubeApplication, types: List<String>, onPicked: (ChosenFile) -> Unit) {
        val ctx = context ?: return
        picked = { uri -> onPicked(keep(app, ctx, uri)) }
        picker?.launch(types.toTypedArray())
    }

    /** Saves [download], which the view took from its scope, where the user says; answers whether it was saved. */
    suspend fun save(download: Download): Boolean {
        val ctx = context ?: return false
        val place = CompletableDeferred<Uri?>()
        created?.complete(null)
        created = place
        withContext(Dispatchers.Main) { creator?.launch(download.name) }
        val uri = place.await() ?: return false
        val content = download.content()
        return withContext(Dispatchers.IO) {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(content) } != null
        }
    }

    private fun keep(app: CubeApplication, ctx: Context, uri: Uri): ChosenFile {
        val resolver = ctx.contentResolver
        var name = uri.lastPathSegment ?: "file"
        var size = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
            if (row.moveToFirst()) {
                row.getString(0)?.let { name = it }
                if (!row.isNull(1)) size = row.getLong(1)
            }
        }
        return app.keepClientFile(name, resolver.getType(uri), size) {
            withContext(Dispatchers.IO) {
                resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("$name: cannot be read")
            }
        }
    }
}
