package com.deskbot.app.avatar.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.deskbot.app.avatar.engine.CustomPixelPack
import com.deskbot.app.avatar.engine.PixelSprites
import com.deskbot.app.avatar.engine.PixelStamp16x16
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Persistence and external pack loader for DeskBot's custom Phase 5 pixel-art stamps.
 */
interface CustomPixelPackRepository {
    val pack: StateFlow<CustomPixelPack>

    fun savePack(newPack: CustomPixelPack)
    fun setEnabled(enabled: Boolean)
    fun resetToDefault()
    fun tryImportExternalPngPack(): Boolean
}

object CustomPixelPackCodec {
    fun encodeToJson(pack: CustomPixelPack): String {
        return JSONObject()
            .put("version", 1)
            .put("enabled", pack.enabled)
            .put("symmetry", pack.useSymmetryForEyes)
            .put("leftEye", pack.leftEye.toJsonArray())
            .put("rightEye", pack.rightEye.toJsonArray())
            .put("mouth", pack.mouth.toJsonArray())
            .toString()
    }

    fun decodeFromJson(raw: String): CustomPixelPack? {
        if (raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val enabled = obj.optBoolean("enabled", false)
            val symmetry = obj.optBoolean("symmetry", true)
            val left = PixelStamp16x16.fromJsonArray(obj.optJSONArray("leftEye"))
                ?: PixelSprites.defaultCustomEyeLeft
            val right = PixelStamp16x16.fromJsonArray(obj.optJSONArray("rightEye"))
                ?: PixelSprites.defaultCustomEyeRight
            val mouth = PixelStamp16x16.fromJsonArray(obj.optJSONArray("mouth"))
                ?: PixelSprites.defaultCustomMouth
            CustomPixelPack(
                enabled = enabled,
                useSymmetryForEyes = symmetry,
                leftEye = left,
                rightEye = right,
                mouth = mouth
            )
        }.getOrNull()
    }

    /**
     * Converts a 16x16 ARGB bitmap into a [PixelStamp16x16] using brightness/alpha keys:
     * - Transparent or near-black -> CELL_EMPTY (0)
     * - Near-white high brightness -> CELL_HIGHLIGHT (2)
     * - Warm pink/red/orange hue -> CELL_ACCENT (3)
     * - Any other lit pixel -> CELL_PRIMARY (1)
     */
    fun bitmapToStamp16x16(bitmap: Bitmap): PixelStamp16x16? {
        val scaled = if (bitmap.width == 16 && bitmap.height == 16) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, 16, 16, false)
        }
        val cells = ArrayList<Int>(256)
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                val px = scaled.getPixel(x, y)
                val a = (px ushr 24) and 0xFF
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val luma = (r * 30 + g * 59 + b * 11) / 100
                val cell = when {
                    a < 64 || luma < 24 -> PixelStamp16x16.CELL_EMPTY
                    r > 225 && g > 225 && b > 225 -> PixelStamp16x16.CELL_HIGHLIGHT
                    r > g + 60 && r > b + 40 -> PixelStamp16x16.CELL_ACCENT
                    else -> PixelStamp16x16.CELL_PRIMARY
                }
                cells.add(cell)
            }
        }
        if (scaled !== bitmap) scaled.recycle()
        return PixelStamp16x16(cells)
    }
}

class JsonCustomPixelPackRepository(
    context: Context
) : CustomPixelPackRepository {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, PACK_FILE_NAME)
    private val externalDir = File(appContext.filesDir, EXTERNAL_PACK_DIR)

    private val _pack = MutableStateFlow(loadInitial())
    override val pack: StateFlow<CustomPixelPack> = _pack.asStateFlow()

    override fun savePack(newPack: CustomPixelPack) {
        _pack.value = newPack
        runCatching {
            file.writeText(CustomPixelPackCodec.encodeToJson(newPack))
            Log.i(TAG, "Saved CustomPixelPack (enabled=${newPack.enabled}, symmetry=${newPack.useSymmetryForEyes})")
        }.onFailure { err ->
            Log.e(TAG, "Failed writing $PACK_FILE_NAME", err)
        }
    }

    override fun setEnabled(enabled: Boolean) {
        savePack(_pack.value.copy(enabled = enabled))
    }

    override fun resetToDefault() {
        val reset = CustomPixelPack(
            enabled = false,
            useSymmetryForEyes = true,
            leftEye = PixelSprites.defaultCustomEyeLeft,
            rightEye = PixelSprites.defaultCustomEyeRight,
            mouth = PixelSprites.defaultCustomMouth
        )
        savePack(reset)
    }

    /**
     * Future-ready loader checking `filesDir/pixel_packs/{left_eye.png,right_eye.png,mouth.png}`
     * or `assets/pixel_packs/` so users can drop custom 16x16 sprites later.
     */
    override fun tryImportExternalPngPack(): Boolean {
        val left = loadExternalPng("left_eye.png") ?: return false
        val right = loadExternalPng("right_eye.png") ?: left.mirroredHorizontally()
        val mouth = loadExternalPng("mouth.png") ?: _pack.value.mouth
        savePack(
            _pack.value.copy(
                enabled = true,
                leftEye = left,
                rightEye = right,
                mouth = mouth
            )
        )
        return true
    }

    private fun loadExternalPng(name: String): PixelStamp16x16? {
        val localFile = File(externalDir, name)
        val bmp = if (localFile.exists()) {
            BitmapFactory.decodeFile(localFile.absolutePath)
        } else {
            runCatching {
                appContext.assets.open("$EXTERNAL_PACK_DIR/$name").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        } ?: return null
        return try {
            CustomPixelPackCodec.bitmapToStamp16x16(bmp)
        } finally {
            bmp.recycle()
        }
    }

    private fun loadInitial(): CustomPixelPack {
        if (!file.exists()) return CustomPixelPack()
        val raw = runCatching { file.readText() }.getOrNull().orEmpty()
        return CustomPixelPackCodec.decodeFromJson(raw) ?: CustomPixelPack()
    }

    companion object {
        private const val TAG = "DeskBotAvatar"
        private const val PACK_FILE_NAME = "deskbot_custom_pixel_pack.json"
        private const val EXTERNAL_PACK_DIR = "pixel_packs"
    }
}
