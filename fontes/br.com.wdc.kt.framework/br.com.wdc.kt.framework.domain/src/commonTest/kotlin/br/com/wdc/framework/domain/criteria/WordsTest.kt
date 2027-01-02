package br.com.wdc.framework.domain.criteria

import br.com.wdc.framework.domain.SampleCriteria
import br.com.wdc.framework.domain.exception.InvalidRequestException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rule of folded text and of words, on every platform. */
class WordsTest {

    @Test
    fun fold_removesTheAccentsAndTheCase() {
        assertEquals("farmacia sao", Words.fold("Farmácia São"))
        assertEquals("strasse", Words.fold("Straße"))
        assertEquals("aeoa aeoa", Words.fold("ÆØÅ æøå"))
        assertEquals("lodz thor", Words.fold("Łódź Þór"))
        assertNull(Words.fold(null))
    }

    @Test
    fun split_givesTheFoldedWords() {
        assertEquals(listOf("farmacia", "sao", "jose", "12a"), Words.split("Farmácia São-José 12A"))
        assertEquals(listOf("s", "a"), Words.split("s.a."))
        assertTrue(Words.split(" .. ").isEmpty())
        assertTrue(Words.split(null).isEmpty())
    }

    @Test
    fun matches_eachWordStartsSomeWord() {
        assertTrue(Words.matches("Farmácia São José", Words.split("farm sao")))
        assertTrue(Words.matches("Farmácia São José", Words.split("JOSE farm")))
        assertFalse(Words.matches("Farmácia São José", Words.split("arm")))
        assertFalse(Words.matches("Farmácia São José", emptyList()))
        assertNull(Words.matchesText(null, "x"))
        assertEquals(true, Words.matchesText("São Paulo", "sao p"))
    }

    @Test
    fun aWordOfMaxWordCharacters_isNoWordForTheSearch() {
        val long = "a".repeat(Words.MAX_WORD)
        val justUnder = "b".repeat(Words.MAX_WORD - 1)
        // counted in code points: 300 letters of Deseret are 600 UTF-16 units
        val supplementary = "𐐨".repeat(300)
        assertEquals(listOf("hash", justUnder, supplementary), Words.split("Hash $long $justUnder $supplementary"))
        assertEquals(false, Words.matchesText("Hash $long", "aaa"))
        assertEquals(false, Words.matchesText("Hash $long", long))
        assertEquals(true, Words.matchesText("Hash $long", "$long hash"))
        assertTrue(Words.hasWord(long))
        assertFalse(Words.hasWord(" .. "))
        // a request with only long words is a request, and matches nothing
        assertTrue(SampleCriteria().name.matchingWords(long).name.isSet())
    }

    @Test
    fun foldedRequests_areTextRequests() {
        val c = SampleCriteria()
        c.name.containingFolded("50%")
        c.name.startingWithFolded("São")
        c.name.matchingWords("farm sao")
        assertEquals(listOf(Operator.FLIKE, Operator.FLIKE, Operator.WORDS), c.name.predicates.map { it.operator })
        assertEquals(listOf<String?>("%50\\%%", "São%", "farm sao"), c.name.predicates.map { it.value })
        // no word, no request
        assertFalse(SampleCriteria().name.matchingWords("--").name.isSet())
        assertFalse(SampleCriteria().name.flike("").name.isSet())
    }

    @Test
    fun restore_refusesAFoldedRequestOutOfText_andWordsWithoutAWord() {
        val c = SampleCriteria()
        assertFailsWith<InvalidRequestException> { c.id.restore(Operator.FLIKE, listOf(1L)) }
        assertFailsWith<InvalidRequestException> { c.id.restore(Operator.WORDS, listOf(1L)) }
        assertFailsWith<InvalidRequestException> { c.name.restore(Operator.WORDS, listOf("..")) }
        assertFailsWith<InvalidRequestException> { c.name.restore(Operator.FLIKE, listOf(null)) }
        c.name.restore(Operator.WORDS, listOf("sao"))
        assertTrue(c.name.isSet())
    }
}
