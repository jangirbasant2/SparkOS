package com.deskbot.app.voice.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Full-duplex audio engine for Gemini Live:
 * - Capture: 16 kHz mono 16-bit PCM (~100ms / 3200-byte chunks) from [MediaRecorder.AudioSource.VOICE_COMMUNICATION]
 *   with hardware [AcousticEchoCanceler] & [NoiseSuppressor] plus `MODE_IN_COMMUNICATION` speakerphone routing.
 * - Playback: 24 kHz mono 16-bit PCM streamed cleanly via a channel-fed [AudioTrack] supporting
 *   instant barge-in (`flushPlayback()` clears queued audio and resets playback immediately).
 */
class DuplexAudioEngine(
    context: Context
) {
    data class HardwareReadiness(
        val audioRecordInitOk: Boolean,
        val audioTrackInitOk: Boolean,
        val aecAvailable: Boolean,
        val nsAvailable: Boolean,
        val captureBufferBytes: Int,
        val playbackBufferBytes: Int
    ) {
        val summary: String
            get() = "recOk=$audioRecordInitOk playOk=$audioTrackInitOk aec=$aecAvailable ns=$nsAvailable"
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var captureJob: Job? = null
    private var playbackJob: Job? = null

    private val playbackLock = Any()
    private var playbackTrack: AudioTrack? = null
    private var playbackChannel = Channel<ByteArray>(capacity = 96)

    private val isRunning = AtomicBoolean(false)
    private val isMutedFlag = AtomicBoolean(false)

    private var savedAudioMode: Int = AudioManager.MODE_NORMAL
    private var savedSpeakerphoneOn: Boolean = false
    private var audioRouteConfigured = false

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _micAudioLevel = MutableStateFlow(0f)
    val micAudioLevel: StateFlow<Float> = _micAudioLevel.asStateFlow()

    private val _isSpeakingOutput = MutableStateFlow(false)
    val isSpeakingOutput: StateFlow<Boolean> = _isSpeakingOutput.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    @Volatile
    private var speechActivityCallback: ((Boolean) -> Unit)? = null
    private var userSpeechCurrentlyActive = false
    private var userSpeechQuietSinceMs = 0L

    @SuppressLint("MissingPermission")
    fun probeHardwareReadiness(hasMicPermission: Boolean): HardwareReadiness {
        val minRecBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(INPUT_CHUNK_BYTES * 2)

        val minPlayBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(OUTPUT_CHUNK_MIN_BYTES * 2)

        var recOk = false
        if (hasMicPermission) {
            var testRecord: AudioRecord? = null
            try {
                testRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    INPUT_SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minRecBuf
                )
                recOk = testRecord.state == AudioRecord.STATE_INITIALIZED
            } catch (t: Throwable) {
                Log.w(TAG, "AudioRecord readiness probe failed", t)
            } finally {
                runCatching { testRecord?.release() }
            }
        }

        var playOk = false
        var testTrack: AudioTrack? = null
        try {
            testTrack = buildPlaybackTrack(minPlayBuf)
            playOk = testTrack.state == AudioTrack.STATE_INITIALIZED
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack readiness probe failed", t)
        } finally {
            runCatching { testTrack?.release() }
        }

        val readiness = HardwareReadiness(
            audioRecordInitOk = recOk,
            audioTrackInitOk = playOk,
            aecAvailable = AcousticEchoCanceler.isAvailable(),
            nsAvailable = NoiseSuppressor.isAvailable(),
            captureBufferBytes = minRecBuf,
            playbackBufferBytes = minPlayBuf
        )
        Log.i(TAG, "Audio hardware readiness: ${readiness.summary} (recBuf=$minRecBuf, playBuf=$minPlayBuf)")
        return readiness
    }

    @SuppressLint("MissingPermission")
    fun start(
        onCapturedPcmChunk: (ByteArray) -> Unit,
        onAudioError: (String) -> Unit,
        onUserSpeechStateChanged: (Boolean) -> Unit = {}
    ): Boolean {
        speechActivityCallback = onUserSpeechStateChanged
        userSpeechCurrentlyActive = false
        userSpeechQuietSinceMs = 0L
        val granted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            onAudioError("Microphone permission is required for Live Voice.")
            return false
        }

        stop()
        isRunning.set(true)
        configureCommunicationAudioMode()

        playbackChannel = Channel(capacity = 96)
        val playMinBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(OUTPUT_CHUNK_MIN_BYTES)

        val track = try {
            buildPlaybackTrack(playMinBuf).also {
                if (it.state != AudioTrack.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioTrack failed to initialize (state=${it.state})")
                }
                it.play()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to initialize AudioTrack", t)
            restoreAudioMode()
            isRunning.set(false)
            onAudioError(t.message ?: "Unable to start audio playback")
            return false
        }

        synchronized(playbackLock) {
            playbackTrack = track
        }

        playbackJob = scope.launch {
            var silenceIdleTicks = 0
            try {
                while (isActive && isRunning.get()) {
                    val result = playbackChannel.tryReceive().getOrNull()
                    if (result != null) {
                        silenceIdleTicks = 0
                        if (!_isSpeakingOutput.value) {
                            _isSpeakingOutput.value = true
                        }
                        val rms = computeNormalizedRms(result, result.size)
                        _audioLevel.value = rms
                        synchronized(playbackLock) {
                            val active = playbackTrack
                            if (active != null && isRunning.get()) {
                                active.write(result, 0, result.size, AudioTrack.WRITE_BLOCKING)
                            }
                        }
                    } else {
                        kotlinx.coroutines.delay(15L)
                        silenceIdleTicks++
                        if (_isSpeakingOutput.value && silenceIdleTicks >= 10) {
                            _isSpeakingOutput.value = false
                            _audioLevel.value = 0f
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isRunning.get()) {
                    Log.e(TAG, "Playback loop error", t)
                }
            } finally {
                _isSpeakingOutput.value = false
            }
        }

        val recMinBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(INPUT_CHUNK_BYTES * 4)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                INPUT_SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recMinBuf
            ).also {
                if (it.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioRecord failed to initialize (state=${it.state})")
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to initialize AudioRecord", t)
            stop()
            onAudioError(t.message ?: "Unable to start microphone capture")
            return false
        }

        val aec = attachAec(record.audioSessionId)
        val ns = attachNs(record.audioSessionId)
        Log.i(
            TAG,
            "DuplexAudioEngine started (recRate=${INPUT_SAMPLE_RATE_HZ}Hz chunk=${INPUT_CHUNK_BYTES}B, playRate=${OUTPUT_SAMPLE_RATE_HZ}Hz, aec=${aec != null}, ns=${ns != null})"
        )

        captureJob = scope.launch {
            val readBuf = ByteArray(INPUT_CHUNK_BYTES)
            try {
                record.startRecording()
                while (isActive && isRunning.get()) {
                    var filled = 0
                    while (filled < readBuf.size && isActive && isRunning.get()) {
                        val read = record.read(readBuf, filled, readBuf.size - filled)
                        if (read <= 0) break
                        filled += read
                    }
                    if (filled > 0 && isRunning.get()) {
                        if (isMutedFlag.get()) {
                            _micAudioLevel.value = 0f
                            if (!_isSpeakingOutput.value) _audioLevel.value = 0f
                            if (userSpeechCurrentlyActive) {
                                userSpeechCurrentlyActive = false
                                speechActivityCallback?.invoke(false)
                            }
                        } else {
                            val rms = computeNormalizedRms(readBuf, filled)
                            _micAudioLevel.value = rms
                            if (!_isSpeakingOutput.value) {
                                _audioLevel.value = rms
                            }
                            trackUserSpeechActivity(rms, android.os.SystemClock.uptimeMillis())
                            onCapturedPcmChunk(readBuf.copyOf(filled))
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isRunning.get()) {
                    Log.e(TAG, "Microphone capture loop error", t)
                    onAudioError(t.message ?: "Microphone capture error")
                }
            } finally {
                runCatching { record.stop() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { record.release() }
            }
        }

        return true
    }

    fun enqueuePlaybackAudio(pcmBytes: ByteArray) {
        if (!isRunning.get() || pcmBytes.isEmpty()) return
        val res = playbackChannel.trySend(pcmBytes)
        if (!res.isSuccess) {
            playbackChannel.tryReceive()
            playbackChannel.trySend(pcmBytes)
        }
    }

    /**
     * Immediate barge-in stop: drains queued TTS chunks and flushes hardware [AudioTrack].
     */
    fun flushPlayback() {
        while (playbackChannel.tryReceive().isSuccess) {
            // drain queued audio chunks
        }
        synchronized(playbackLock) {
            val track = playbackTrack ?: return
            runCatching {
                track.pause()
                track.flush()
                track.play()
            }
        }
        _isSpeakingOutput.value = false
        _audioLevel.value = 0f
        _micAudioLevel.value = 0f
        Log.i(TAG, "Barge-in triggered: playback queue drained & AudioTrack flushed")
    }

    fun setMuted(muted: Boolean) {
        isMutedFlag.set(muted)
        _isMuted.value = muted
    }

    fun stop() {
        isRunning.set(false)
        captureJob?.cancel()
        playbackJob?.cancel()
        captureJob = null
        playbackJob = null
        while (playbackChannel.tryReceive().isSuccess) {
            // drain
        }
        synchronized(playbackLock) {
            playbackTrack?.let { track ->
                runCatching { track.pause() }
                runCatching { track.flush() }
                runCatching { track.stop() }
                runCatching { track.release() }
            }
            playbackTrack = null
        }
        restoreAudioMode()
        _isSpeakingOutput.value = false
        _audioLevel.value = 0f
        _micAudioLevel.value = 0f
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun buildPlaybackTrack(bufferBytes: Int): AudioTrack {
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(bufferBytes)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun configureCommunicationAudioMode() {
        runCatching {
            savedAudioMode = audioManager.mode
            savedSpeakerphoneOn = audioManager.isSpeakerphoneOn
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val wiredOrBt = devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
                val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                val chosen = wiredOrBt ?: speaker
                if (chosen != null) {
                    audioManager.setCommunicationDevice(chosen)
                }
            } else {
                audioManager.isSpeakerphoneOn = true
            }
            audioRouteConfigured = true
        }.onFailure {
            Log.w(TAG, "Failed to configure MODE_IN_COMMUNICATION routing", it)
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreAudioMode() {
        if (!audioRouteConfigured) return
        audioRouteConfigured = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                audioManager.isSpeakerphoneOn = savedSpeakerphoneOn
            }
            audioManager.mode = savedAudioMode
        }
    }

    private fun attachAec(audioSessionId: Int): AcousticEchoCanceler? {
        if (!AcousticEchoCanceler.isAvailable()) return null
        return runCatching {
            AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true }
        }.getOrNull()
    }

    private fun attachNs(audioSessionId: Int): NoiseSuppressor? {
        if (!NoiseSuppressor.isAvailable()) return null
        return runCatching {
            NoiseSuppressor.create(audioSessionId)?.apply { enabled = true }
        }.getOrNull()
    }

    private fun trackUserSpeechActivity(rms: Float, nowMs: Long) {
        if (!_isSpeakingOutput.value && rms >= SPEECH_ACTIVE_RMS_THRESHOLD) {
            userSpeechQuietSinceMs = 0L
            if (!userSpeechCurrentlyActive) {
                userSpeechCurrentlyActive = true
                speechActivityCallback?.invoke(true)
            }
        } else if (userSpeechCurrentlyActive) {
            if (userSpeechQuietSinceMs == 0L) {
                userSpeechQuietSinceMs = nowMs
            } else if (nowMs - userSpeechQuietSinceMs >= SPEECH_END_SILENCE_MS) {
                userSpeechCurrentlyActive = false
                userSpeechQuietSinceMs = 0L
                speechActivityCallback?.invoke(false)
            }
        }
    }

    private fun computeNormalizedRms(pcm16: ByteArray, lengthBytes: Int): Float {
        val sampleCount = lengthBytes / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < lengthBytes) {
            val lo = pcm16[i].toInt() and 0xFF
            val hi = pcm16[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = abs(sample) / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount.toDouble()).toFloat()
        return (rms * 4.2f).coerceIn(0f, 1f)
    }

    companion object {
        private const val TAG = "DeskBotVoice"
        const val INPUT_SAMPLE_RATE_HZ = 16_000
        const val INPUT_CHUNK_BYTES = 960 // 30ms of 16kHz 16-bit mono PCM (low-latency 20-40ms range)
        const val OUTPUT_SAMPLE_RATE_HZ = 24_000
        private const val OUTPUT_CHUNK_MIN_BYTES = 2_400
        private const val SPEECH_ACTIVE_RMS_THRESHOLD = 0.22f
        private const val SPEECH_END_SILENCE_MS = 400L
    }
}
