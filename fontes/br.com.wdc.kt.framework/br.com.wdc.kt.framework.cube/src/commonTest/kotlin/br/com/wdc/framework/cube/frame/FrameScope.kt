package br.com.wdc.framework.cube.frame

import br.com.wdc.framework.cube.Scope

/** The page frame: a scope the application keeps, so it outlives each root presenter shown on it. */
class FrameScope : Scope() {
    val onClick = event(CLICK)

    companion object {
        /** The code of the frame's click event. */
        const val CLICK = 1
    }
}
