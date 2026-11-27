package ru.nanospora.speechblocker

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

class MurmurTest {
    @Test fun newSourceProducesDistinctFinitePreviewsInBothModes() {
        val directory = File("../dist/audio-preview").apply { mkdirs() }
        val results = mutableListOf<FloatArray>()
        for (mode in BabbleMode.entries) {
            val dsp = NoiseDsp(seed = 20261127)
            val p = Profile(levels = Source.entries.map { if (it == Source.MURMUR) 1f else 0f },
                master = .8f, eq = List(8) { 0f }, murmurMode = mode)
            val samples = FloatArray(48000 * 12)
            val block = FloatArray(1024)
            for (offset in samples.indices step block.size) {
                dsp.render(block, p, true)
                block.copyInto(samples, offset, 0, min(block.size, samples.size - offset))
            }
            assertTrue(samples.all { it.isFinite() && abs(it) <= .42f })
            val rms = sqrt(samples.sumOf { it.toDouble().pow(2) } / samples.size)
            assertTrue("Murmur must be audible; RMS=$rms", rms > .002)
            assertFalse(samples.sliceArray(48000..95999).contentEquals(samples.sliceArray(96000..143999)))
            val b = ByteBuffer.allocate(44 + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()); b.putInt(36 + samples.size * 2); b.put("WAVEfmt ".toByteArray())
            b.putInt(16); b.putShort(1); b.putShort(1); b.putInt(48000); b.putInt(96000); b.putShort(2); b.putShort(16)
            b.put("data".toByteArray()); b.putInt(samples.size * 2)
            samples.forEach { b.putShort((it * 32767).roundToInt().toShort()) }
            File(directory, "murmur-${mode.name.lowercase()}-1.2.0.wav").writeBytes(b.array())
            results.add(samples)
        }
        assertFalse(results[0].contentEquals(results[1]))
        val robot = File(directory, "babble-dense-1.1.0.wav")
        if (robot.exists()) assertFalse(robot.readBytes().contentEquals(File(directory, "murmur-dense-1.2.0.wav").readBytes()))
    }
    @Test fun switchingModesAndMixingBothVoiceSourcesRetainsHeadroomAndFade() {
        val dsp = NoiseDsp()
        val buffer = FloatArray(1024)
        var profile = Profile(levels = Source.entries.map { if (it == Source.MURMUR || it == Source.BABBLE) 1f else 0f },
            master = 1f, eq = List(8) { 12f })
        repeat(250) { index ->
            profile = profile.copy(murmurMode = if (index % 40 < 20) BabbleMode.DENSE else BabbleMode.DISTANT,
                babbleMode = if (index % 30 < 15) BabbleMode.DENSE else BabbleMode.DISTANT)
            dsp.render(buffer, profile, true)
            assertTrue(buffer.all { it.isFinite() && abs(it) <= .420001f && abs(it) + .42f < 1f })
        }
        repeat(60) { dsp.render(buffer, profile, false) }
        assertTrue(buffer.all { abs(it) < .00001f })
    }
}
