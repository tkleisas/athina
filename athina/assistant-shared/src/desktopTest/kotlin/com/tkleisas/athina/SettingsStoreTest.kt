package com.tkleisas.athina

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsStoreTest {
    @Test
    fun roundTripsImportedModelAndTtsPathsWithSettings() {
        val file = File.createTempFile("athina-settings-", ".json")
        try {
            val store = SettingsStore(file)
            val state = UiState(
                activeProfileId = "on-device",
                ttsVoice = "M2",
                ttsSpeed = 1.25f,
                echoTranscript = false,
                systemPrompt = "Custom prompt",
                maxToolSteps = 12,
                contextTokens = 16384,
                historyWindowMessages = 32,
                locationContextEnabled = false,
                wakeWordEnabled = true,
                language = LanguageOption.GREEK,
                style = TranscriptStyle.CLEAN,
                modelPath = "/models/cohere/custom.gguf",
                ttsDir = "/models/tts/custom-folder",
            )
            store.save(state)

            val loaded = store.load()
            assertEquals("M2", loaded.ttsVoice)
            assertEquals(1.25f, loaded.ttsSpeed)
            assertEquals(false, loaded.echoTranscript)
            assertEquals("Custom prompt", loaded.systemPrompt)
            assertEquals(12, loaded.maxToolSteps)
            assertEquals(16384, loaded.contextTokens)
            assertEquals(32, loaded.historyWindowMessages)
            assertEquals(false, loaded.locationContextEnabled)
            assertEquals(true, loaded.wakeWordEnabled)
            assertEquals(LanguageOption.GREEK, loaded.language)
            assertEquals(TranscriptStyle.CLEAN, loaded.style)
            assertEquals("/models/cohere/custom.gguf", loaded.sttModelPath)
            assertEquals("/models/tts/custom-folder", loaded.ttsDir)
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingSettingsUseDefaultsAndLegacyPromptsAreMigrated() {
        val missing = File.createTempFile("athina-settings-missing-", ".json").apply { delete() }
        val default = SettingsStore(missing).load()
        assertEquals("F2", default.ttsVoice)
        assertNull(default.sttModelPath)
        assertNull(default.ttsDir)
        assertTrue(default.systemPrompt.contains("Use at most 2 web_search"))
        missing.delete()

        val legacyFile = File.createTempFile("athina-settings-legacy-", ".json")
        try {
            legacyFile.writeText(
                """{"systemPrompt":"You are Athina (Αθηνά), a concise voice assistant. Reply in the user's language (English or Greek) in 1-3 short spoken sentences, no markdown."}""",
            )
            val migrated = SettingsStore(legacyFile).load()
            assertEquals(UiState.DEFAULT_SYSTEM_PROMPT, migrated.systemPrompt)
        } finally {
            legacyFile.delete()
        }
    }
}
