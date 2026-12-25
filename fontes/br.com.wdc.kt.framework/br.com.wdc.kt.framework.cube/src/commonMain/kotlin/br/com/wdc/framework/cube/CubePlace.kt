package br.com.wdc.framework.cube

interface CubePlace {

    val id: Int

    val name: String

    fun <A : CubeApplication> presenterFactory(): (A) -> CubePresenter
}
