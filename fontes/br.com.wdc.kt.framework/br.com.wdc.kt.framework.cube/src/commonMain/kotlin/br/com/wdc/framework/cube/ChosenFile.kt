package br.com.wdc.framework.cube

/**
 * A file the user chose in a view, as the view tells it in an event ([FormParam.files]): the id the client gave it,
 * its name, its size in bytes and its media type (`""` when the client knows none). The content stays with the client
 * until a presenter reads it, in a [Delivery] it starts with [CubeApplication.clientFile]. Name, size and type are the
 * client's word: a presenter may refuse a file by them before reading it, and the read checks the size again.
 */
data class ChosenFile(val id: String, val name: String, val size: Long, val type: String) {

    init {
        require(size >= 0) { "size $size" }
    }

    /** Whether the type is [pattern]: a media type (`image/png`), or a family of them when it ends in a star (`"image/" + "*"`). */
    fun isOfType(pattern: String): Boolean =
        if (pattern.endsWith("/*")) type.startsWith(pattern.dropLast(1)) else type == pattern
}
