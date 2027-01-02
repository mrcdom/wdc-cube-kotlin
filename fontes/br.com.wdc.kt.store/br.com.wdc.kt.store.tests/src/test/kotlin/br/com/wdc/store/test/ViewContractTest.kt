package br.com.wdc.store.test

import br.com.wdc.framework.codegen.GenerateViewContract
import br.com.wdc.framework.codegen.ScopeChecks
import br.com.wdc.store.scripts.codegen.StoreCodegen
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The remote views' contract (`GenerateViewContract`, as `StoreCodegen` configures it) is what the presentation's scopes
 * are now, what the scopes send is what the contract says, and what they carry is equal by value.
 */
class ViewContractTest {

    private val config = StoreCodegen.viewContract()

    @Test
    fun theCommittedContract_isWhatTheScopesAre() {
        GenerateViewContract.render(config).assertFresh()
    }

    @Test
    fun everyStructureAScopeCarries_isEqualByValue() {
        // a field compares a new value with the one it holds: a list of equal items loaded again is no change
        ScopeChecks.assertStructsEqualByValue(GenerateViewContract.model(config))
    }

    @Test
    fun everyStructureAScopeCarries_writesWhatTheContractSays() {
        val model = GenerateViewContract.model(config)
        assertTrue(model.structs.size >= 5, "the scopes carry structures: ${model.structs.keys}")
        ScopeChecks.assertStructsWriteTheContract(model)
    }
}
