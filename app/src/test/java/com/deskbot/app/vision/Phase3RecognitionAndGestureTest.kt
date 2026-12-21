package com.deskbot.app.vision

import com.deskbot.app.vision.behavior.AttentionState
import com.deskbot.app.vision.behavior.ExpressionKind
import com.deskbot.app.vision.behavior.FacialBehaviorClassifier
import com.deskbot.app.vision.gestures.BuiltInGesture
import com.deskbot.app.vision.gestures.CustomGesture
import com.deskbot.app.vision.gestures.CustomGestureMatcher
import com.deskbot.app.vision.gestures.CustomGestureRepository
import com.deskbot.app.vision.gestures.GestureFeatureExtractor
import com.deskbot.app.vision.gestures.GestureFeatureVector
import com.deskbot.app.vision.gestures.GestureMatch
import com.deskbot.app.vision.gestures.GestureRecognizerEngine
import com.deskbot.app.vision.recognition.FaceDescriptorExtractor
import com.deskbot.app.vision.recognition.FaceLandmark3D
import com.deskbot.app.vision.recognition.FaceProfile
import com.deskbot.app.vision.recognition.FaceProfileMatcher
import com.deskbot.app.vision.recognition.FaceProfileRepository
import com.deskbot.app.vision.recognition.FaceRecognitionTracker
import com.deskbot.app.vision.recognition.RecognizedFace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class Phase3RecognitionAndGestureTest {

    // ---- 1. Face Descriptor & Profile Matching ----

    @Test
    fun `faceDescriptor is scale and translation invariant and separates different faces`() {
        val personA1 = buildSyntheticFaceLandmarks(dx = 0f, dy = 0f, scale = 1.0f, noseScale = 1.0f, jawScale = 1.0f)
        val personA2 = buildSyntheticFaceLandmarks(dx = 0.14f, dy = -0.09f, scale = 1.65f, noseScale = 1.0f, jawScale = 1.0f)
        val personB = buildSyntheticFaceLandmarks(dx = 0f, dy = 0f, scale = 1.0f, noseScale = 1.48f, jawScale = 1.42f)

        val exA1 = FaceDescriptorExtractor.extract(personA1)!!
        val exA2 = FaceDescriptorExtractor.extract(personA2)!!
        val exB = FaceDescriptorExtractor.extract(personB)!!

        assertTrue(exA1.isFrontFacing)
        val sameSim = FaceDescriptorExtractor.similarity(exA1.descriptor, exA2.descriptor)
        val diffSim = FaceDescriptorExtractor.similarity(exA1.descriptor, exB.descriptor)
        assertTrue("Expected same-person similarity > 0.98, was $sameSim", sameSim > 0.98f)
        assertTrue("Expected different-person similarity < threshold, was $diffSim", diffSim < FaceDescriptorExtractor.MATCH_THRESHOLD)

        val repo = InMemoryFaceRepo()
        val tracker = FaceRecognitionTracker(repo, voteWindowMs = 500L)
        tracker.startEnrollment("Basant")
        var t = 1000L
        repeat(5) {
            tracker.update(TrackingMode.FACE, exA1, nowMs = t)
            t += 600L
        }
        assertFalse(tracker.enrollmentState.value.isActive)
        assertEquals(1, repo.profiles.value.size)

        // Majority vote recognizes Person A regardless of translation/scale
        val recognizedA = tracker.update(TrackingMode.FACE, exA2, nowMs = t + 200L)
        assertTrue(recognizedA.isKnown)
        assertEquals("Basant", recognizedA.name)

        // Full-room fallback must label TRACKING without false identity
        val fullRoom = tracker.update(TrackingMode.FULL_ROOM, null, nowMs = t + 300L)
        assertEquals("TRACKING", fullRoom.displayLabel)
        assertFalse(fullRoom.isKnown)
    }

    // ---- 2. Facial Behavior & Expression Classifier ----

    @Test
    fun `facialBehaviorClassifier classifies SURPRISED, FOCUSED, DROWSY and head attention`() {
        val classifier = FacialBehaviorClassifier(talkingWindowMs = 500L, hysteresisMs = 300L)
        val centerEyeL = NormalizedPoint(0.40f, 0.40f)
        val centerEyeR = NormalizedPoint(0.60f, 0.40f)
        val noseCenter = NormalizedPoint(0.50f, 0.46f)
        val noseTurned = NormalizedPoint(0.68f, 0.46f)

        // SURPRISED after >=300ms hold
        classifier.analyze(mapOf("browInnerUp" to 0.45f, "eyeWideLeft" to 0.35f, "eyeWideRight" to 0.35f), 0.1f, centerEyeL, centerEyeR, noseCenter, 1000L)
        val surprised = classifier.analyze(mapOf("browInnerUp" to 0.45f, "eyeWideLeft" to 0.35f, "eyeWideRight" to 0.35f), 0.1f, centerEyeL, centerEyeR, noseCenter, 1350L)
        assertEquals(ExpressionKind.SURPRISED, surprised.expression)
        assertEquals(AttentionState.LOOKING_AT_ME, surprised.attention)

        // FOCUSED after >=300ms hold
        classifier.analyze(mapOf("browDownLeft" to 0.4f, "browDownRight" to 0.4f), 0.02f, centerEyeL, centerEyeR, noseTurned, 2000L)
        val focusedAway = classifier.analyze(mapOf("browDownLeft" to 0.4f, "browDownRight" to 0.4f), 0.02f, centerEyeL, centerEyeR, noseTurned, 2350L)
        assertEquals(ExpressionKind.FOCUSED, focusedAway.expression)
        assertEquals(AttentionState.LOOKING_AWAY, focusedAway.attention)

        // DROWSY on prolonged blink >=450ms + expression hysteresis >=300ms
        classifier.analyze(mapOf("eyeBlinkLeft" to 0.7f, "eyeBlinkRight" to 0.7f), 0.01f, centerEyeL, centerEyeR, noseCenter, 3000L)
        classifier.analyze(mapOf("eyeBlinkLeft" to 0.7f, "eyeBlinkRight" to 0.7f), 0.01f, centerEyeL, centerEyeR, noseCenter, 3500L)
        val drowsy = classifier.analyze(mapOf("eyeBlinkLeft" to 0.7f, "eyeBlinkRight" to 0.7f), 0.01f, centerEyeL, centerEyeR, noseCenter, 3850L)
        assertEquals(ExpressionKind.DROWSY, drowsy.expression)
    }

    // ---- 3. Built-in Gestures + Debouncer + Custom Gestures + Unknown Trigger ----

    @Test
    fun `gestureRecognizer recognizes built-in single and two-hand gestures with 300ms debounce`() {
        val repo = InMemoryGestureRepo()
        val engine = GestureRecognizerEngine(repo, stabilityMs = 300L, unknownHoldMs = 1500L, unknownCooldownMs = 8000L)

        val thumbsUp = listOf(buildThumbsHand(up = true))
        // Before 300ms stability -> no debounced match yet
        assertNull(engine.evaluate(thumbsUp, 1000L).activeGesture)
        val heldThumbsUp = engine.evaluate(thumbsUp, 1320L).activeGesture
        assertEquals(BuiltInGesture.THUMBS_UP.displayLabel, heldThumbsUp?.label)

        // THUMBS_DOWN
        val thumbsDown = listOf(buildThumbsHand(up = false))
        engine.evaluate(thumbsDown, 2000L)
        assertEquals(BuiltInGesture.THUMBS_DOWN.displayLabel, engine.evaluate(thumbsDown, 2320L).activeGesture?.label)

        // OK
        val okHand = listOf(buildOkHand())
        engine.evaluate(okHand, 3000L)
        assertEquals(BuiltInGesture.OK.displayLabel, engine.evaluate(okHand, 3320L).activeGesture?.label)

        // HEART (two-hand checked before single-hand)
        val heartHands = buildHeartHands()
        engine.evaluate(heartHands, 4000L)
        val heartMatch = engine.evaluate(heartHands, 4350L).activeGesture
        assertEquals(BuiltInGesture.HEART.displayLabel, heartMatch?.label)
        assertTrue(heartMatch?.isTwoHand == true)

        // CROSS (two-hand)
        val crossHands = buildCrossHands()
        engine.evaluate(crossHands, 5000L)
        val crossMatch = engine.evaluate(crossHands, 5350L).activeGesture
        assertEquals(BuiltInGesture.CROSS.displayLabel, crossMatch?.label)
        assertTrue(crossMatch?.isTwoHand == true)
    }

    @Test
    fun `unknown gesture fires after 1500ms hold, respects 8s cooldown, and matches once taught`() {
        val repo = InMemoryGestureRepo()
        val engine = GestureRecognizerEngine(repo, stabilityMs = 300L, unknownHoldMs = 1500L, unknownCooldownMs = 8000L)

        // Create an unrecognized "Hang Loose / Shaka" pose (thumb + pinky raised)
        val shakaPose = listOf(buildShakaHand(dx = 0f, dy = 0f, scale = 1.0f))

        // Steady for < 1.5s -> should NOT fire UnknownGestureHeld yet
        assertNull(engine.evaluate(shakaPose, 1000L).unknownEvent)
        assertNull(engine.evaluate(shakaPose, 2000L).unknownEvent)

        // Crosses 1500ms -> emits UnknownGestureHeld
        val unknownEvt = engine.evaluate(shakaPose, 2550L).unknownEvent
        assertNotNull(unknownEvt)
        assertEquals(1, unknownEvt!!.handCount)

        // Cooldown prevents repeat within 8s
        assertNull(engine.evaluate(shakaPose, 4100L).unknownEvent)

        // Save the taught pose; shifted/scaled pose should now match "SHAKA"
        repo.saveGesture("Shaka", unknownEvt.signature)
        val shiftedShaka = listOf(buildShakaHand(dx = 0.12f, dy = -0.08f, scale = 1.35f))
        engine.evaluate(shiftedShaka, 5000L)
        val matched = engine.evaluate(shiftedShaka, 5350L).activeGesture
        assertEquals("SHAKA", matched?.label)
        assertTrue(matched?.isCustom == true)
    }

    // ---- Test Fixtures & Helpers ----

    private class InMemoryFaceRepo : FaceProfileRepository {
        private val _profiles = MutableStateFlow<List<FaceProfile>>(emptyList())
        override val profiles: StateFlow<List<FaceProfile>> = _profiles

        override fun enrollProfile(name: String, embeddings: List<FloatArray>): FaceProfile {
            val profile = FaceProfile(UUID.randomUUID().toString(), name, embeddings)
            _profiles.value = _profiles.value.filterNot { it.name.equals(name, ignoreCase = true) } + profile
            return profile
        }

        override fun deleteProfile(id: String) {
            _profiles.value = _profiles.value.filterNot { it.id == id }
        }

        override fun clearAll() {
            _profiles.value = emptyList()
        }

        override fun match(descriptor: FloatArray): RecognizedFace =
            FaceProfileMatcher.match(descriptor, _profiles.value)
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

    private fun buildSyntheticFaceLandmarks(
        dx: Float,
        dy: Float,
        scale: Float,
        noseScale: Float,
        jawScale: Float
    ): List<FaceLandmark3D> {
        val pts = MutableList(478) { FaceLandmark3D(0.5f + dx, 0.5f + dy, 0f) }
        fun p(x: Float, y: Float, z: Float = 0f) = FaceLandmark3D(0.5f + (x - 0.5f) * scale + dx, 0.5f + (y - 0.5f) * scale + dy, z * scale)

        pts[33] = p(0.42f, 0.42f, 0.01f)   // LEFT_EYE_OUTER
        pts[133] = p(0.46f, 0.42f, 0.00f)  // LEFT_EYE_INNER
        pts[362] = p(0.54f, 0.42f, 0.00f)  // RIGHT_EYE_INNER
        pts[263] = p(0.58f, 0.42f, 0.01f)  // RIGHT_EYE_OUTER

        pts[10] = p(0.50f, 0.25f, 0.02f)   // FOREHEAD_TOP
        pts[168] = p(0.50f, 0.41f, -0.01f) // NASAL_ROOT
        pts[6] = p(0.50f, 0.45f, -0.02f)   // NASAL_BRIDGE
        pts[1] = p(0.50f, 0.41f + 0.11f * noseScale, -0.05f * noseScale) // NOSE_TIP
        pts[94] = p(0.50f, 0.41f + 0.13f * noseScale, -0.02f)            // SUBNASALE
        pts[98] = p(0.50f - 0.04f * noseScale, 0.52f, -0.01f)           // LEFT_NOSE_WING
        pts[327] = p(0.50f + 0.04f * noseScale, 0.52f, -0.01f)          // RIGHT_NOSE_WING

        pts[105] = p(0.43f, 0.36f, 0f)     // LEFT_BROW_MID
        pts[334] = p(0.57f, 0.36f, 0f)     // RIGHT_BROW_MID
        pts[234] = p(0.50f - 0.14f * jawScale, 0.48f, 0.04f) // LEFT_CHEEK
        pts[454] = p(0.50f + 0.14f * jawScale, 0.48f, 0.04f) // RIGHT_CHEEK
        pts[123] = p(0.50f - 0.11f * jawScale, 0.50f, 0.02f) // LEFT_CHEEK_UPPER
        pts[352] = p(0.50f + 0.11f * jawScale, 0.50f, 0.02f) // RIGHT_CHEEK_UPPER
        pts[172] = p(0.50f - 0.10f * jawScale, 0.62f, 0.03f) // LEFT_JAW
        pts[397] = p(0.50f + 0.10f * jawScale, 0.62f, 0.03f) // RIGHT_JAW
        pts[152] = p(0.50f, 0.68f + 0.06f * (jawScale - 1f), 0.01f) // CHIN_TIP
        return pts
    }

    private fun buildThumbsHand(up: Boolean): HandDetectionData {
        val pts = MutableList(21) { HandLandmarkPoint(0.50f, 0.50f) }
        pts[0] = HandLandmarkPoint(0.50f, 0.55f)
        pts[5] = HandLandmarkPoint(0.56f, 0.50f)
        pts[9] = HandLandmarkPoint(0.56f, 0.54f)
        pts[13] = HandLandmarkPoint(0.56f, 0.58f)
        pts[17] = HandLandmarkPoint(0.56f, 0.62f)
        // Curl 4 fingers
        for (base in listOf(5, 9, 13, 17)) {
            pts[base + 1] = HandLandmarkPoint(0.53f, pts[base].y)
            pts[base + 2] = HandLandmarkPoint(0.51f, pts[base].y)
            pts[base + 3] = HandLandmarkPoint(0.50f, pts[base].y)
        }
        pts[1] = HandLandmarkPoint(0.52f, 0.52f)
        pts[2] = HandLandmarkPoint(0.50f, 0.48f)
        val dir = if (up) -1f else 1f
        pts[3] = HandLandmarkPoint(0.50f, 0.48f + dir * 0.06f)
        pts[4] = HandLandmarkPoint(0.50f, 0.48f + dir * 0.12f)
        return HandDetectionData(
            handIndex = 0,
            handedness = Handedness.RIGHT,
            confidence = 0.95f,
            landmarks = pts,
            fingers = FingerStates(thumb = true, index = false, middle = false, ring = false, pinky = false)
        )
    }

    private fun buildOkHand(): HandDetectionData {
        val pts = MutableList(21) { HandLandmarkPoint(0.50f, 0.60f) }
        pts[0] = HandLandmarkPoint(0.50f, 0.72f)
        pts[9] = HandLandmarkPoint(0.50f, 0.54f)
        pts[2] = HandLandmarkPoint(0.45f, 0.62f)
        pts[4] = HandLandmarkPoint(0.46f, 0.51f) // pinching with index tip
        pts[5] = HandLandmarkPoint(0.46f, 0.55f)
        pts[8] = HandLandmarkPoint(0.47f, 0.51f)
        pts[12] = HandLandmarkPoint(0.51f, 0.34f)
        pts[16] = HandLandmarkPoint(0.56f, 0.36f)
        pts[20] = HandLandmarkPoint(0.61f, 0.39f)
        return HandDetectionData(
            handIndex = 0,
            handedness = Handedness.RIGHT,
            confidence = 0.95f,
            landmarks = pts,
            fingers = FingerStates(thumb = true, index = false, middle = true, ring = true, pinky = true)
        )
    }

    private fun buildShakaHand(dx: Float, dy: Float, scale: Float): HandDetectionData {
        fun pt(x: Float, y: Float) = HandLandmarkPoint(0.5f + (x - 0.5f) * scale + dx, 0.5f + (y - 0.5f) * scale + dy)
        val pts = MutableList(21) { pt(0.50f, 0.58f) }
        pts[0] = pt(0.50f, 0.74f)
        pts[1] = pt(0.43f, 0.68f); pts[2] = pt(0.38f, 0.61f); pts[3] = pt(0.33f, 0.55f); pts[4] = pt(0.29f, 0.50f)
        pts[5] = pt(0.45f, 0.56f); pts[6] = pt(0.46f, 0.59f); pts[7] = pt(0.47f, 0.62f); pts[8] = pt(0.47f, 0.64f)
        pts[9] = pt(0.50f, 0.56f); pts[10] = pt(0.50f, 0.60f); pts[11] = pt(0.50f, 0.63f); pts[12] = pt(0.50f, 0.65f)
        pts[13] = pt(0.54f, 0.57f); pts[14] = pt(0.54f, 0.61f); pts[15] = pt(0.54f, 0.64f); pts[16] = pt(0.54f, 0.66f)
        pts[17] = pt(0.59f, 0.58f); pts[18] = pt(0.63f, 0.52f); pts[19] = pt(0.67f, 0.46f); pts[20] = pt(0.71f, 0.41f)
        return HandDetectionData(
            handIndex = 0,
            handedness = Handedness.RIGHT,
            confidence = 0.94f,
            landmarks = pts,
            fingers = FingerStates(thumb = true, index = false, middle = false, ring = false, pinky = true)
        )
    }

    private fun buildHeartHands(): List<HandDetectionData> {
        val leftPts = MutableList(21) { HandLandmarkPoint(0.35f, 0.55f) }
        leftPts[0] = HandLandmarkPoint(0.32f, 0.62f)
        leftPts[9] = HandLandmarkPoint(0.42f, 0.54f)
        leftPts[8] = HandLandmarkPoint(0.49f, 0.42f) // top arch touches right index
        leftPts[4] = HandLandmarkPoint(0.49f, 0.56f) // bottom point touches right thumb below

        val rightPts = MutableList(21) { HandLandmarkPoint(0.65f, 0.55f) }
        rightPts[0] = HandLandmarkPoint(0.68f, 0.62f)
        rightPts[9] = HandLandmarkPoint(0.58f, 0.54f)
        rightPts[8] = HandLandmarkPoint(0.51f, 0.42f)
        rightPts[4] = HandLandmarkPoint(0.51f, 0.56f)

        return listOf(
            HandDetectionData(0, Handedness.LEFT, 0.95f, leftPts, fingers = FingerStates(index = true)),
            HandDetectionData(1, Handedness.RIGHT, 0.95f, rightPts, fingers = FingerStates(index = true))
        )
    }

    private fun buildCrossHands(): List<HandDetectionData> {
        val leftPts = MutableList(21) { HandLandmarkPoint(0.50f, 0.50f) }
        leftPts[0] = HandLandmarkPoint(0.42f, 0.64f)
        leftPts[5] = HandLandmarkPoint(0.44f, 0.58f)
        leftPts[8] = HandLandmarkPoint(0.58f, 0.42f)
        leftPts[9] = HandLandmarkPoint(0.50f, 0.52f)
        leftPts[12] = HandLandmarkPoint(0.58f, 0.44f)

        val rightPts = MutableList(21) { HandLandmarkPoint(0.50f, 0.50f) }
        rightPts[0] = HandLandmarkPoint(0.58f, 0.64f)
        rightPts[5] = HandLandmarkPoint(0.56f, 0.58f)
        rightPts[8] = HandLandmarkPoint(0.42f, 0.42f)
        rightPts[9] = HandLandmarkPoint(0.50f, 0.52f)
        rightPts[12] = HandLandmarkPoint(0.42f, 0.44f)

        return listOf(
            HandDetectionData(0, Handedness.LEFT, 0.95f, leftPts, fingers = FingerStates(index = true)),
            HandDetectionData(1, Handedness.RIGHT, 0.95f, rightPts, fingers = FingerStates(index = true))
        )
    }
}
