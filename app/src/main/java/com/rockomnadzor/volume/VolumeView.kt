package com.rockomnadzor.volume

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.min

/**
 * Ползунок у края: сначала широкий, потом сжимается в тонкую полоску и уезжает.
 * Долгое нажатие открывает по центру три ползунка: медиа, звонок, будильник.
 */
@SuppressLint("ViewConstructor")
class VolumeView(
    private val service: VolumeService,
    private val prefs: Prefs,
    private val audio: AudioManager,
    val params: WindowManager.LayoutParams,
    private val gone: () -> Unit,
) : View(service) {
    private class Bar(val stream: Int, val title: String) {
        val box = RectF()
        var shown = 0f
    }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val font = Typeface.createFromAsset(context.assets, "fonts/inter.ttf")
    private val clip = Path()
    private val onLeft get() = prefs.store.getBoolean("left", false)
    private val screenH get() = resources.displayMetrics.heightPixels

    private val small = Bar(service.stream(), "")
    private val bars = listOf(
        Bar(AudioManager.STREAM_MUSIC, "Медиа"),
        Bar(AudioManager.STREAM_RING, "Звонок"),
        Bar(AudioManager.STREAM_ALARM, "Будильник"),
    )
    private var expanded = false
    private var slide = 0f
    private var wide = 1f
    private var leaving = false
    private var narrowAt = 0L
    private var frame = 0L

    private var dragging: Bar? = null
    private var downY = 0f
    private var startValue = 0f
    private var moved = false

    private val length get() = min(prefs.number("length", 180) * d, screenH * 0.6f)

    private val narrow = Runnable { narrowAt = 0L; animateNow() }
    private val leave = Runnable { leaving = true; animateNow() }
    private val longPress = Runnable {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        expand()
    }

    init {
        small.shown = level(small.stream)
    }

    private fun minimum(stream: Int) =
        if (android.os.Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0

    private fun level(stream: Int): Float {
        val max = audio.getStreamMaxVolume(stream)
        val low = minimum(stream)
        return (audio.getStreamVolume(stream) - low).toFloat() / (max - low).coerceAtLeast(1)
    }

    private fun setLevel(stream: Int, value: Float) {
        val max = audio.getStreamMaxVolume(stream)
        val low = minimum(stream)
        // в режиме «Не беспокоить» система может запретить менять звонок
        runCatching { audio.setStreamVolume(stream, low + (value * (max - low) + 0.5f).toInt(), 0) }
    }

    /** Окно у края экрана, ровно под ползунок: остальной экран остаётся доступен. */
    fun compact() {
        expanded = false
        params.width = (72 * d).toInt()
        params.height = (length + 24 * d).toInt()
        params.gravity = android.view.Gravity.TOP or
            if (onLeft) android.view.Gravity.LEFT else android.view.Gravity.RIGHT
        params.x = 0
        params.y = (screenH * prefs.number("y", 18) / 100f).toInt().coerceIn(0, maxOf(0, screenH - params.height))
    }

    private fun expand() {
        expanded = true
        dragging = null
        bars.forEach { it.shown = level(it.stream) }
        params.width = WindowManager.LayoutParams.MATCH_PARENT
        params.height = WindowManager.LayoutParams.MATCH_PARENT
        params.x = 0
        params.y = 0
        service.update()
        removeCallbacks(narrow)
        keep(5000)
        animateNow()
    }

    private fun keep(time: Long) {
        removeCallbacks(leave)
        postDelayed(leave, time)
    }

    /** Нажали кнопку громкости. */
    fun wake() {
        leaving = false
        narrowAt = 1L
        removeCallbacks(narrow)
        postDelayed(narrow, 1100)
        keep(if (expanded) 5000 else 2400)
        sync()
    }

    fun sync() = animateNow()

    private fun animateNow() {
        if (frame == 0L) frame = System.nanoTime()
        postInvalidateOnAnimation()
    }

    private fun advance(): Boolean {
        val now = System.nanoTime()
        val dt = min((now - frame) / 1e9f, 0.05f)
        frame = now
        var moving = false
        fun ease(value: Float, target: Float, speed: Float): Float {
            val next = value + (target - value) * min(1f, dt * speed)
            if (abs(target - next) < 0.002f) return target
            moving = true
            return next
        }
        slide = ease(slide, if (leaving) 0f else 1f, 14f)
        wide = ease(wide, if (narrowAt != 0L || dragging != null) 1f else 0f, 12f)
        small.shown = ease(small.shown, level(small.stream), 20f)
        if (expanded) bars.forEach { it.shown = ease(it.shown, level(it.stream), 20f) }
        return moving
    }

    override fun onDraw(canvas: Canvas) {
        val moving = advance()
        if (expanded) drawBig(canvas) else drawSmall(canvas)
        if (moving) postInvalidateOnAnimation()
        else {
            frame = 0L
            if (leaving && slide == 0f) post { if (leaving) gone() }
        }
    }

    private fun drawSmall(canvas: Canvas) {
        val width = (8 + 38 * wide) * d
        val margin = (6 + 4 * wide) * d
        // при появлении и уходе выезжает из-за края
        val offset = (1 - slide) * (width + margin)
        val x = if (onLeft) margin - offset else this.width - margin - width + offset
        small.box.set(x, 12 * d, x + width, 12 * d + length)
        capsule(canvas, small, (255 * slide).toInt(), if (wide > 0.6f) (wide - 0.6f) / 0.4f else 0f)
    }

    private fun drawBig(canvas: Canvas) {
        canvas.drawColor(((0x99 * slide).toInt() shl 24))
        val w = 68 * d
        val gap = 24 * d
        val h = min(230 * d, height * 0.62f)
        val start = (width - 3 * w - 2 * gap) / 2
        val top = (height - h) / 2 - 10 * d
        bars.forEachIndexed { i, bar ->
            val x = start + i * (w + gap)
            bar.box.set(x, top, x + w, top + h)
            capsule(canvas, bar, (255 * slide).toInt(), 1f)
            paint.style = Paint.Style.FILL
            paint.typeface = font
            paint.textSize = 13 * d
            paint.textAlign = Paint.Align.CENTER
            paint.color = -1
            paint.alpha = (255 * slide).toInt()
            canvas.drawText(bar.title, bar.box.centerX(), bar.box.bottom + 26 * d, paint)
        }
    }

    /** Стеклянная капсула с белым заполнением. */
    private fun capsule(canvas: Canvas, bar: Bar, alpha: Int, iconAlpha: Float) {
        val box = bar.box
        val radius = min(box.width() / 2, 24 * d)
        val layer = canvas.saveLayerAlpha(box.left - d, box.top - d, box.right + d, box.bottom + d, alpha)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0xB3303034.toInt()
        canvas.drawRoundRect(box, radius, radius, paint)
        val save = canvas.save()
        clip.reset()
        clip.addRoundRect(box, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.color = 0xF2FFFFFF.toInt()
        val edge = box.bottom - box.height() * bar.shown
        canvas.drawRect(box.left, edge, box.right, box.bottom, paint)
        if (iconAlpha > 0f) {
            val y = box.bottom - 30 * d
            val color = if (edge < y) 0xFF5A5A60.toInt() else -1
            val faded = (color and 0x00FFFFFF) or ((255 * iconAlpha).toInt() shl 24)
            icon(canvas, bar, box.centerX(), y, faded)
        }
        canvas.restoreToCount(save)
        // блик по кромке
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d
        paint.color = -1
        paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(0x99FFFFFF.toInt(), 0x18FFFFFF, 0x10FFFFFF, 0x70FFFFFF),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.shader = null
        canvas.restoreToCount(layer)
    }

    private fun icon(canvas: Canvas, bar: Bar, x: Float, y: Float, color: Int) {
        paint.shader = null
        paint.color = color
        paint.strokeWidth = 2 * d
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        when (bar.stream) {
            AudioManager.STREAM_RING -> {
                paint.style = Paint.Style.FILL
                val bell = Path().apply {
                    moveTo(x - 10 * d, y + 6 * d)
                    quadTo(x - 7 * d, y + 3 * d, x - 7 * d, y - 2 * d)
                    cubicTo(x - 7 * d, y - 13 * d, x + 7 * d, y - 13 * d, x + 7 * d, y - 2 * d)
                    quadTo(x + 7 * d, y + 3 * d, x + 10 * d, y + 6 * d)
                    close()
                }
                canvas.drawPath(bell, paint)
                canvas.drawCircle(x, y + 9 * d, 2.5f * d, paint)
            }
            AudioManager.STREAM_ALARM -> {
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(x, y, 9 * d, paint)
                canvas.drawLine(x, y, x, y - 5 * d, paint)
                canvas.drawLine(x, y, x + 4 * d, y, paint)
                canvas.drawLine(x - 11 * d, y - 7 * d, x - 7 * d, y - 11 * d, paint)
                canvas.drawLine(x + 11 * d, y - 7 * d, x + 7 * d, y - 11 * d, paint)
            }
            else -> speaker(canvas, x, y, bar.shown)
        }
    }

    private fun speaker(canvas: Canvas, x: Float, y: Float, value: Float) {
        paint.style = Paint.Style.FILL_AND_STROKE
        val body = Path().apply {
            moveTo(x - 11 * d, y - 4 * d)
            lineTo(x - 7 * d, y - 4 * d)
            lineTo(x - 1 * d, y - 9 * d)
            lineTo(x - 1 * d, y + 9 * d)
            lineTo(x - 7 * d, y + 4 * d)
            lineTo(x - 11 * d, y + 4 * d)
            close()
        }
        canvas.drawPath(body, paint)
        paint.style = Paint.Style.STROKE
        if (value == 0f) {
            canvas.drawLine(x + 3 * d, y - 4 * d, x + 11 * d, y + 4 * d, paint)
            canvas.drawLine(x + 11 * d, y - 4 * d, x + 3 * d, y + 4 * d, paint)
            return
        }
        // чем громче, тем больше волн
        for (i in 0 until 3) {
            if (i > 0 && value < i / 3f) break
            val r = (4 + i * 4) * d
            canvas.drawArc(x - 1 * d - r, y - r, x - 1 * d + r, y + r, -42f, 84f, false, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val slop = 10 * d
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                moved = false
                val bar = if (expanded) {
                    bars.firstOrNull { it.box.contains(event.x, event.y) }
                } else small
                if (bar == null) {
                    // касание мимо ползунков закрывает большую панель
                    leaving = true
                    animateNow()
                    return true
                }
                dragging = bar
                leaving = false
                startValue = level(bar.stream)
                removeCallbacks(leave)
                removeCallbacks(narrow)
                if (!expanded) postDelayed(longPress, 400)
                animateNow()
            }
            MotionEvent.ACTION_MOVE -> {
                val bar = dragging ?: return true
                if (abs(event.y - downY) > slop) {
                    moved = true
                    removeCallbacks(longPress)
                }
                if (moved) {
                    val value = (startValue + (downY - event.y) / bar.box.height()).coerceIn(0f, 1f)
                    setLevel(bar.stream, value)
                    bar.shown = value
                    animateNow()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging != null) {
                    dragging = null
                    narrowAt = 1L
                    postDelayed(narrow, 900)
                    keep(if (expanded) 3000 else 2000)
                    animateNow()
                }
            }
        }
        return true
    }
}
