package com.tkleisas.athina

import com.tkleisas.athina.speech.core.DeviceLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocationContextTest {
    private val athens = DeviceLocation(
        latitude = 37.98381,
        longitude = 23.72754,
        accuracyMeters = 35f,
        place = "Athens, Attica, Greece",
        provider = "network",
    )

    @Test
    fun appendsLocationOnlyWhenEnabledAndAvailable() {
        val base = "You are Athina."
        val withLocation = appendDeviceContext(base, athens, enabled = true)
        assertTrue(withLocation.startsWith(base), withLocation)
        assertTrue(withLocation.contains("Athens, Attica, Greece"), withLocation)
        assertTrue(withLocation.contains("37.9838, 23.7275"), withLocation)
        assertTrue(withLocation.contains("±35 m"), withLocation)
        assertEquals(base, appendDeviceContext(base, athens, enabled = false))
        assertEquals(base, appendDeviceContext(base, null, enabled = true))
    }

    @Test
    fun parsesManualLocationSpec() {
        val parsed = parseLocationSpec("37.9838, 23.7275, Athens, Greece")
        assertTrue(parsed != null)
        assertEquals(37.9838, parsed!!.latitude)
        assertEquals(23.7275, parsed.longitude)
        assertEquals("Athens, Greece", parsed.place)
        assertEquals("manual", parsed.provider)

        val coordsOnly = parseLocationSpec("38.0, -23.5")
        assertEquals(-23.5, coordsOnly!!.longitude)
        assertNull(coordsOnly.place)

        assertNull(parseLocationSpec(null))
        assertNull(parseLocationSpec(""))
        assertNull(parseLocationSpec("Athens"))
        assertNull(parseLocationSpec("91, 23"))
        assertNull(parseLocationSpec("abc, 23"))
    }

    @Test
    fun describeDeviceLocationShowsPlaceCoordinatesAndAccuracy() {
        val label = describeDeviceLocation(athens)
        assertTrue(label.contains("Athens, Attica, Greece"), label)
        assertTrue(label.contains("37.9838, 23.7275"), label)
        assertTrue(label.contains("±35 m"), label)
    }

    @Test
    fun toolIntentHeuristicRoutesEnglishAndGreekLocationQueries() {
        assertTrue(AppController.likelyNeedsTools("Where am I?"))
        assertTrue(AppController.likelyNeedsTools("what's my location"))
        assertTrue(AppController.likelyNeedsTools("Any pharmacy near me?"))
        assertTrue(AppController.likelyNeedsTools("search the web for the latest news"))
        assertTrue(AppController.likelyNeedsTools("What is the current price of eggs?"))
        assertTrue(AppController.likelyNeedsTools("Πού είμαι;"))
        assertTrue(AppController.likelyNeedsTools("ποια είναι η τοποθεσία μου"))
        assertTrue(AppController.likelyNeedsTools("κοντινό φαρμακείο"))
        assertTrue(AppController.likelyNeedsTools("ψάξε στο διαδίκτυο τα τελευταία νέα"))
        assertTrue(AppController.likelyNeedsTools("Ποια είναι η τιμή του πετρελαίου σήμερα;"))
        assertTrue(AppController.likelyNeedsTools("Τι καιρό κάνει στην Αθήνα;"))
        assertTrue(AppController.likelyNeedsTools("Open https://example.com and tell me what it says"))
        assertTrue(AppController.likelyNeedsTools("διάβασε το άρθρο στο example.org"))
        assertFalse(AppController.likelyNeedsTools("Say hi"))
        assertFalse(AppController.likelyNeedsTools("Tell me a joke"))
    }
}
