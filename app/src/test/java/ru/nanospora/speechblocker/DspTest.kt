package ru.nanospora.speechblocker

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class DspTest {
    @Test fun equalizerHasSpecifiedCenterGain() {
        for (hz in frequencies) for (db in listOf(-12.0, 0.0, 12.0)) {
            val filter = Biquad().apply { peak(hz.toDouble(), db, 48000) }
            assertEquals(db, 20 * log10(filter.magnitude(hz.toDouble(), 48000)), .001)
        }
    }
    @Test fun everySourceIsFiniteAudibleAndPeakLimited() {
        for (source in Source.entries) {
            val profile = Profile(levels = Source.entries.map { if (it == source) 1f else 0f }, master = 1f, eq = List(8) { 12f })
            val dsp = NoiseDsp()
            val buffer = FloatArray(1024)
            var energy = 0.0
            repeat(150) {
                dsp.render(buffer, profile, true)
                buffer.forEach { v -> assertTrue("$source $v", v.isFinite() && abs(v) <= .420001f); energy += v*v }
            }
            assertTrue("$source must emit audio", energy > .01)
        }
    }
    @Test fun mixedSourcesReserveHeadroomForMusicAndFadeToSilence() {
        val dsp = NoiseDsp()
        val profile = Profile(levels = List(Source.entries.size) { 1f }, eq = List(8) { 12f }, master = 1f)
        val buffer = FloatArray(1024)
        repeat(80) { dsp.render(buffer, profile, true); buffer.forEach { assertTrue(abs(it) + .42f < 1f) } }
        repeat(60) { dsp.render(buffer, profile, false) }
        assertTrue(buffer.all { abs(it) < .00001f })
    }
    @Test fun presetsHaveDifferentSpectraAndSameMasterLevel() {
        assertEquals(Presets.all.size, Presets.all.map { it.eq }.distinct().size)
        assertEquals(1, Presets.all.map { it.master }.distinct().size)
    }
    @Test fun pinkAndBrownHaveMoreLowFrequencyEnergyThanWhite() {
        fun ratio(source: Source): Double {
            val dsp = NoiseDsp()
            val p = Profile(levels = Source.entries.map { if (it == source) 1f else 0f }, eq = List(8) { 0f }, master = .5f)
            val low = Biquad().apply { band(250.0, 1.0, 48000) }
            val high = Biquad().apply { band(4000.0, 1.0, 48000) }
            val buffer = FloatArray(1024)
            var l = 0.0; var h = 0.0
            repeat(100) { block ->
                dsp.render(buffer, p, true)
                for (v in buffer) {
                    val lv = low.sample(v.toDouble()); val hv = high.sample(v.toDouble())
                    if (block > 20) { l += lv*lv; h += hv*hv }
                }
            }
            return l/h
        }
        val white = ratio(Source.WHITE); val pink = ratio(Source.PINK); val brown = ratio(Source.BROWN)
        assertTrue("white=$white pink=$pink brown=$brown", pink > white * 5 && brown > pink * 2)
    }
}
