package com.playtranslate.regions

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Confined to the capture loop's dispatcher. At most one crop read per box is outstanding. */
internal class RegionFrameProcessor(
    private val read: suspend (Bitmap) -> String,
    private val changed: () -> Unit,
) {
    private class State(val bounds: RegionBounds) {
        var work: Job? = null
        var previous: Bitmap? = null
        var result: String = ""
    }

    private val states = mutableMapOf<String, State>()

    fun result(id: String): String = states[id]?.result.orEmpty()

    fun retain(regions: List<LiveRegion>) {
        val current = regions.associateBy { it.id }
        states.keys.filter { states.getValue(it).bounds != current[it]?.capture }.forEach(::remove)
    }

    fun isReady(regions: List<LiveRegion>): Boolean =
        regions.any { states[it.id]?.work?.isActive != true }

    fun offer(scope: CoroutineScope, frame: Bitmap, regions: List<LiveRegion>) {
        retain(regions)
        for (region in regions) {
            val state = states.getOrPut(region.id) { State(region.capture) }
            if (state.work?.isActive == true) continue
            val rect = region.capture.pixels(frame.width, frame.height)
            val crop = Bitmap.createBitmap(frame, rect.left, rect.top, rect.width(), rect.height())
            val pixels = if (crop === frame) frame.copy(Bitmap.Config.ARGB_8888, false) ?: continue else crop
            if (state.previous?.sameAs(pixels) == true) {
                pixels.recycle()
                continue
            }
            state.work = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var keepPixels = false
                try {
                    val result = read(pixels)
                    if (states[region.id] === state && isActive) {
                        state.previous?.recycle()
                        state.previous = pixels
                        keepPixels = true
                        state.result = result
                        changed()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("LiveRegionMode", "Region read failed: ${e.javaClass.simpleName}")
                } finally {
                    if (!keepPixels) pixels.recycle()
                }
            }
        }
    }

    private fun remove(id: String) {
        states.remove(id)?.let {
            it.work?.cancel()
            it.previous?.recycle()
        }
    }

    fun clear() = states.keys.toList().forEach(::remove)
}
