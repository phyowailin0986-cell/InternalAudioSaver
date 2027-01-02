package com.example.internalaudiosaver

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

object AudioProcessor {
    fun enhanceAndMix(pcm: ByteArray, sampleRate: Int, bpm: Int, chordsText: String, backingVolume: Float): ByteArray {
        val frames = pcm.size / 4
        if (frames == 0) return pcm
        val input = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val left = FloatArray(frames); val right = FloatArray(frames)
        var peak = 1f
        for (i in 0 until frames) {
            left[i] = input.getShort(i * 4).toFloat() / 32768f
            right[i] = input.getShort(i * 4 + 2).toFloat() / 32768f
            peak = max(peak, max(abs(left[i]), abs(right[i])))
        }
        val gain = 0.89f / peak
        var lpL = 0f; var lpR = 0f
        for (i in 0 until frames) {
            lpL += 0.02f * (left[i] - lpL); left[i] = (left[i] - lpL) * gain
            lpR += 0.02f * (right[i] - lpR); right[i] = (right[i] - lpR) * gain
        }
        val chords = chordsText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (chords.isNotEmpty() && backingVolume > 0f && bpm in 40..200) {
            addBacking(left, right, sampleRate, bpm, chords, backingVolume)
        }
        val out = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            out.putShort((tanh(left[i].toDouble()) * 32767).toInt().toShort())
            out.putShort((tanh(right[i].toDouble()) * 32767).toInt().toShort())
        }
        return out.array()
    }

    private fun rootFreq(chord: String): Double {
        val name = chord.removeSuffix("m")
        return mapOf("C" to 65.41,"C#" to 69.30,"Db" to 69.30,"D" to 73.42,"D#" to 77.78,"Eb" to 77.78,
            "E" to 82.41,"F" to 87.31,"F#" to 92.50,"Gb" to 92.50,"G" to 98.00,"G#" to 103.83,"Ab" to 103.83,
            "A" to 110.0,"A#" to 116.54,"Bb" to 116.54,"B" to 123.47)[name] ?: 98.0
    }

    private fun addBacking(l: FloatArray, r: FloatArray, sr: Int, bpm: Int, chords: List<String>, vol: Float) {
        val beat = (sr * 60.0 / bpm).toInt()
        val bar = beat * 4
        var seed = 12345
        fun noise(): Float { seed = seed * 1103515245 + 12345; return ((seed ushr 16) and 0x7fff) / 16384f - 1f }
        for (i in l.indices) {
            val posInBar = i % bar
            val beatIndex = posInBar / beat
            val posInBeat = posInBar % beat
            val chord = chords[(i / bar) % chords.size]
            val f = rootFreq(chord)
            var mix = 0f
            val bassF = if (beatIndex == 3) f * 1.5 else f
            if (beatIndex != 1) {
                val env = exp(-3.0 * posInBeat / beat).toFloat()
                mix += (sin(2 * PI * bassF * i / sr) * 0.35 * env).toFloat()
            }
            if ((beatIndex == 0 || beatIndex == 2) && posInBeat < sr / 8) {
                val t = posInBeat.toDouble() / sr
                mix += (sin(2 * PI * (120 - 400 * t) * t) * exp(-18 * t) * 0.7).toFloat()
            }
            if ((beatIndex == 1 || beatIndex == 3) && posInBeat < sr / 10) {
                val t = posInBeat.toDouble() / sr
                mix += (noise() * exp(-25 * t) * 0.28).toFloat()
            }
            val half = beat / 2
            if (posInBar % half < sr / 30) {
                val t = (posInBar % half).toDouble() / sr
                mix += (noise() * exp(-90 * t) * 0.10).toFloat()
            }
            l[i] += mix * vol; r[i] += mix * vol
        }
    }
}