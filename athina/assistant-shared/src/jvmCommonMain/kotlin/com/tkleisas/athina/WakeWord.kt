package com.tkleisas.athina

import java.text.Normalizer
import java.util.Locale

/** Result of recognizing the wake phrase; [remainder] is any command spoken in the same breath. */
data class WakeWordMatch(val remainder: String)

/**
 * Matches the spoken wake phrase at the start of a transcript, tolerating accents,
 * punctuation, case and common Latin-script transcriptions of the Greek phrase.
 */
object WakeWordMatcher {
    const val DEFAULT_PHRASE = "Έλα Αθηνά"

    private val WORD_REGEX = Regex("[\\p{L}\\p{N}']+")

    // Normalized alias sequences for the default Greek phrase ("Έλα Αθηνά").
    // Includes merged one-token renderings because STT often hears the phrase without a word gap.
    private val DEFAULT_VARIANTS: List<List<String>> = listOf(
        listOf("ελα", "αθηνα"),
        listOf("ελα", "αθηνασ"),
        listOf("ελαθηνα"),
        listOf("ελαθηνασ"),
        listOf("ελααθηνα"),
        listOf("ela", "athina"),
        listOf("ella", "athina"),
        listOf("hela", "athina"),
        listOf("ela", "athena"),
        listOf("ella", "athena"),
        listOf("elaathina"),
        listOf("ellaathina"),
        listOf("elaathena"),
        listOf("ellaathena"),
    )

    fun match(transcript: String, phrase: String = DEFAULT_PHRASE): WakeWordMatch? {
        val words = WORD_REGEX.findAll(transcript).map { it.value }.toList()
        if (words.isEmpty()) return null
        val normalized = words.map { normalizeToken(it) }
        val variants = variantsFor(phrase)
        for (variant in variants) {
            if (normalized.size < variant.size) continue
            var matches = true
            for (i in variant.indices) {
                if (normalized[i] != variant[i]) {
                    matches = false
                    break
                }
            }
            if (matches) {
                val remainder = words.drop(variant.size).joinToString(" ").trim()
                return WakeWordMatch(remainder)
            }
        }
        return null
    }

    internal fun normalizeToken(token: String): String {
        val decomposed = Normalizer.normalize(token, Normalizer.Form.NFD)
        val stripped = buildString(decomposed.length) {
            for (ch in decomposed) {
                if (!isCombiningMark(ch)) append(ch)
            }
        }
        return stripped.lowercase(Locale.ROOT).replace('ς', 'σ').replace("’", "").replace("'", "")
    }

    internal fun normalizeText(text: String): String =
        WORD_REGEX.findAll(text).joinToString(" ") { normalizeToken(it.value) }

    private fun isCombiningMark(ch: Char): Boolean = when (Character.getType(ch)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
        -> true
        else -> false
    }

    private fun variantsFor(phrase: String): List<List<String>> {
        val words = WORD_REGEX.findAll(phrase).map { normalizeToken(it.value) }.toList()
        if (words.isEmpty()) return emptyList()
        val normalizedPhrase = words.joinToString(" ")
        val defaults = if (
            normalizedPhrase == "ελα αθηνα" ||
            normalizedPhrase == "ελα αθηνας" ||
            normalizedPhrase == "ελαθηνα" ||
            normalizedPhrase == "ελαθηνας"
        ) {
            DEFAULT_VARIANTS
        } else {
            emptyList()
        }
        return (listOf(words) + defaults).distinct()
    }
}
