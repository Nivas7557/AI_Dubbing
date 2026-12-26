// File: AudioFxRackProcessor.kt
// Purpose: Pure-Kotlin master DSP audio effects rack applying Noise Reduction,
// warm feedback Echo/Delay, and Schroeder room Reverb to synthesized dub tracks.
package com.example.audio

import com.example.domain.model.AudioFxRackSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp

/**
 * Pure-Kotlin real-time-safe master DSP effects rack for studio dubbing output:
 *  1. Adaptive Noise Reduction (85 Hz rumble HPF + smooth envelope noise gate + quiet-frame hiss damper)
 *  2. Warm Feedback Echo / Delay (circular delay line + 3.4 kHz tape-style damping LPF)
 *  3. Schroeder / Freeverb Room Reverb (4 parallel damped comb filters + 2 series all-pass diffusers)
 */
object AudioFxRackProcessor {

    // Runs enabled FX stages in series (NR -> Echo -> Reverb) on a copied FloatArray buffer.
    fun applyRack(
        input: FloatArray,
        sampleRate: Int,
        settings: AudioFxRackSettings
    ): FloatArray {
        if (!settings.enabled || input.isEmpty()) return input

        var buffer = input.copyOf()

        if (settings.noiseReductionEnabled && settings.noiseReductionStrength > 0.02f) {
            buffer = applyNoiseReduction(
                samples = buffer,
                sampleRate = sampleRate,
                strength = settings.noiseReductionStrength.coerceIn(0f, 1f)
            )
        }

        if (settings.echoEnabled && settings.echoWetMix > 0.01f) {
            buffer = applyWarmEcho(
                samples = buffer,
                sampleRate = sampleRate,
                delayMs = settings.echoDelayMs.coerceIn(60, 750),
                feedback = settings.echoFeedback.coerceIn(0f, 0.78f),
                wetMix = settings.echoWetMix.coerceIn(0f, 0.75f)
            )
        }

        if (settings.reverbEnabled && settings.reverbWetMix > 0.01f) {
            buffer = applySchroederReverb(
                samples = buffer,
                sampleRate = sampleRate,
                roomSize = settings.reverbRoomSize.coerceIn(0f, 1f),
                wetMix = settings.reverbWetMix.coerceIn(0f, 0.75f)
            )
        }

        return buffer
    }

    /**
     * Removes low-frequency rumble (< 85 Hz), attenuates background floor noise smoothly
     * between syllables using a soft-knee envelope gate, and dampens quiet-frame hiss.
     */
    private fun applyNoiseReduction(
        samples: FloatArray,
        sampleRate: Int,
        strength: Float
    ): FloatArray {
        val out = FloatArray(samples.size)

        // 1st-order high-pass filter for mic rumble / plosives (~85 Hz cutoff)
        val hpCutoffHz = 65.0 + strength * 45.0
        val hpRc = 1.0 / (2.0 * PI * hpCutoffHz)
        val dt = 1.0 / sampleRate
        val hpAlpha = (hpRc / (hpRc + dt)).toFloat()

        // Smooth envelope follower coefficients (2.5ms attack, 90ms release)
        val attackCoeff = exp(-1.0 / (sampleRate * 0.0025)).toFloat()
        val releaseCoeff = exp(-1.0 / (sampleRate * 0.090)).toFloat()

        // Adaptive threshold scaled by user strength (gentle enough to preserve whispers)
        val gateThreshold = 0.006f + strength * 0.026f
        val minFloorGain = (1f - strength * 0.86f).coerceIn(0.08f, 1f)

        // Quiet-frame HF hiss dampener (~2.9 kHz)
        val hissLpAlpha = (2.0 * PI * 2900.0 / sampleRate).toFloat().coerceIn(0.10f, 0.75f)

        var hpPrevX = 0f
        var hpPrevY = 0f
        var env = 0f
        var gateGain = 1f
        var lpState = 0f

        for (i in samples.indices) {
            val x = samples[i]
            val hp = hpAlpha * (hpPrevY + x - hpPrevX)
            hpPrevX = x
            hpPrevY = hp

            val level = abs(hp)
            env = if (level > env) {
                attackCoeff * env + (1f - attackCoeff) * level
            } else {
                releaseCoeff * env + (1f - releaseCoeff) * level
            }

            // Soft-knee gain computation avoids abrupt choppy silences
            val ratio = (env / gateThreshold).coerceIn(0f, 1f)
            val smoothKnee = ratio * ratio * (3f - 2f * ratio)
            val targetGain = minFloorGain + (1f - minFloorGain) * smoothKnee
            val coeff = if (targetGain > gateGain) attackCoeff else releaseCoeff
            gateGain = coeff * gateGain + (1f - coeff) * targetGain

            lpState += hissLpAlpha * (hp - lpState)
            val hissBlend = (1f - smoothKnee) * strength * 0.75f
            val denoised = hp * (1f - hissBlend) + lpState * hissBlend
            out[i] = denoised * gateGain
        }
        return out
    }

