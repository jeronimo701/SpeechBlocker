package ru.nanospora.speechblocker

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray

class ProfileTest {
    @Test fun headphonesOnlyCutSpectrumAndNeverChangeVolumesOrMix() {
        val profile = Presets.all[3].copy(master = .17f, musicVolume = .6f)
        for (type in HeadphoneType.entries) for (anc in listOf(false, true)) {
            val h = Headphones(type, anc)
            val result = h.apply(profile)
            assertEquals(profile.master, result.master)
            assertEquals(profile.musicVolume, result.musicVolume)
            assertEquals(profile.levels, result.levels)
            result.eq.forEachIndexed { i, v -> assertTrue(v <= profile.eq[i] && v in -12f..12f) }
            assertEquals(h, Headphones.parse(h.json()))
        }
        assertTrue(Headphones(anc = true).apply(profile).eq[0] < Headphones(anc = false).apply(profile).eq[0])
    }
    @Test fun legacyProfileFieldsAreOptionalAndNamesMigrateWithoutChangingSound() {
        val old = Presets.all[1].json().put("name", "Мужские голоса")
        old.remove("babbleMode"); old.remove("walking")
        val migrated = Presets.migrateName(Profile.parse(old))
        assertEquals(Presets.all[1], migrated)
        assertEquals(Headphones(), Headphones.parse(null))
    }
    @Test fun newPresetsHaveConservativeStreetDefaultsAndDistinctTransportSpectra() {
        val street = Presets.all.single { it.walking }
        assertTrue(street.levels.all { it == 0f })
        assertEquals(0f, street.musicVolume)
        val metro = Presets.all.single { it.name.startsWith("Метро") }
        val bus = Presets.all.single { it.name.startsWith("Автобус") }
        assertTrue(metro.eq[0] < 0 && bus.eq[0] < 0)
        assertNotEquals(metro.eq, bus.eq)
        assertEquals(13, Presets.all.size)
    }
    @Test fun previousTwelveSourceMixesImportWithNewVoiceMuted() {
        val original = Presets.all[3].copy(murmurMode = BabbleMode.DISTANT)
        val json = original.json()
        json.getJSONArray("levels").remove(12)
        json.remove("murmurMode")
        val decoded = Profile.parse(json)
        assertEquals(original, decoded)
        assertEquals(0f, decoded.levels[Source.MURMUR.ordinal])
        assertTrue(runCatching { Profile.parse(original.json().put("murmurMode", "unknown")) }.isFailure)
    }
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
