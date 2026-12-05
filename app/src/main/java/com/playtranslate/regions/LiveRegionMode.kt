package com.playtranslate.regions

import android.graphics.Bitmap
import android.util.Log
import com.playtranslate.CachedOverlayState
import com.playtranslate.CaptureService
import com.playtranslate.LiveMode
import com.playtranslate.OverlayFlavor
import com.playtranslate.Prefs
import com.playtranslate.TranslationCache
import com.playtranslate.capture.CaptureBackendResolver
import com.playtranslate.ocr.FrameReaders
import com.playtranslate.ocr.ReadRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One clean frame per display pass. Each box owns its own in-flight OCR/translation and result. */
internal class LiveRegionMode(
    private val service: CaptureService,
    private val displayId: Int,
) : LiveMode {
    override val flavor = OverlayFlavor.TRANSLATION

    private var loop: Job? = null
    private val prefs = Prefs(service)
    private val processor = RegionFrameProcessor(::read, ::paint)

    override fun start() = startAfter(0)

    private fun startAfter(settleMs: Long) {
        stop()
        loop = service.serviceScope.launch {
            delay(settleMs)
            service.awaitFirstCycleClear()
            var configuration = configuration()
            while (isActive) {
                val next = configuration()
                if (next != configuration) {
                    processor.clear()
                    configuration = next
                }
                val source = CaptureBackendResolver.liveCaptureSourceFor(displayId)
                val regions = service.liveRegions.onDisplay(displayId).filterNot { it.hidden }
                processor.retain(regions)
                if (source == null || source.contentVisible?.value == false || service.livePausedOn(displayId)) {
                    hide()
                    delay(100)
                    continue
                }
                paint()
                if (processor.isReady(regions)) {
                    try {
                        val frame = service.withFirstGrabCardBlink(displayId, source) {
                            source.requestClean(displayId)
                        }
                        if (frame != null) {
                            try {
                                if (!service.livePausedOn(displayId)) processor.offer(this, frame.bitmap, regions)
                            } finally {
                                frame.recycle()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("LiveRegionMode", "Capture failed: ${e.javaClass.simpleName}")
                    }
                }
                delay(maxOf(prefs.captureIntervalMs, source.minCaptureIntervalMs, 100))
            }
        }
    }

    private fun configuration() =
        Triple(prefs.sourceLangId, prefs.targetLang, TranslationCache.shared.configGeneration)

    private suspend fun read(bitmap: Bitmap): String {
        val language = prefs.sourceLangId
        val target = prefs.targetLang
        val generation = TranslationCache.shared.configGeneration
        val reading = FrameReaders.readerFor(language, deviceOnly = false).read(
            bitmap, ReadRequest(language, bitmap.width, target, FrameReaders.frameId("regions-$displayId"))
        )
        try {
            service.onRegionOcrComplete(displayId)
            val ocr = reading.ocr ?: return ""
            val groups = ocr.groups.map { it.text }.ifEmpty { listOf(ocr.fullText) }
            if (groups.all(String::isBlank)) return ""
            val results = service.translator.translateGroupsSeparately(groups, language, reading.translations)
            check(prefs.sourceLangId == language && prefs.targetLang == target &&
                TranslationCache.shared.configGeneration == generation)
            return results.joinToString("\n") { it.text }
        } finally {
            reading.translations?.cancel()
        }
    }

    private fun paint() {
        if (!service.livePausedOn(displayId) &&
            CaptureBackendResolver.liveCaptureSourceFor(displayId)?.contentVisible?.value != false
        ) {
            CaptureBackendResolver.activeOverlayUi?.showLiveRegions(displayId,
                service.liveRegions.onDisplay(displayId).mapNotNull { region ->
                    val text = processor.result(region.id)
                    if (region.hidden || text.isBlank()) null else region to text
                })
        }
    }

    private fun hide() {
        CaptureBackendResolver.activeOverlayUi?.hideLiveRegions(displayId)
    }

    override fun stop() {
        loop?.cancel()
        loop = null
        processor.clear()
        hide()
    }

    override fun refresh() = start()
    override fun onDisplayRotated() = startAfter(LiveMode.ROTATION_SETTLE_MS)
    override fun getCachedState(): CachedOverlayState? = null
}
