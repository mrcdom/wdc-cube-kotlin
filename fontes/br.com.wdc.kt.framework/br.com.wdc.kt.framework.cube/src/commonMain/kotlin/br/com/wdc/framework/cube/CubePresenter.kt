package br.com.wdc.framework.cube

interface CubePresenter : PresenterBase {

    /** The scope this presenter shows: every presenter has one, an [EmptyScope] when it shows nothing. */
    override fun scope(): Scope

    suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean

    fun publishParameters(intent: CubeIntent) {}

    override fun release()
}
