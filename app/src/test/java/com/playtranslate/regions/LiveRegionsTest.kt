package com.playtranslate.regions

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveRegionsTest {
    @Test
    fun threeRegionsPersistAndResizingOneDoesNotModifyTheOthers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("live_translation_regions", Context.MODE_PRIVATE).edit().clear().commit()
        val store = LiveRegionStore(context)
        val dialogue = store.add(0)
        val instructions = store.add(0)
        val messages = store.add(0)
        val edited = instructions.copy(
            capture = RegionBounds(0.1f, 0.25f, 0.8f, 0.44f),
            output = RegionBounds(0.2f, 0.6f, 0.9f, 0.8f),
            font = RegionFont.SERIF,
            textSp = 26,
            bold = true,
            opacity = 60,
            hidden = true,
            locked = true,
        )
        store.update(edited)

        val reopened = LiveRegionStore(context)
        assertEquals(listOf(dialogue, edited, messages), reopened.onDisplay(0))
        assertTrue(reopened.onDisplay(1).isEmpty())
        reopened.delete(messages.id)
        assertEquals(listOf(dialogue, edited), LiveRegionStore(context).onDisplay(0))
    }

    @Test
    fun oneFrameFeedsAllRegionsAndSlowDialogueDoesNotDelayOtherUpdates() = runBlocking {
        val dialogue = LiveRegion("dialogue", 0, RegionBounds(0f, 0f, 1f, 0.33f), RegionBounds(0f, 0f, 1f, 0.33f))
        val instructions = LiveRegion("instructions", 0, RegionBounds(0f, 0.33f, 1f, 0.66f), RegionBounds(0f, 0.33f, 1f, 0.66f))
        val messages = LiveRegion("messages", 0, RegionBounds(0f, 0.66f, 1f, 1f), RegionBounds(0f, 0.66f, 1f, 1f))
        val regions = listOf(dialogue, instructions, messages)
        val slowDialogue = CompletableDeferred<Unit>()
        var reads = 0
        val processor = RegionFrameProcessor(read = {
            reads++
            val color = it.getPixel(0, 0)
            if (color == Color.RED) slowDialogue.await()
            color.toString()
        }, changed = {})

        fun submit(vararg colors: Int) {
            val pixels = IntArray(90) { colors[it / 30] }
            val frame = Bitmap.createBitmap(pixels, 3, 30, Bitmap.Config.ARGB_8888)
            try {
                processor.offer(this, frame, regions)
            } finally {
                frame.recycle()
            }
        }

        try {
            submit(Color.RED, Color.GREEN, Color.BLUE)
            assertEquals(3, reads)
            assertEquals("", processor.result(dialogue.id))
            assertEquals(Color.GREEN.toString(), processor.result(instructions.id))
            assertEquals(Color.BLUE.toString(), processor.result(messages.id))
            submit(Color.RED, Color.YELLOW, Color.CYAN)
            assertEquals(5, reads)
            assertEquals(Color.YELLOW.toString(), processor.result(instructions.id))
            assertEquals(Color.CYAN.toString(), processor.result(messages.id))
            slowDialogue.complete(Unit)
            kotlinx.coroutines.yield()
            assertEquals(Color.RED.toString(), processor.result(dialogue.id))
            submit(Color.MAGENTA, Color.YELLOW, Color.CYAN)
            assertEquals(6, reads)
            assertEquals(Color.MAGENTA.toString(), processor.result(dialogue.id))

            val resized = instructions.copy(capture = RegionBounds(0f, 0.33f, 0.75f, 0.66f))
            processor.retain(listOf(dialogue, resized, messages))
            assertEquals("", processor.result(instructions.id))
            assertEquals(Color.MAGENTA.toString(), processor.result(dialogue.id))
            assertEquals(Color.CYAN.toString(), processor.result(messages.id))
        } finally {
            processor.clear()
        }
    }
}
