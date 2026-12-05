package com.playtranslate.regions

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.playtranslate.R
import com.playtranslate.overlay.Sides
import com.playtranslate.ui.RegionDragView
import kotlin.math.roundToInt

internal class LiveRegionEditor(
    context: Context,
    private val store: LiveRegionStore,
    private val displayId: Int,
    selectedId: String?,
    onEditSingleCapture: () -> Unit,
    onDone: () -> Unit,
) : FrameLayout(context) {
    private var regions = store.onDisplay(displayId)
    private var selectedId = selectedId ?: regions.firstOrNull()?.id
    private var editingOutput = false
    private var draft: RegionBounds? = null
    private var safeInsets = Sides.NONE
    private val drag = RegionDragView(context)
    private val outline = Outlines(context)
    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(0xEE202124.toInt())
    }
    private val settings = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        addView(drag, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(outline, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))
        val bar = LinearLayout(context)
        bar.addView(button(R.string.live_region_add) { add() })
        bar.addView(button(R.string.live_region_done, onDone))
        bar.addView(button(R.string.live_region_single_capture, onEditSingleCapture))
        controls.addView(scroll(bar))
        controls.addView(settings)
        drag.onRegionChanged = { region ->
            draft = RegionBounds(region.leftFraction, region.topFraction, region.rightFraction, region.bottomFraction)
            outline.invalidate()
        }
        drag.onDragEnd = {
            val bounds = draft
            draft = null
            if (bounds != null) change(rebuild = false) {
                if (editingOutput) it.copy(output = bounds) else it.copy(capture = bounds)
            }
        }
        rebuild()
    }

    fun setSafeInsets(insets: Sides) {
        safeInsets = insets
        positionControls()
    }

    private fun positionControls() {
        val atBottom = (selected()?.let(::bounds)?.top ?: 0f) < 0.5f
        val params = controls.layoutParams as LayoutParams
        val gravity = if (atBottom) Gravity.BOTTOM else Gravity.TOP
        if (params.gravity != gravity) {
            params.gravity = gravity
            controls.layoutParams = params
        }
        controls.setPadding(safeInsets.left, if (atBottom) 0 else safeInsets.top,
            safeInsets.right, if (atBottom) safeInsets.bottom else 0)
    }

    private fun selected() = regions.firstOrNull { it.id == selectedId }

    private fun add() {
        selectedId = store.add(displayId).id
        editingOutput = false
        rebuild()
    }

    private fun change(rebuild: Boolean = true, transform: (LiveRegion) -> LiveRegion) {
        selected()?.let { store.update(transform(it)) }
        if (rebuild) rebuild() else {
            regions = store.onDisplay(displayId)
            outline.invalidate()
        }
    }

    private fun rebuild() {
        regions = store.onDisplay(displayId)
        val selection = selected()
        val bounds = selection?.let(::bounds)
        drag.visibility = if (selection != null && !selection.locked) VISIBLE else INVISIBLE
        bounds?.let { drag.setRegion(it.top, it.bottom, it.left, it.right) }
        outline.invalidate()
        positionControls()
        settings.removeAllViews()

        val choices = LinearLayout(context)
        regions.forEachIndexed { index, region ->
            val label = context.getString(R.string.live_region_number, index + 1)
            choices.addView(Button(context).apply {
                text = label
                isEnabled = region.id != selectedId
                setOnClickListener { selectedId = region.id; rebuild() }
            })
        }
        settings.addView(scroll(choices))
        if (selection == null) return

        val actions = LinearLayout(context)
        actions.addView(button(if (editingOutput) R.string.live_region_edit_capture else R.string.live_region_edit_output) {
            editingOutput = !editingOutput
            rebuild()
        })
        actions.addView(button(if (selection.locked) R.string.live_region_unlock else R.string.live_region_lock) {
            change { it.copy(locked = !it.locked) }
        })
        actions.addView(button(if (selection.hidden) R.string.live_region_show else R.string.live_region_hide) {
            change { it.copy(hidden = !it.hidden) }
        })
        actions.addView(button(R.string.live_region_delete) {
            store.delete(selection.id)
            selectedId = store.onDisplay(displayId).firstOrNull()?.id
            rebuild()
        }.apply { isEnabled = !selection.locked })
        actions.addView(button(fontLabel(selection.font)) {
            change { it.copy(font = RegionFont.entries[(it.font.ordinal + 1) % RegionFont.entries.size]) }
        })
        actions.addView(button(if (selection.bold) R.string.live_region_regular else R.string.live_region_bold) {
            change { it.copy(bold = !it.bold) }
        })
        actions.addView(slider(R.string.live_region_text_size, selection.textSp, 10, 72) { sp ->
            change(rebuild = false) { it.copy(textSp = sp) }
        })
        actions.addView(slider(R.string.live_region_opacity, selection.opacity, 10, 100) { opacity ->
            change(rebuild = false) { it.copy(opacity = opacity) }
        })
        settings.addView(scroll(actions))
    }

    private fun bounds(region: LiveRegion) = if (editingOutput) region.output else region.capture

    private fun fontLabel(font: RegionFont) = when (font) {
        RegionFont.SANS -> R.string.live_region_font_sans
        RegionFont.SERIF -> R.string.live_region_font_serif
        RegionFont.MONO -> R.string.live_region_font_mono
    }

    private fun button(label: Int, onClick: () -> Unit) = Button(context).apply {
        setText(label)
        setOnClickListener { onClick() }
    }

    private fun scroll(row: LinearLayout) = HorizontalScrollView(context).apply {
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    private fun slider(labelId: Int, value: Int, min: Int, max: Int, save: (Int) -> Unit) =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val label = TextView(context).apply {
                setTextColor(Color.WHITE)
                text = context.getString(labelId, value)
            }
            addView(label)
            addView(SeekBar(context).apply {
                this.max = max - min
                progress = value - min
                contentDescription = label.text
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        label.text = context.getString(labelId, progress + min)
                        bar.contentDescription = label.text
                        if (fromUser) save(progress + min)
                    }
                })
            }, LinearLayout.LayoutParams((130 * resources.displayMetrics.density).roundToInt(), LayoutParams.WRAP_CONTENT))
        }

    private inner class Outlines(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            if (width == 0 || height == 0) return
            regions.forEachIndexed { index, region ->
                val selected = region.id == selectedId
                val box = (if (selected) draft ?: bounds(region) else bounds(region)).pixels(width, height)
                val density = resources.displayMetrics.density
                paint.color = when {
                    selected -> 0xFF80CBC4.toInt()
                    region.hidden -> 0xFFBDBDBD.toInt()
                    else -> Color.WHITE
                }
                paint.strokeWidth = 2 * density
                paint.style = Paint.Style.STROKE
                canvas.drawRect(box, paint)
                paint.style = Paint.Style.FILL
                paint.textSize = 14 * density
                canvas.drawText((index + 1).toString(), box.left + 8 * density,
                    (box.top + 18 * density).coerceAtMost(box.bottom.toFloat()), paint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            // The active box's handles must receive the entire drag sequence.
            if (event.action != MotionEvent.ACTION_DOWN || width == 0 || height == 0) return false
            val x = event.x.toInt()
            val y = event.y.toInt()
            val handleSlop = (25 * resources.displayMetrics.density).roundToInt()
            if (selected()?.let { !it.locked && bounds(it).pixels(width, height).apply {
                    inset(-handleSlop, -handleSlop)
                }.contains(x, y) } == true) return false
            val hit = regions.lastOrNull { bounds(it).pixels(width, height).contains(x, y) } ?: return false
            selectedId = hit.id
            rebuild()
            return true
        }
    }
}

