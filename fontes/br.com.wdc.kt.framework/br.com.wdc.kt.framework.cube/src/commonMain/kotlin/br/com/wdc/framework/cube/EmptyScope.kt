package br.com.wdc.framework.cube

/**
 * The scope of a presenter that shows nothing of its own — a guard, which only decides where a navigation goes on.
 * Every presenter has a scope ([CubePresenter.scope]); this one has no fields, and no view draws it.
 */
class EmptyScope : Scope()
