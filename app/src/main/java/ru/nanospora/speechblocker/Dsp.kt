package ru.nanospora.speechblocker

import kotlin.math.*
import java.util.Random

/** Transposed direct form II. Coefficients may change without resetting delay state. */
class Biquad {
    var b0 = 1.0; private set
    var b1 = 0.0; private set
    var b2 = 0.0; private set
    var a1 = 0.0; private set
    var a2 = 0.0; private set
    private var z1 = 0.0
    private var z2 = 0.0
    private fun coefficients(n0: Double, n1: Double, n2: Double, d0: Double, d1: Double, d2: Double) {
        b0 = n0 / d0; b1 = n1 / d0; b2 = n2 / d0; a1 = d1 / d0; a2 = d2 / d0
    }
    fun peak(hz: Double, db: Double, rate: Int, q: Double = .85) {
        val a = 10.0.pow(db / 40); val w = 2 * PI * hz / rate
        val alpha = sin(w) / (2 * q)
        coefficients(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
    }
    fun band(hz: Double, q: Double, rate: Int) {
        val w = 2 * PI * hz / rate; val alpha = sin(w) / (2 * q)
        coefficients(alpha, 0.0, -alpha, 1 + alpha, -2 * cos(w), 1 - alpha)
    }
    fun sample(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y
        return y
    }
    fun magnitude(hz: Double, rate: Int): Double {
        val w = 2 * PI * hz / rate
        return hypot(b0 + b1 * cos(w) + b2 * cos(2*w), -b1 * sin(w) - b2 * sin(2*w)) /
            hypot(1 + a1 * cos(w) + a2 * cos(2*w), -a1 * sin(w) - a2 * sin(2*w))
    }
}

private class Pink {
    private var b0 = 0.0; private var b1 = 0.0; private var b2 = 0.0
    private var b3 = 0.0; private var b4 = 0.0; private var b5 = 0.0; private var b6 = 0.0
    fun sample(w: Double): Double {
        b0 = .99886 * b0 + w * .0555179; b1 = .99332 * b1 + w * .0750759
        b2 = .969 * b2 + w * .153852; b3 = .8665 * b3 + w * .3104856
        b4 = .55 * b4 + w * .5329522; b5 = -.7616 * b5 - w * .016898
        val out = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * .5362) * .11
        b6 = w * .115926
        return out
    }
}

/** Procedural textures: babble is modulated formant noise, never intelligible speech. */
private class Texture(private val type: Source, private val rate: Int, seed: Long) {
    private val random = Random(seed)
    private val pink = Pink()
    private var brown = 0.0
    private var slow = 0.0
    private var phase = random.nextDouble() * 2 * PI
    private var frame = 0L
    private var envelope = .7
    private var drop = 0.0
    private val speechLow = Biquad().apply { band(650.0, .65, rate) }
    private val speechHigh = Biquad().apply { band(2100.0, .8, rate) }
    private val voices = Array(8) { i ->
        arrayOf(Biquad().apply { band(330.0 + i * 95, 2.0, rate) }, Biquad().apply { band(1100.0 + i * 230, 2.5, rate) })
    }
    private val voiceGains = DoubleArray(8)
    fun sample(): Double {
        val white = random.nextDouble() * 2 - 1
        frame++
        if (frame % 128 == 0L) {
            val t = frame.toDouble() / rate
            envelope = .6 + .25 * sin(t * .73) + .12 * sin(t * 1.91)
            for (i in voices.indices) voiceGains[i] = .15 + .85 * (.5 + .5 * sin(t * (2.3 + .33 * i) + i * 1.7)).pow(2)
        }
        return when (type) {
            Source.WHITE -> white * .45
            Source.PINK -> pink.sample(white) * 1.5
            Source.BROWN -> { brown = .997 * brown + .035 * white; brown * 2.3 }
            Source.SPEECH -> (speechLow.sample(white) * .55 + speechHigh.sample(white) * .7) * 1.9
            Source.GREY -> { slow += .015 * (white - slow); (white * .18 + slow * 3 + speechHigh.sample(white) * .35) * 1.5 }
            Source.BABBLE, Source.CAFE -> {
                var sum = 0.0
                for (i in voices.indices) {
                    val w = random.nextDouble() * 2 - 1
                    sum += (voices[i][0].sample(w) + voices[i][1].sample(w)) * voiceGains[i]
                }
                if (type == Source.CAFE) {
                    if (random.nextDouble() < .000015) drop = .4
                    drop *= .9993
                    phase = (phase + 2 * PI * 2200 / rate) % (2 * PI)
                    sum = sum * .7 + drop * sin(phase) + pink.sample(white) * .3
                }
                sum * .75
            }
            Source.ORGANIC -> pink.sample(white) * envelope * 2
            Source.FAN -> {
                slow += .04 * (white - slow)
                phase = (phase + 2 * PI * 95 / rate) % (2 * PI)
                slow * 2.5 + sin(phase) * .045 + pink.sample(white) * .3
            }
            Source.RAIN -> {
                if (random.nextDouble() < .0008) drop = random.nextDouble() * .35
                drop *= .993
                phase = (phase + 2 * PI * 1700 / rate) % (2 * PI)
                white * .17 + pink.sample(white) * .85 + sin(phase) * drop
            }
            Source.WATERFALL -> { slow += .05 * (white - slow); pink.sample(white) * .8 + slow * 2 + white * .15 }
            Source.WIND -> { slow += .008 * (white - slow); slow * 5 * envelope }
        }
    }
}

class NoiseDsp(val rate: Int = 48000, seed: Long = 314159) {
    private val textures = Source.entries.map { Texture(it, rate, seed + it.ordinal * 7919) }
    private val filters = Array(8) { Biquad() }
    private val gains = DoubleArray(Source.entries.size)
    private val eq = DoubleArray(8)
    private var limiter = 1.0
    private var master = 0.0
    private val slew = 1 - exp(-1.0 / (.08 * rate))
    fun render(buffer: FloatArray, profile: Profile, audible: Boolean) {
        // Coefficient morphing over ~80 ms avoids resetting filter histories on slider changes.
        val step = 1 - exp(-buffer.size.toDouble() / (.08 * rate))
        for (i in filters.indices) {
            eq[i] += (profile.eq[i] - eq[i]) * step
            filters[i].peak(frequencies[i].toDouble(), eq[i], rate)
        }
        val targetMaster = if (audible) profile.master.toDouble() else 0.0
        for (f in buffer.indices) {
            var mix = 0.0; var total = 0.0
            for (i in textures.indices) {
                gains[i] += (profile.levels[i] - gains[i]) * slew
                if (gains[i] > .00001) { mix += textures[i].sample() * gains[i]; total += gains[i] }
            }
            mix /= max(1.0, total)
            for (filter in filters) mix = filter.sample(mix)
            val needed = if (abs(mix) > .9) .9 / abs(mix) else 1.0
            limiter = if (needed < limiter) needed else limiter + (needed - limiter) * .0002
            master += (targetMaster - master) * slew
            // A separate 0.42 peak budget is reserved for Media3 music.
            buffer[f] = (mix * limiter * master * .46).coerceIn(-.42, .42).toFloat()
        }
    }
}