    /**
     * Analog-warm feedback echo using a damped circular delay line.
     */
    private fun applyWarmEcho(
        samples: FloatArray,
        sampleRate: Int,
        delayMs: Int,
        feedback: Float,
        wetMix: Float
    ): FloatArray {
        val delaySamples = ((delayMs / 1000.0) * sampleRate).toInt().coerceAtLeast(120)
        val delayBuf = FloatArray(delaySamples)
        val out = FloatArray(samples.size)

        val dryGain = (1f - wetMix * 0.30f).coerceIn(0.55f, 1f)
        val lpAlpha = (2.0 * PI * 3400.0 / sampleRate).toFloat().coerceIn(0.15f, 0.80f)
        var lpState = 0f
        var writeIdx = 0

        for (i in samples.indices) {
            val dry = samples[i]
            val delayed = delayBuf[writeIdx]
            lpState += lpAlpha * (delayed - lpState)
            delayBuf[writeIdx] = dry + lpState * feedback
            writeIdx++
            if (writeIdx >= delaySamples) writeIdx = 0

            out[i] = dry * dryGain + lpState * wetMix
        }
        return out
    }

    /**
     * Smooth Schroeder room reverb with 4 parallel low-pass-damped comb filters
     * feeding 2 series all-pass diffusion filters.
     */
    private fun applySchroederReverb(
        samples: FloatArray,
        sampleRate: Int,
        roomSize: Float,
        wetMix: Float
    ): FloatArray {
        val scale = sampleRate / 24_000.0
        val roomScale = 0.72 + roomSize * 0.58

        val combDelays = intArrayOf(
            (713 * scale * roomScale).toInt().coerceAtLeast(64),
            (797 * scale * roomScale).toInt().coerceAtLeast(64),
            (883 * scale * roomScale).toInt().coerceAtLeast(64),
            (967 * scale * roomScale).toInt().coerceAtLeast(64)
        )
        val combFeedback = (0.58f + roomSize * 0.30f).coerceIn(0.45f, 0.88f)
        val damp = (0.28f + (1f - roomSize) * 0.22f).coerceIn(0.15f, 0.55f)
        val combs = combDelays.map { DampedCombFilter(it, combFeedback, damp) }

        val ap1 = AllPassFilter((127 * scale).toInt().coerceAtLeast(16), 0.5f)
        val ap2 = AllPassFilter((43 * scale).toInt().coerceAtLeast(8), 0.5f)

        val out = FloatArray(samples.size)
        val dryGain = (1f - wetMix * 0.25f).coerceIn(0.60f, 1f)

        for (i in samples.indices) {
            val dry = samples[i]
            var wet = 0f
            for (c in combs.indices) {
                wet += combs[c].process(dry)
            }
            wet *= 0.25f
            wet = ap1.process(wet)
            wet = ap2.process(wet)
            out[i] = dry * dryGain + wet * wetMix
        }
        return out
    }

    // Low-pass-damped comb filter building natural decaying room reflections.
    private class DampedCombFilter(
        size: Int,
        private val feedback: Float,
        private val damp: Float
    ) {
        private val buffer = FloatArray(size)
        private var index = 0
        private var filterStore = 0f

        // Processes one sample and updates damped feedback delay line.
        fun process(input: Float): Float {
            val output = buffer[index]
            filterStore = output * (1f - damp) + filterStore * damp
            buffer[index] = input + filterStore * feedback
            index++
            if (index >= buffer.size) index = 0
            return output
        }
    }

    // All-pass filter diffusing comb outputs into smooth, non-metallic reverb tails.
    private class AllPassFilter(
        size: Int,
        private val gain: Float
    ) {
        private val buffer = FloatArray(size)
        private var index = 0

        // Processes one sample preserving magnitude spectrum while scattering phase.
        fun process(input: Float): Float {
            val bufOut = buffer[index]
            val out = -input + bufOut
            buffer[index] = input + bufOut * gain
            index++
            if (index >= buffer.size) index = 0
            return out
        }
    }
}
