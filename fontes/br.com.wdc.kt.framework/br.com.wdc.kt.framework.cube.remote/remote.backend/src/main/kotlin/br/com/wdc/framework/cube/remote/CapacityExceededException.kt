package br.com.wdc.framework.cube.remote

/**
 * The host already has its most sessions alive ([RemoteApplicationRegistry.maxSessions]), or the client's address its
 * share of them ([RemoteApplicationRegistry.sessionsPerAddress], [perAddress]), and makes no more: the request for an
 * id answers `503 {"error":"capacity_exceeded"}` when the host is full, and a socket that would make one closes with
 * [RemoteProtocol.CLOSE_CAPACITY_EXCEEDED]. The client tries again later, as after any drop. [address] is the client
 * address that reached its share, `null` when the host itself is full.
 */
class CapacityExceededException private constructor(
    val maxSessions: Int,
    val address: String?,
    message: String,
) : IllegalStateException(message) {

    /** The host is full: it has [maxSessions] sessions alive. */
    constructor(maxSessions: Int) : this(maxSessions, null, "Server at capacity: maximum $maxSessions sessions reached")

    companion object {
        /** The client [address] has reached its share, [maxSessions] live sessions; the host may still have room. */
        fun perAddress(address: String, maxSessions: Int): CapacityExceededException =
            CapacityExceededException(
                maxSessions, address, "Address $address has reached its $maxSessions live sessions",
            )
    }
}
