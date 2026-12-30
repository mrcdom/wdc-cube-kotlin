package br.com.wdc.framework.cube.frame

/** The test's record of the frame's clicks, each named by the root presenter that took it. */
internal class ClickLog {
    val received = mutableListOf<String>()
}
