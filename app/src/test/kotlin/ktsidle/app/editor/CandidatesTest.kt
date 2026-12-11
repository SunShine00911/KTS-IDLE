package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Candidate merging (ticket v6-02): pure list work, no Swing and no session. */
class CandidatesTest {

    @Test
    fun `a prefix keeps its case-sensitive matches and nothing else`() {
        val merged = Candidates.merge(listOf("string", "String", "StringBuilder"), emptySet(), "S")

        assertEquals(listOf("String", "StringBuilder"), merged)
    }

    @Test
    fun `a prefix with no exact match retries ignoring case`() {
        assertEquals(listOf("Greeting"), Candidates.merge(listOf("Greeting"), emptySet(), "gr"))
    }

    @Test
    fun `keywords are merged and duplicates collapse`() {
        val merged = Candidates.merge(listOf("val", "value"), setOf("val", "var"), "va")

        assertEquals(listOf("val", "value", "var"), merged)
    }

    @Test
    fun `an empty prefix lists the whole table in case-insensitive order`() {
        val merged = Candidates.merge(listOf("beta", "Alpha", "gamma"), setOf("delta"), "")

        assertEquals(listOf("Alpha", "beta", "delta", "gamma"), merged)
    }

    @Test
    fun `the list stops at a hundred`() {
        val names = (1..150).map { "name$it" }

        val merged = Candidates.merge(names, emptySet(), "")

        assertEquals(Candidates.LIMIT, merged.size)
        assertEquals(100, merged.size)
    }

    @Test
    fun `an empty namespace and no prefix still offers the keywords`() {
        val merged = Candidates.merge(emptyList(), setOf("if", "in"), "")

        assertTrue(merged.containsAll(listOf("if", "in")))
    }
}