internal class LiveRegionResults(context: Context) : FrameLayout(context) {
    private var results: List<Pair<LiveRegion, String>> = emptyList()
    private val labels = mutableMapOf<String, TextView>()

    fun update(next: List<Pair<LiveRegion, String>>) {
        if (results == next) return
        val previous = results.associateBy { it.first.id }
        val ids = next.mapTo(mutableSetOf()) { it.first.id }
        for (id in labels.keys.toList()) {
            if (id !in ids) labels.remove(id)?.let(::removeView)
        }
        for ((region, content) in next) {
            if (previous[region.id] == (region to content)) continue
            val label = labels.getOrPut(region.id) {
                TextView(context).apply {
                    gravity = Gravity.CENTER
                    textDirection = TEXT_DIRECTION_FIRST_STRONG
                    setTextColor(Color.WHITE)
                    val pad = (4 * resources.displayMetrics.density).roundToInt()
                    setPadding(pad, pad, pad, pad)
                    addView(this)
                }
            }
            label.text = content
            label.textSize = region.textSp.toFloat()
            label.typeface = Typeface.create(
                when (region.font) {
                    RegionFont.SANS -> "sans-serif"
                    RegionFont.SERIF -> "serif"
                    RegionFont.MONO -> "monospace"
                },
                if (region.bold) Typeface.BOLD else Typeface.NORMAL,
            )
            label.alpha = region.opacity / 100f
            label.background = GradientDrawable().apply {
                setColor(0xE51B1B1B.toInt())
                cornerRadius = 4 * resources.displayMetrics.density
            }
        }
        results = next
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        if (width == 0 || height == 0) return
        for ((region, _) in results) {
            val rect = region.output.pixels(width, height)
            labels.getValue(region.id).measure(
                MeasureSpec.makeMeasureSpec(rect.width(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rect.height(), MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (width == 0 || height == 0) return
        for ((region, _) in results) {
            val rect = region.output.pixels(width, height)
            labels.getValue(region.id).layout(rect.left, rect.top, rect.right, rect.bottom)
        }
    }
}
