package ru.nanospora.speechblocker

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray

class ProfileTest {
    @Test fun profileRoundTripsWithAllSourcesAndEq() {
        for (p in Presets.all) assertEquals(p, Profile.parse(p.json()))
    }
    @Test fun invalidImportsAreRejectedBeforePlayback() {
        for (obj in listOf(
            Profile().json().put("master", 8),
            Profile().json().put("eq", JSONArray(listOf(0))),
            Profile().json().put("musicUri", "https://example.com/track.mp3"),
            Profile().json().put("levels", JSONArray(List(Source.entries.size) { -1 }))
        )) {
            assertTrue(runCatching { Profile.parse(obj) }.isFailure)
        }
    }
}
