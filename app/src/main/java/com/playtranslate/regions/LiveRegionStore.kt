package com.playtranslate.regions

import android.content.Context
import android.graphics.Rect
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.roundToInt

@Serializable
internal data class RegionBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun pixels(width: Int, height: Int): Rect {
        val x = (left * width).roundToInt().coerceIn(0, width - 1)
        val y = (top * height).roundToInt().coerceIn(0, height - 1)
        return Rect(x, y, (right * width).roundToInt().coerceIn(x + 1, width),
            (bottom * height).roundToInt().coerceIn(y + 1, height))
    }
}

@Serializable
internal enum class RegionFont { SANS, SERIF, MONO }

@Serializable
internal data class LiveRegion(
    val id: String,
    val displayId: Int,
    val capture: RegionBounds,
    val output: RegionBounds,
    val font: RegionFont = RegionFont.SANS,
    val textSp: Int = 18,
    val bold: Boolean = false,
    val opacity: Int = 85,
    val hidden: Boolean = false,
    val locked: Boolean = false,
)

/** Written on the main thread by the region editor. A single preference stores the complete configuration. */
internal class LiveRegionStore(context: Context) {
    private val prefs = context.getSharedPreferences("live_translation_regions", Context.MODE_PRIVATE)
    private var regions = prefs.getString("regions", null)?.let { saved ->
        runCatching { Json.decodeFromString<List<LiveRegion>>(saved) }.getOrNull()
    }.orEmpty()

    fun onDisplay(displayId: Int): List<LiveRegion> = regions.filter { it.displayId == displayId }

    fun add(displayId: Int): LiveRegion {
        val others = onDisplay(displayId)
        val bounds = (0 until 12).map { index ->
            val left = if (index < 6) 0.04f else 0.52f
            val top = 0.12f + (index % 6) * 0.14f
            RegionBounds(left, top, left + 0.44f, top + 0.12f)
        }.firstOrNull { candidate -> others.none { it.capture == candidate } }
            ?: RegionBounds(0.15f, 0.35f, 0.85f, 0.58f)
        return LiveRegion(UUID.randomUUID().toString(), displayId, bounds, bounds).also {
            save(regions + it)
        }
    }

    fun update(region: LiveRegion) {
        save(regions.map { if (it.id == region.id) region else it })
    }

    fun delete(id: String) {
        save(regions.filterNot { it.id == id })
    }

    private fun save(updated: List<LiveRegion>) {
        if (updated == regions) return
        prefs.edit().putString("regions", Json.encodeToString(updated)).apply()
        regions = updated
    }
}
