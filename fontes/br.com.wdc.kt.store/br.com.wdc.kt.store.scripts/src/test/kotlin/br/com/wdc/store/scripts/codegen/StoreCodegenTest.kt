package br.com.wdc.store.scripts.codegen

import br.com.wdc.framework.codegen.GenerateDesignTokens
import br.com.wdc.framework.codegen.GenerateMessages
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Store's generated texts and design tokens are what their sources say: run `./gradlew
 * :store-scripts:generateMessages` (or `generateDesignTokens`) and commit what changes if not. The view contract, the
 * jOOQ classes and the API document are checked in `:store-tests`, which has the Store's services.
 */
class StoreCodegenTest {

    @Test
    fun everyLanguage_hasTheSameKeys_andPlaceholders() {
        assertEquals(emptyList(), GenerateMessages.check(GenerateMessages.read(StoreCodegen.messages())))
    }

    @Test
    fun theGeneratedTexts_matchTheCatalogs() {
        GenerateMessages.render(StoreCodegen.messages()).assertFresh()
    }

    @Test
    fun theGeneratedTokens_matchTokensJson() {
        GenerateDesignTokens.render(StoreCodegen.tokens()).assertFresh()
    }
}
