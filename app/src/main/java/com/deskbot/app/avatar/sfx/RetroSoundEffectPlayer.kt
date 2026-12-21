package com.deskbot.app.avatar.sfx

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Procedural 8-bit retro sound effect synthesizer (zero external audio files required).
 * Generates crisp low-volume chiptune zap/short-circuit PCM chunks cleanly on a background coroutine
 * and auto-ducks volume whenever Gemini Live assistant speech is active.
 */
class RetroSoundEffectPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun playZapShortCircuit(isAssistantSpeaking: Boolean) {
        val gain = if (isAssistantSpeaking) 0.14f else 0.42f
        val pcm = synthesizeZapPcm24k(gain)
        scope.launch {
            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE_HZ)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size)
                    .build()

                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    delay(DURATION_MS + 60L)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Retro SFX playback skipped: ${t.message}")
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
            }
        }
    }

    fun release() {
        scope.cancel()
    }

    companion object {
        private const val TAG = "DeskBotAvatar"
        private const val SAMPLE_RATE_HZ = 24_000
        private const val DURATION_MS = 260L

        /**
         * Pure Kotlin synthesizer creating a retro 8-bit "PEW-BZZT" short-circuit sweep (~260ms).
         */
        fun synthesizeZapPcm24k(gain: Float): ByteArray {
            val totalSamples = (SAMPLE_RATE_HZ * DURATION_MS / 1000L).toInt()
            val pcm = ByteArray(totalSamples * 2)
            val rnd = Random(42)
            var phase = 0.0
            for (i in 0 until totalSamples) {
                val t = i.toFloat() / totalSamples.toFloat()
                // Fast downward chirp 1100Hz -> 180Hz followed by crunchy crackle
                val freq = 180.0 + (920.0 * (1.0 - t) * (1.0 - t))
                phase += 2.0 * PI * freq / SAMPLE_RATE_HZ
                val square = if (sin(phase) >= 0.0) 1.0 else -1.0
                val crackle = if (t > 0.28f) (rnd.nextFloat() * 2f - 1f) * 0.55f else 0f
                val env = (1f - t) * (if (t > 0.28f && ((i / 220) % 2 == 1)) 0.35f else 1f)
                val sampleFloat = (square.toFloat() * 0.65f + crackle) * env * gain.coerceIn(0f, 1f)
                val s = (sampleFloat * 32767f).toInt().coerceIn(-32768, 32767)
                pcm[i * 2] = (s and 0xFF).toByte()
                pcm[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
            }
            return pcm
        }
    }
}
