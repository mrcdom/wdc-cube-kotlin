package br.com.wdc.framework.cube

/**
 * A file of the client's that could not be read ([CubeApplication.clientFile]), and why: the failure a [Delivery]
 * that reads it gets, which the presenter shows as its error.
 */
class ClientFileException(val reason: Reason, message: String) : Exception(message) {

    enum class Reason {
        /** The file is larger than the read allows. */
        TOO_LARGE,

        /** The client could not read it. */
        UNREADABLE,

        /**
         * The client no longer holds it, or its connection ended, or stopped sending, before the file came: the page
         * went away, or the file was read already.
         */
        GONE,

        /** This host takes no files from its clients. */
        UNSUPPORTED,
    }
}
