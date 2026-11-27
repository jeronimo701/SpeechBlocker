package ru.nanospora.speechblocker

import java.util.Random
import kotlin.math.*

/** Source-filter speech texture: no dictionary, recorded samples, TTS, or network. */
internal class BabbleVoice(private val rate: Int, seed: Long, index: Int) {
    private val random = Random(seed)
    private val basePitch = if (index % 2 == 0) 102 + random.nextDouble() * 50 else 172 + random.nextDouble() * 70
    private val tract = .87 + random.nextDouble() * .27
    private val formants = Array(3) { Biquad() }
    private val centers = doubleArrayOf(550.0, 1500.0, 2600.0)
    private val target = centers.copyOf()
    private val consonant = Biquad().apply { band(3100.0, .75, rate) }
    private var phase = random.nextDouble()
    private var pitch = basePitch
    private var pitchTarget = basePitch
    private var pause = (random.nextDouble() * rate * 1.4).toInt()
    private var syllableLeft = 0
    private var syllableLength = 1
    private var syllablesLeft = 0
    private var control = 0
    private var gain = 0.0
    private var syllableGain = .7
    private var consonantGain = .1
    private var breath = .05
    private var noiseState = seed.toInt().let { if (it == 0) 1 else it }

    private fun nextSyllable() {
        if (syllablesLeft <= 0) {
            pause = (rate * (.18 + random.nextDouble() * .95)).toInt()
            syllablesLeft = 3 + random.nextInt(8)
            return
        }
        syllablesLeft--
        syllableLength = (rate * (.095 + random.nextDouble() * .16)).toInt()
        syllableLeft = syllableLength
        val vowel = VOWELS[random.nextInt(VOWELS.size)]
        for (i in target.indices) target[i] = vowel[i] * tract * (.96 + random.nextDouble() * .08)
        pitchTarget = basePitch * (.88 + random.nextDouble() * .25)
        syllableGain = .45 + random.nextDouble() * .5
        consonantGain = if (random.nextInt(4) == 0) .6 else .08 + random.nextDouble() * .14
        breath = .025 + random.nextDouble() * .045
    }

    fun sample(): Double {
        var envelope = 0.0
        var consonantEnvelope = 0.0
        if (pause > 0) pause--
        else {
            if (syllableLeft <= 0) nextSyllable()
            if (pause == 0 && syllableLeft > 0) {
                val elapsed = syllableLength - syllableLeft
                val attack = (elapsed.toDouble() / (rate * .016)).coerceIn(0.0, 1.0)
                val release = (syllableLeft.toDouble() / (rate * .035)).coerceIn(0.0, 1.0)
                envelope = attack * release * syllableGain
                consonantEnvelope = (1 - elapsed.toDouble() / (rate * .033)).coerceIn(0.0, 1.0)
                syllableLeft--
            }
        }
        // Smooth pitch and mouth transitions at 200 Hz, preserving resonator state.
        if (control++ % 240 == 0) {
            pitch += (pitchTarget - pitch) * .14
            for (i in centers.indices) {
                centers[i] += (target[i] - centers[i]) * .2
                formants[i].band(centers[i], centers[i] / BANDWIDTHS[i], rate)
            }
        }
        gain += (envelope - gain) * .012
        phase += pitch / rate
        if (phase >= 1) phase -= 1
        val position = phase * TABLE_SIZE
        val index = position.toInt()
        val excitation = TABLE[index] + (TABLE[(index + 1) % TABLE_SIZE] - TABLE[index]) * (position - index)
        // Independent xorshift per voice avoids synchronized RNG operations in the audio loop.
        noiseState = noiseState xor (noiseState shl 13)
        noiseState = noiseState xor (noiseState ushr 17)
        noiseState = noiseState xor (noiseState shl 5)
        val noise = noiseState.toDouble() / 2147483648.0
        val voiced = excitation + noise * breath
        val mouth = formants[0].sample(voiced) * 1.0 + formants[1].sample(voiced) * .65 + formants[2].sample(voiced) * .35
        return mouth * gain * 5 + consonant.sample(noise) * consonantEnvelope * consonantGain * .2
    }

    companion object {
        private const val TABLE_SIZE = 2048
        private val TABLE = DoubleArray(TABLE_SIZE) { i ->
            var value = 0.0
            for (h in 1..40) value += sin(2 * PI * h * i / TABLE_SIZE) / h.toDouble().pow(1.35)
            value * .38
        }
        private val BANDWIDTHS = doubleArrayOf(85.0, 120.0, 180.0)
        private val VOWELS = arrayOf(
            doubleArrayOf(760.0, 1250.0, 2600.0), doubleArrayOf(460.0, 1850.0, 2700.0),
            doubleArrayOf(300.0, 2250.0, 3000.0), doubleArrayOf(520.0, 900.0, 2500.0),
            doubleArrayOf(350.0, 750.0, 2300.0), doubleArrayOf(600.0, 1500.0, 2600.0)
        )
    }
}

internal class BabbleSynth(rate: Int, seed: Long) {
    private val voices = Array(12) { BabbleVoice(rate, seed + it * 3571, it) }
    private val levels = DoubleArray(12)
    private val room = DoubleArray((rate * .079).toInt())
    private var roomIndex = 0
    private var low = 0.0
    private var distance = 0.0
    var mode = BabbleMode.DENSE
    fun sample(): Double {
        val count = if (mode == BabbleMode.DENSE) 12 else 6
        var mix = 0.0
        var energy = 0.0
        for (i in voices.indices) {
            levels[i] += ((if (i < count) 1.0 else 0.0) - levels[i]) * .0003
            if (levels[i] > .00001) mix += voices[i].sample() * levels[i]
            energy += levels[i] * levels[i]
        }
        mix /= sqrt(max(1.0, energy))
        distance += ((if (mode == BabbleMode.DISTANT) 1.0 else 0.0) - distance) * .0003
        val reflected = room[roomIndex]
        room[roomIndex] = mix + reflected * .22
        roomIndex = (roomIndex + 1) % room.size
        low += .16 * (mix - low)
        return (mix * (1 - .48 * distance) + low * .48 * distance + reflected * (.12 + .16 * distance)) * .8
    }
}
