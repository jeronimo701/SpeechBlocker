package ru.nanospora.speechblocker

import java.util.Random
import kotlin.math.*

/** Experimental source-filter voices; independent of the preserved robotic Babble engine. */
internal class MurmurVoice(private val rate: Int, seed: Long, index: Int) {
    private val random = Random(seed)
    private var noiseState = seed.toInt().let { if (it == 0) 1 else it }
    private val basePitch = if (index % 2 == 0) 95 + random.nextDouble() * 48 else 162 + random.nextDouble() * 65
    private val tract = .9 + random.nextDouble() * .22
    private val pulse = PULSES[index % PULSES.size]
    private val mouth = Array(3) { Biquad() }
    private val centers = doubleArrayOf(500.0, 1500.0, 2600.0)
    private val target = centers.copyOf()
    private val frication = Biquad().apply { band(2700.0 + random.nextDouble() * 900, .8, rate) }
    private val nasal = Biquad().apply { band(280.0 * tract, 1.5, rate) }
    private var phase = random.nextDouble()
    private var pitch = basePitch
    private var pitchStep = pitch / rate
    private var cycleGain = 1.0
    private var control = 0
    private var time = random.nextDouble() * 10
    private var drift = 0.0
    private var gain = 0.0
    private var brightness = 0.0
    private var low = 0.0
    private var dc = 0.0
    private var pause = (random.nextDouble() * rate * .8).toInt()
    private var phraseLength = 0
    private var syllableIndex = 0
    private var syllableLength = 1
    private var syllableLeft = 0
    private var consonant = 0
    private var stress = .7
    private var breathiness = .08
    private var question = false
    private var ending = false

    private fun nextSyllable() {
        if (syllableIndex >= phraseLength) {
            pause = (rate * (.22 + random.nextDouble() * 1.0)).toInt()
            phraseLength = 4 + random.nextInt(8)
            syllableIndex = 0
            question = random.nextInt(5) == 0
            breathiness = .045 + random.nextDouble() * .075
            return
        }
        syllableIndex++
        ending = syllableIndex == phraseLength
        syllableLength = (rate * (.105 + random.nextDouble() * .12) * (if (ending) 1.35 else 1.0)).toInt()
        syllableLeft = syllableLength
        // Unstressed central vowels are more frequent than fully articulated extremes.
        val vowel = VOWELS[if (random.nextDouble() < .38) 0 else 1 + random.nextInt(VOWELS.size - 1)]
        for (i in target.indices) target[i] = vowel[i] * tract * (.98 + random.nextDouble() * .04)
        consonant = random.nextInt(6) // vowel, nasal, liquid, fricative, plosive, breath
        stress = if (syllableIndex % 3 == 1) .85 + random.nextDouble() * .15 else .5 + random.nextDouble() * .25
    }

    private fun noise(): Double {
        noiseState = noiseState xor (noiseState shl 13)
        noiseState = noiseState xor (noiseState ushr 17)
        noiseState = noiseState xor (noiseState shl 5)
        return noiseState.toDouble() / 2147483648.0
    }

