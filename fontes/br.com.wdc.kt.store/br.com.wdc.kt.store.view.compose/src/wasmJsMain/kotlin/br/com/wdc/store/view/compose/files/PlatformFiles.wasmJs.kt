package br.com.wdc.store.view.compose.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@JsFun("""(accept, onPicked) => {
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = accept;
    input.onchange = () => { const file = input.files && input.files[0]; if (file) onPicked(file); };
    input.click();
}""")
private external fun chooseFile(accept: JsString, onPicked: (JsAny) -> Unit)

@JsFun("(file) => file.name") private external fun fileName(file: JsAny): JsString
@JsFun("(file) => file.type") private external fun fileType(file: JsAny): JsString
@JsFun("(file) => file.size") private external fun fileSize(file: JsAny): Double

@JsFun("""(file, onRead, onFailed) => {
    file.arrayBuffer().then(buffer => onRead(new Uint8Array(buffer)), error => onFailed(String(error)));
}""")
private external fun readFile(file: JsAny, onRead: (JsAny) -> Unit, onFailed: (JsString) -> Unit)

@JsFun("(a) => a.length") private external fun byteCount(a: JsAny): Int
@JsFun("(a, i) => a[i]") private external fun byteAt(a: JsAny, i: Int): Int
@JsFun("(n) => new Uint8Array(n)") private external fun newBytes(n: Int): JsAny
@JsFun("(a, i, b) => { a[i] = b; }") private external fun setByte(a: JsAny, i: Int, b: Int)

@JsFun("""(bytes, name, type) => {
    const url = URL.createObjectURL(new Blob([bytes], { type: type }));
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = name;
    anchor.rel = 'noopener';
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
    setTimeout(() => URL.revokeObjectURL(url), 0);
}""")
private external fun downloadBytes(bytes: JsAny, name: JsString, type: JsString)

private suspend fun bytesOf(file: JsAny): ByteArray = suspendCancellableCoroutine { cont ->
    readFile(
        file,
        onRead = { data -> cont.resume(ByteArray(byteCount(data)) { byteAt(data, it).toByte() }) },
        onFailed = { cont.resumeWithException(IllegalStateException(it.toString())) },
    )
}

@Composable
actual fun rememberFilePicker(types: List<String>, onPicked: (PickedFile) -> Unit): () -> Unit {
    val picked = rememberUpdatedState(onPicked)
    return remember(types) {
        {
            chooseFile(types.joinToString(",").toJsString()) { file ->
                val type = fileType(file).toString()
                picked.value(PickedFile(fileName(file).toString(), type.ifEmpty { null }, fileSize(file).toLong()) { bytesOf(file) })
            }
        }
    }
}

@Composable
internal actual fun rememberFileSaver(): suspend (name: String, type: String, content: ByteArray) -> Boolean = remember {
    { name, type, content ->
        val bytes = newBytes(content.size)
        content.forEachIndexed { i, b -> setByte(bytes, i, b.toInt() and 0xFF) }
        downloadBytes(bytes, name.toJsString(), type.toJsString())
        true
    }
}
