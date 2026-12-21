package com.deskbot.app.voice.live

import android.util.Log
import com.deskbot.app.voice.VoiceState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OkHttp WebSocket transport for Gemini Live BidiGenerateContent API.
 * Maintains clean lifecycle state (`OFFLINE`, `CONNECTING`, `LISTENING`, `SPEAKING`, `ERROR`)
 * and forwards parsed server messages without blocking the caller or vision threads.
 */
class GeminiLiveWebSocketClient(
    private val client: OkHttpClient = defaultOkHttpClient()
) {
    private val _connectionState = MutableStateFlow(VoiceState.OFFLINE)
    val connectionState: StateFlow<VoiceState> = _connectionState.asStateFlow()

    private val _messages = MutableSharedFlow<LiveServerMessage>(extraBufferCapacity = 128)
    val messages: SharedFlow<LiveServerMessage> = _messages.asSharedFlow()

    private val lock = Any()
    private val setupAcknowledged = AtomicBoolean(false)
    private var activeSocket: WebSocket? = null
    private var sessionToken = 0L

    fun connect(
        apiKey: String,
        modelId: String,
        voiceName: String,
        systemInstruction: String = GeminiLiveProtocol.DEFAULT_SYSTEM_INSTRUCTION,
        onError: (String) -> Unit = {}
    ) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            _connectionState.value = VoiceState.ERROR
            onError("Gemini API key is missing. Add it in Settings.")
            return
        }

        val token: Long
        synchronized(lock) {
            closeSocketLocked(1000, "Replacing previous session")
            sessionToken++
            token = sessionToken
            setupAcknowledged.set(false)
            _connectionState.value = VoiceState.CONNECTING
        }

        val request = Request.Builder()
            .url(GeminiLiveProtocol.buildEndpointUrl(cleanKey))
            .build()

        Log.i(TAG, "Opening Gemini Live WebSocket (model=$modelId, voice=$voiceName)")

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isCurrentSession(token, webSocket)) return
                val setupPayload = GeminiLiveProtocol.buildSetupJson(
                    modelId = modelId,
                    voiceName = voiceName,
                    systemInstruction = systemInstruction
                )
                val sent = webSocket.send(setupPayload)
                Log.i(TAG, "WebSocket opened (HTTP ${response.code}); setup handshake sent=$sent")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleRawMessage(token, webSocket, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleRawMessage(token, webSocket, bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.i(TAG, "WebSocket closing: code=$code reason=$reason")
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(lock) {
                    if (token != sessionToken) return
                    activeSocket = null
                    setupAcknowledged.set(false)
                    if (_connectionState.value != VoiceState.ERROR) {
                        _connectionState.value = VoiceState.OFFLINE
                    }
                }
                Log.i(TAG, "WebSocket closed cleanly (code=$code)")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = buildString {
                    append(t.message ?: t.javaClass.simpleName)
                    if (response != null) {
                        append(" (HTTP ${response.code})")
                    }
                }
                synchronized(lock) {
                    if (token != sessionToken) return
                    activeSocket = null
                    setupAcknowledged.set(false)
                    _connectionState.value = VoiceState.ERROR
                }
                Log.e(TAG, "WebSocket failure: $msg", t)
                _messages.tryEmit(LiveServerMessage.Error(msg))
                onError(msg)
            }
        }

        synchronized(lock) {
            if (token == sessionToken) {
                activeSocket = client.newWebSocket(request, listener)
            }
        }
    }

    private fun handleRawMessage(token: Long, webSocket: WebSocket, rawText: String) {
        if (!isCurrentSession(token, webSocket)) return
        val parsed = GeminiLiveProtocol.parseServerMessage(rawText)
        for (msg in parsed) {
            when (msg) {
                is LiveServerMessage.SetupComplete -> {
                    setupAcknowledged.set(true)
                    _connectionState.value = VoiceState.LISTENING
                    Log.i(TAG, "Gemini Live setupComplete — session LISTENING")
                }
                is LiveServerMessage.Error -> {
                    _connectionState.value = VoiceState.ERROR
                    Log.e(TAG, "Gemini Live server error: ${msg.message}")
                }
                else -> Unit
            }
            _messages.tryEmit(msg)
        }
    }

    fun markSpeakingState(speaking: Boolean) {
        if (!setupAcknowledged.get()) return
        val current = _connectionState.value
        if (current == VoiceState.LISTENING || current == VoiceState.SPEAKING) {
            _connectionState.value = if (speaking) VoiceState.SPEAKING else VoiceState.LISTENING
        }
    }

    fun sendAudioChunk(pcmBytes: ByteArray): Boolean {
        if (!setupAcknowledged.get() || pcmBytes.isEmpty()) return false
        return sendRaw(GeminiLiveProtocol.buildRealtimeAudioJson(pcmBytes))
    }

    fun sendVideoFrame(jpegBytes: ByteArray): Boolean {
        if (!setupAcknowledged.get() || jpegBytes.isEmpty()) return false
        return sendRaw(GeminiLiveProtocol.buildRealtimeVideoJson(jpegBytes))
    }

    fun sendRealtimeText(text: String): Boolean {
        if (!setupAcknowledged.get() || text.isBlank()) return false
        val ok = sendRaw(GeminiLiveProtocol.buildRealtimeTextJson(text))
        Log.i(TAG, "WS_SEND: realtimeInput.text ok=$ok -> ${text.take(96)}")
        return ok
    }

    fun sendAudioStreamEnd(): Boolean {
        if (!setupAcknowledged.get()) return false
        val ok = sendRaw(GeminiLiveProtocol.buildRealtimeAudioStreamEndJson())
        Log.i(TAG, "WS_SEND: realtimeInput.audioStreamEnd ok=$ok")
        return ok
    }

    fun sendClientText(text: String, turnComplete: Boolean): Boolean {
        if (!setupAcknowledged.get() || text.isBlank()) return false
        return sendRaw(GeminiLiveProtocol.buildClientContentJson(text, turnComplete))
    }

    fun sendToolResponse(payloadJson: String): Boolean {
        if (!setupAcknowledged.get()) return false
        return sendRaw(payloadJson)
    }

    fun isReady(): Boolean = setupAcknowledged.get() && _connectionState.value.isConnected

    fun disconnect() {
        synchronized(lock) {
            sessionToken++
            setupAcknowledged.set(false)
            closeSocketLocked(1000, "User stopped Live Voice")
            _connectionState.value = VoiceState.OFFLINE
        }
    }

    fun clearErrorState() {
        synchronized(lock) {
            if (_connectionState.value == VoiceState.ERROR) {
                _connectionState.value = VoiceState.OFFLINE
            }
        }
    }

    private fun isCurrentSession(token: Long, socket: WebSocket): Boolean {
        synchronized(lock) {
            return token == sessionToken && activeSocket === socket
        }
    }

    private fun sendRaw(jsonText: String): Boolean {
        val sock = synchronized(lock) { activeSocket } ?: return false
        return sock.send(jsonText)
    }

    private fun closeSocketLocked(code: Int, reason: String) {
        val prev = activeSocket
        activeSocket = null
        if (prev != null) {
            runCatching { prev.close(code, reason) }
        }
    }

    companion object {
        private const val TAG = "SparkVoice"

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS) // Required for persistent WebSocket reads
                .pingInterval(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