    fun sample(): Double {
        var voiceEnvelope = 0.0
        var noiseEnvelope = 0.0
        var nasalAmount = 0.0
        if (pause > 0) pause--
        else {
            if (syllableLeft <= 0) nextSyllable()
            if (pause == 0 && syllableLeft > 0) {
                val elapsed = syllableLength - syllableLeft
                val progress = elapsed.toDouble() / syllableLength
                val onset = elapsed.toDouble() / (rate * .035)
                val phraseAttack = if (syllableIndex == 1) (elapsed / (rate * .045)).coerceIn(0.0, 1.0) else 1.0
                val phraseRelease = if (ending) (syllableLeft / (rate * .09)).coerceIn(0.0, 1.0) else 1.0
                // Connected voicing across syllables, with soft stress instead of an on/off pulse.
                voiceEnvelope = (.68 + .32 * sin(PI * progress)) * stress * phraseAttack * phraseRelease
                val articulation = (1 - onset).coerceIn(0.0, 1.0)
                when (consonant) {
                    1 -> nasalAmount = articulation * .7
                    2 -> voiceEnvelope *= .75 + .25 * onset.coerceIn(0.0, 1.0)
                    3 -> { voiceEnvelope *= 1 - .94 * articulation; noiseEnvelope = articulation * .22 }
                    4 -> {
                        val closure = (elapsed / (rate * .014)).coerceIn(0.0, 1.0)
                        voiceEnvelope *= closure * closure
                        noiseEnvelope = (1 - abs(elapsed / (rate * .009) - 2.0)).coerceIn(0.0, 1.0) * .18
                    }
                    5 -> { voiceEnvelope *= 1 - .6 * articulation; noiseEnvelope = articulation * .12 }
                }
                syllableLeft--
            }
        }
        if (control++ % 240 == 0) {
            time += 240.0 / rate
            drift = drift * .96 + (random.nextDouble() - .5) * .002
            val phraseProgress = (syllableIndex - syllableLeft.toDouble() / syllableLength) / max(1, phraseLength)
            val contour = if (question && phraseProgress > .72) .9 + .65 * (phraseProgress - .72) else 1.08 - .19 * phraseProgress
            val flutter = .003 * sin(2 * PI * 4.7 * time) + .002 * sin(2 * PI * 7.1 * time)
            val targetPitch = basePitch * (contour + drift + flutter + (stress - .7) * .09)
            pitch += (targetPitch - pitch) * .18
            for (i in centers.indices) {
                centers[i] += (target[i] - centers[i]) * .15
                mouth[i].band(centers[i], centers[i] / BANDWIDTHS[i], rate)
            }
        }
        phase += pitchStep
        if (phase >= 1) {
            phase -= 1
            // Small independent perturbations per glottal cycle; never a fixed oscillator.
            pitchStep = pitch * (1 + noise() * .009) / rate
            cycleGain = 1 + noise() * .045
        }
        val position = phase * TABLE_SIZE
        val i = position.toInt().coerceIn(0, TABLE_SIZE - 1)
        val excitation = (pulse[i] + (pulse[(i + 1) % TABLE_SIZE] - pulse[i]) * (position - i)) * cycleGain
        val air = noise()
        val openGate = if (phase < .72) 1.0 else .2
        val voiced = excitation + air * breathiness * openGate
        val resonant = mouth[0].sample(voiced) * 1.1 + mouth[1].sample(voiced) * .65 + mouth[2].sample(voiced) * .25
        val nasalSound = nasal.sample(voiced)
        val sibilance = frication.sample(air)
        gain += (voiceEnvelope - gain) * .003
        brightness += .24 * ((resonant * (1 - .4 * nasalAmount) + nasalSound * nasalAmount + excitation * .08) * gain * 3.2 - brightness)
        low += .065 * (air - low)
        val output = brightness + sibilance * noiseEnvelope + low * breathiness * gain * .12
        dc += .003 * (output - dc)
        return output - dc
    }

    companion object {
        private const val TABLE_SIZE = 2048
        // Smooth asymmetric opening/closure flow derivatives; no recorded voice samples.
        private val PULSES = Array(4) { shape ->
            val opening = .39 + shape * .045
            val closing = .12 + shape * .02
            DoubleArray(TABLE_SIZE) { i ->
                val p = i.toDouble() / TABLE_SIZE
                when {
                    p < opening -> sin(PI * p / opening) * PI / (2 * opening)
                    p < opening + closing -> -sin(PI * (p - opening) / closing) * PI / (2 * closing)
                    else -> 0.0
                } * .09
            }
        }
        private val BANDWIDTHS = doubleArrayOf(115.0, 190.0, 270.0)
        private val VOWELS = arrayOf(
            doubleArrayOf(500.0, 1500.0, 2500.0), doubleArrayOf(730.0, 1200.0, 2500.0),
            doubleArrayOf(450.0, 1850.0, 2650.0), doubleArrayOf(310.0, 2150.0, 2900.0),
            doubleArrayOf(510.0, 950.0, 2450.0), doubleArrayOf(360.0, 800.0, 2300.0)
        )
    }
}

internal class MurmurSynth(rate: Int, seed: Long) {
    private val voices = Array(8) { MurmurVoice(rate, seed + it * 6971, it) }
    private val gains = DoubleArray(8)
    private val roomA = DoubleArray((rate * .031).toInt())
    private val roomB = DoubleArray((rate * .067).toInt())
    private val roomC = DoubleArray((rate * .109).toInt())
    private var a = 0; private var b = 0; private var c = 0
    private var roomLow = 0.0
    private var low = 0.0
    private var distance = 0.0
    var mode = BabbleMode.DISTANT
    fun sample(): Double {
        val count = if (mode == BabbleMode.DENSE) 8 else 4
        var mix = 0.0; var energy = 0.0
        for (i in voices.indices) {
            gains[i] += ((if (i < count) 1.0 else 0.0) - gains[i]) * .0003
            if (gains[i] > .00001) mix += voices[i].sample() * gains[i]
            energy += gains[i] * gains[i]
        }
        mix /= sqrt(max(1.0, energy))
        val reflections = roomA[a] * .42 + roomB[b] * .34 + roomC[c] * .24
        roomLow += .18 * (reflections - roomLow)
        roomA[a] = mix + roomLow * .12
        roomB[b] = mix + roomLow * .15
        roomC[c] = mix + roomLow * .1
        a = (a + 1) % roomA.size; b = (b + 1) % roomB.size; c = (c + 1) % roomC.size
        distance += ((if (mode == BabbleMode.DISTANT) 1.0 else 0.0) - distance) * .0003
        low += .19 * (mix - low)
        return (mix * (1 - .42 * distance) + low * .42 * distance + roomLow * (.13 + .22 * distance)) * .85
    }
}
