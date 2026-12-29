package com.tkleisas.athina

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WakeWordTest {
    @Test
    fun matchesGreekPhraseWithAccentsPunctuationAndCase() {
        assertEquals("", WakeWordMatcher.match("Έλα Αθηνά")?.remainder)
        assertEquals("", WakeWordMatcher.match("έλα, αθηνά!")?.remainder)
        assertEquals("", WakeWordMatcher.match("ΕΛΑ ΑΘΗΝΑ.")?.remainder)
        assertEquals("", WakeWordMatcher.match("  Έλα   Αθήνα  ")?.remainder)
    }

    @Test
    fun extractsCommandSpokenAfterWakePhrase() {
        assertEquals("τι ώρα είναι", WakeWordMatcher.match("Έλα Αθηνά, τι ώρα είναι;")?.remainder)
        assertEquals("what time is it", WakeWordMatcher.match("Έλα Αθηνά what time is it?")?.remainder)
    }

    @Test
    fun acceptsMergedSttTranscriptionsOfGreekPhrase() {
        assertEquals("", WakeWordMatcher.match("Ελάθηνα")?.remainder)
        assertEquals("", WakeWordMatcher.match("ελαθήνα!")?.remainder)
        assertEquals("τι κάνεις", WakeWordMatcher.match("Ελάθηνα τι κάνεις;")?.remainder)
        assertEquals("", WakeWordMatcher.match("ElaAthina")?.remainder)
        assertEquals("", WakeWordMatcher.match("ella athena")?.remainder)
    }

    @Test
    fun acceptsLatinTranscriptionsOfGreekPhrase() {
        assertEquals("", WakeWordMatcher.match("Ela Athina")?.remainder)
        assertEquals("what time is it", WakeWordMatcher.match("Ella Athena, what time is it")?.remainder)
        assertEquals("", WakeWordMatcher.match("HELA ATHINA")?.remainder)
    }

    @Test
    fun rejectsPhraseNotAtStartOrPartialMatches() {
        assertNull(WakeWordMatcher.match("Αθηνά"))
        assertNull(WakeWordMatcher.match("Έλα"))
        assertNull(WakeWordMatcher.match("Θέλω να πάω στην Αθήνα αύριο"))
        assertNull(WakeWordMatcher.match("Λέω έλα Αθηνά αλλά δεν είναι στην αρχή"))
        assertNull(WakeWordMatcher.match(""))
        assertNull(WakeWordMatcher.match("   ..."))
    }

    @Test
    fun supportsCustomPhrase() {
        val match = WakeWordMatcher.match("Γεια σου Αθηνά τι κάνεις;", phrase = "Γεια σου Αθηνά")
        assertNotNull(match)
        assertEquals("τι κάνεις", match.remainder)
    }

    @Test
    fun normalizationStripsDiacriticsAndFinalSigma() {
        assertEquals("ωρα", WakeWordMatcher.normalizeToken("ώρα"))
        assertEquals("αθηνα", WakeWordMatcher.normalizeToken("Αθηνά"))
        assertEquals("αθηνασ", WakeWordMatcher.normalizeToken("Αθήνας"))
        assertEquals("ελα αθηνα", WakeWordMatcher.normalizeText("Έλα, Αθηνά!"))
    }
}
