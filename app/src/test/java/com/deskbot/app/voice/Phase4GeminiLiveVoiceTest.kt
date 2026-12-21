package com.deskbot.app.voice

import com.deskbot.app.vision.FaceBehaviorState
import com.deskbot.app.vision.HandTrackingSummary
import com.deskbot.app.vision.MouthState
import com.deskbot.app.vision.TrackingMode
import com.deskbot.app.vision.TrackingTelemetry
import com.deskbot.app.vision.VisionResult
import com.deskbot.app.vision.behavior.AttentionState
import com.deskbot.app.vision.behavior.ExpressionKind
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureMatcher
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureEvent
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.vision.recognition.RecognizedFace
import com.deskbot.app.voice.bridge.PendingUnknownGestureCache
import com.deskbot.app.voice.bridge.VoiceToolHandler
import com.deskbot.app.voice.live.GeminiLiveProtocol
import com.deskbot.app.voice.live.LiveFunctionCall
import com.deskbot.app.voice.live.LiveServerMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.UUID

class Phase4GeminiLiveVoiceTest {

    @Test
    fun `setup JSON includes audio modality, voice config, transcriptions, system instruction, and all 4 tools`() {
        val url = GeminiLiveProtocol.buildEndpointUrl("  AIzaTestKey123 ")
        assertEquals(
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=AIzaTestKey123",
            url
        )

        val setupJson = JSONObject(
            GeminiLiveProtocol.buildSetupJson(
                modelId = "models/gemini-live-1",
                voiceName = "Kore"
            )
        )
        val setup = setupJson.getJSONObject("setup")
        assertEquals("models/gemini-live-1", setup.getString("model"))

        val genCfg = setup.getJSONObject("generationConfig")
        assertEquals("AUDIO", genCfg.getJSONArray("responseModalities").getString(0))
        assertEquals(
            "Kore",
            genCfg.getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )

        assertTrue(setup.has("inputAudioTranscription"))
        assertTrue(setup.has("outputAudioTranscription"))
        val sysText = setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysText.contains("save_custom_gesture"))

        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(
            names.containsAll(
                setOf("save_custom_gesture", "get_live_vision_state", "list_known_gestures", "set_camera_preview_visible")
            )
        )
    }

    @Test
    fun `protocol parses serverContent audio chunks, transcriptions, interrupted barge-in, and toolCall`() {
        val pcmSample = byteArrayOf(1, 2, 3, 4, 5, 6)
        val b64Audio = Base64.getEncoder().encodeToString(pcmSample)

        val serverJson = JSONObject()
            .put(
                "serverContent",
                JSONObject()
                    .put("interrupted", true)
                    .put("turnComplete", true)
                    .put("inputTranscription", JSONObject().put("text", "That is my salute"))
                    .put("outputTranscription", JSONObject().put("text", "Got it, saved salute!"))
                    .put(
                        "modelTurn",
                        JSONObject().put(
                            "parts",
                            org.json.JSONArray().put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject().put("mimeType", "audio/pcm;rate=24000").put("data", b64Audio)
                                )
                            )
                        )
                    )
            )
            .put(
                "toolCall",
                JSONObject().put(
                    "functionCalls",
                    org.json.JSONArray().put(
                        JSONObject()
                            .put("id", "call-42")
                            .put("name", "save_custom_gesture")
                            .put("args", JSONObject().put("name", "Salute").put("description", "Hand salute"))
                    )
                )
            )
            .toString()

        val parsed = GeminiLiveProtocol.parseServerMessage(serverJson)
        assertTrue(parsed.any { it is LiveServerMessage.Interrupted })
        assertTrue(parsed.any { it is LiveServerMessage.TurnComplete })
        assertEquals("That is my salute", parsed.filterIsInstance<LiveServerMessage.InputTranscription>().first().text)
        assertEquals("Got it, saved salute!", parsed.filterIsInstance<LiveServerMessage.OutputTranscription>().first().text)

        val audioMsg = parsed.filterIsInstance<LiveServerMessage.AudioChunk>().first()
        assertArrayEquals(pcmSample, audioMsg.pcmBytes)

        val toolMsg = parsed.filterIsInstance<LiveServerMessage.ToolCalls>().first()
        assertEquals(1, toolMsg.calls.size)
        assertEquals("call-42", toolMsg.calls[0].id)
        assertEquals("save_custom_gesture", toolMsg.calls[0].name)
        assertEquals("Salute", toolMsg.calls[0].args["name"])
    }

    @Test
    fun `unknownGestureHeld caches pose, save_custom_gesture persists to repository, and generates toolResponse JSON`() {
        val gestureRepo = InMemoryGestureRepo()
        val cache = PendingUnknownGestureCache(expiryMs = 60_000L)
        var previewVisibleState = true
        val learnedEvents = ArrayList<VoiceEvent.GestureLabelLearned>()

        val sampleVision = VisionResult(
            telemetry = TrackingTelemetry(
                fps = 18.5f,
                trackingMode = TrackingMode.FACE,
                faceBehavior = FaceBehaviorState(
                    mouthState = MouthState.IDLE,
                    expression = ExpressionKind.SMILING,
                    attention = AttentionState.LOOKING_AT_ME
                ),
                handSummary = HandTrackingSummary(handCount = 1, leftRaisedCount = 2, rightRaisedCount = 0, totalRaisedCount = 2),
                recognizedFace = RecognizedFace(name = "Basant", confidence = 0.91f, isKnown = true),
                activeGesture = null
            )
        )

        val handler = VoiceToolHandler(
            customGestureRepository = gestureRepo,
            pendingGestureCache = cache,
            visionStateProvider = { sampleVision },
            onSetPreviewVisible = { visible -> previewVisibleState = visible },
            onVoiceEvent = { if (it is VoiceEvent.GestureLabelLearned) learnedEvents.add(it) }
        )

        // 1. UnknownGestureHeld fires -> cached for voice prompt
        val vec = FloatArray(45) { idx -> (idx + 1) * 0.02f }
        val unknownEvt = GestureEvent.UnknownGestureHeld(
            signature = GestureFeatureVector(handCount = 1, values = vec),
            handCount = 1
        )
        cache.cache(unknownEvt, nowMs = 1_000L)
        assertTrue(cache.hasActivePending(1_500L))

        // 2. Gemini calls save_custom_gesture
        val saveCall = LiveFunctionCall(
            id = "fn-99",
            name = "save_custom_gesture",
            args = mapOf("name" to "Finger Gun", "description" to "Pointing thumb up finger gun")
        )
        val saveRes = handler.execute(saveCall, nowMs = 4_200L)
        assertEquals("Finger Gun", saveRes.learnedGestureName)
        assertFalse(cache.hasActivePending(4_300L))
        assertEquals(1, gestureRepo.gestures.value.size)
        assertEquals("Finger Gun", gestureRepo.gestures.value.first().name)
        assertEquals(1, learnedEvents.size)

        val respJson = JSONObject(saveRes.toolResponseJson)
        val fnResp = respJson.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("fn-99", fnResp.getString("id"))
        assertEquals("save_custom_gesture", fnResp.getString("name"))
        assertEquals("saved", fnResp.getJSONObject("response").getString("status"))
        assertEquals("Finger Gun", fnResp.getJSONObject("response").getString("gesture_name"))

        // 3. Matching works right away in CustomGestureRepository
        val matched = gestureRepo.match(GestureFeatureVector(1, vec))
        assertNotNull(matched)
        assertEquals("FINGER GUN", matched?.label)

        // 4. Test get_live_vision_state + list_known_gestures + set_camera_preview_visible
        val visionRes = JSONObject(handler.execute(LiveFunctionCall("fn-2", "get_live_vision_state", emptyMap()), 5_000L).toolResponseJson)
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals("BASANT", visionRes.getString("recognized_user"))
        assertEquals("SMILING", visionRes.getString("expression"))

        handler.execute(LiveFunctionCall("fn-3", "set_camera_preview_visible", mapOf("visible" to false)), 5_100L)
        assertFalse(previewVisibleState)

        val listRes = JSONObject(handler.execute(LiveFunctionCall("fn-4", "list_known_gestures", emptyMap()), 5_200L).toolResponseJson)
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertEquals(1, listRes.getJSONArray("custom_gestures").length())
    }

    private class InMemoryGestureRepo : CustomGestureRepository {
        private val _gestures = MutableStateFlow<List<CustomGesture>>(emptyList())
        override val gestures: StateFlow<List<CustomGesture>> = _gestures

        override fun saveGesture(name: String, signature: GestureFeatureVector): CustomGesture {
            val item = CustomGesture(UUID.randomUUID().toString(), name, signature.handCount, signature.values)
            _gestures.value = _gestures.value.filterNot { it.name.equals(name, ignoreCase = true) } + item
            return item
        }

        override fun renameGesture(id: String, newName: String) {
            _gestures.value = _gestures.value.map { if (it.id == id) it.copy(name = newName) else it }
        }

        override fun deleteGesture(id: String) {
            _gestures.value = _gestures.value.filterNot { it.id == id }
        }

        override fun match(signature: GestureFeatureVector): GestureMatch? =
            CustomGestureMatcher.match(signature, _gestures.value)
    }
}
