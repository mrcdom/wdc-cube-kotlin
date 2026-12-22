package br.com.wdc.framework.cube.remote

/**
 * The host already has its most sessions alive ([RemoteApplicationRegistry.maxSessions]) and makes no more: the request
 * for an id answers `503 {"error":"capacity_exceeded"}`, and a socket that would make one closes with
 * [RemoteProtocol.CLOSE_CAPACITY_EXCEEDED]. The client tries again later, as after any drop.
 */
class CapacityExceededException(val maxSessions: Int) :
    IllegalStateException("Server at capacity: maximum $maxSessions sessions reached")
