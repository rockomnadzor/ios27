package com.rockomnadzor.island

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

@SuppressLint("ViewConstructor")
class IslandView(
    context: Context,
    private val prefs: Prefs,
    private val windows: WindowManager,
    private val params: WindowManager.LayoutParams,
) : View(context) {
    private enum class Mode { HIDDEN, IDLE, MEDIA, LIVE, TORCH, ALERT, BIG_MEDIA, BIG_LIVE, BIG_NOTE }

    private class Spring(var value: Float, private val force: Float, soft: Float) {
        var target = value
        var speed = 0f
        private val brake = 2 * soft * sqrt(force)
        fun step(dt: Float) {
            speed += (target - value) * force * dt
            speed -= speed * brake * dt
            value += speed * dt
        }
        fun rest(): Boolean {
            if (abs(target - value) > 0.5f || abs(speed) > 8f) return false
            value = target
            speed = 0f
            return true
        }
    }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val font = Typeface.createFromAsset(context.assets, "fonts/inter.ttf")
    private val clip = Path()

    private var mode = Mode.HIDDEN
    private var second = false
    private var alert: Hub.Alert? = null
    private var expanded: Mode? = null
    private var dismissed = ""
    private var landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private val w = Spring(0f, 420f, 0.72f)
    private val h = Spring(0f, 420f, 0.8f)
    private var fade = 1f
    private var frame = 0L
    private var moving = false

    // место острова на экране
    private var centerX = 0f
    private var top = 0f
    private var baseW = 0f
    private var baseH = 0f
    private var screenW = 0f
    private var windowLeft = 0

    private val pill = RectF()
    private val bubble = RectF()
    private val prev = RectF()
    private val play = RectF()
    private val next = RectF()
    private val seek = RectF()

    private val endAlert = Runnable { alert = null; if (expanded == Mode.BIG_NOTE) expanded = null; refresh() }
    private val collapse = Runnable { expanded = null; refresh() }
    private val tick = Runnable { invalidate() }

    init {
        measureScreen()
        w.value = baseW
        h.value = baseH
    }

    private fun measureScreen() {
        var width = resources.displayMetrics.widthPixels
        var cutout: android.graphics.Rect? = null
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.maximumWindowMetrics
            width = metrics.bounds.width()
            cutout = metrics.windowInsets.displayCutout?.boundingRects?.firstOrNull { it.top < metrics.bounds.height() / 4 }
        } else {
            val size = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") windows.defaultDisplay.getRealMetrics(size)
            width = size.widthPixels
        }
        screenW = width.toFloat()
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        val bar = if (id != 0) resources.getDimensionPixelSize(id).toFloat() else 32 * d
        baseH = prefs.number("height", 33) * d
        baseW = prefs.number("width", 112) * d
        // камера по центру задаёт место; если она в углу или выреза нет, встаём посередине строки состояния
        val centered = cutout != null && abs(cutout.exactCenterX() - width / 2f) < 60 * d
        val middle = if (centered) cutout!!.exactCenterY() else bar / 2
        centerX = (if (centered) cutout!!.exactCenterX() else width / 2f) + prefs.number("x", 0) * d
        top = (middle - baseH / 2).coerceAtLeast(2 * d) + prefs.number("y", 0) * d
    }

    fun rotated(wide: Boolean) {
        landscape = wide
        refresh()
    }

    fun alert(value: Hub.Alert) {
        if (value.kind == Hub.Kind.NOTE && !prefs.flag("notes")) return
        // развёрнутый плеер уведомление не перебивает
        if (expanded != null && expanded != Mode.BIG_NOTE) return
        alert = value
        expanded = null
        fade = 0f
        removeCallbacks(endAlert)
        postDelayed(endAlert, if (value.kind == Hub.Kind.NOTE) 4500 else 2600)
        refresh()
    }

    private fun key() = listOfNotNull(Hub.media?.title, Hub.live?.key, if (Hub.torch) "torch" else null).joinToString()

    fun refresh() {
        measureScreen()
        if (dismissed != key()) dismissed = ""
        val media = Hub.media?.takeIf { prefs.flag("music") }
        val live = Hub.live?.takeIf { prefs.flag("live") }
        val torch = Hub.torch && prefs.flag("torch")
        if (expanded == Mode.BIG_MEDIA && media == null) expanded = null
        if (expanded == Mode.BIG_LIVE && live == null) expanded = null
        val idle = if (prefs.flag("idle")) Mode.IDLE else Mode.HIDDEN
        val new = when {
            landscape -> Mode.HIDDEN
            expanded != null -> expanded!!
            alert != null -> Mode.ALERT
            dismissed.isNotEmpty() -> idle
            live != null && live.call -> Mode.LIVE
            media != null -> Mode.MEDIA
            live != null -> Mode.LIVE
            torch -> Mode.TORCH
            else -> idle
        }
        // вторая активность уезжает в отдельный кружок справа
        second = (new == Mode.MEDIA && (live != null || torch)) || (new == Mode.LIVE && torch)
        if (new != mode) {
            fade = 0f
            mode = new
        }
        val full = screenW - 16 * d
        w.target = when (mode) {
            Mode.HIDDEN -> 0f
            Mode.IDLE -> baseW
            Mode.MEDIA, Mode.TORCH -> baseW + 76 * d
            Mode.LIVE -> baseW + 120 * d
            Mode.ALERT -> if (alert?.kind == Hub.Kind.NOTE) full else min(full, baseW + 180 * d)
            else -> full
        }
        h.target = when (mode) {
            Mode.HIDDEN -> 0f
            Mode.ALERT -> if (alert?.kind == Hub.Kind.NOTE) baseH + 58 * d else baseH
            Mode.BIG_MEDIA -> baseH + 148 * d
            Mode.BIG_LIVE -> baseH + 70 * d
            Mode.BIG_NOTE -> baseH + 110 * d
            else -> baseH
        }
        moving = true
        frame = System.nanoTime()
        // на время анимации окно берём с запасом, после неё подгоняем под остров
        place(maxOf(w.value, w.target) + 24 * d, maxOf(h.value, h.target) + 8 * d)
        invalidate()
    }

    private fun place(width: Float, height: Float) {
        val gone = mode == Mode.HIDDEN && !moving
        val extra = if (second) baseH + 8 * d else 0f
        val left = (centerX - width / 2).toInt()
        val newWidth = if (gone) 1 else ceil(width + extra).toInt()
        val newHeight = if (gone) 1 else ceil(height).toInt()
        visibility = if (gone) INVISIBLE else VISIBLE
        val flags = if (gone) params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (params.x == left && params.y == top.toInt() && params.width == newWidth &&
            params.height == newHeight && params.flags == flags
        ) return
        windowLeft = left
        params.x = left
        params.y = top.toInt()
        params.width = newWidth
        params.height = newHeight
        params.flags = flags
        // parent появляется сразу после addView, раньше чем isAttachedToWindow
        if (parent != null) windows.updateViewLayout(this, params)
    }

    private fun advance() {
        if (!moving) return
        val now = System.nanoTime()
        var left = min((now - frame) / 1e9f, 0.05f)
        frame = now
        fade = min(1f, fade + left * 4.5f)
        while (left > 0f) {
            val dt = min(left, 0.004f)
            w.step(dt)
            h.step(dt)
            left -= dt
        }
        val done = w.rest() and h.rest()
        if (done && fade >= 1f) {
            moving = false
            post { place(w.target, h.target) }
        }
    }

    // ---------- рисование ----------

    override fun onDraw(canvas: Canvas) {
        advance()
        val width = w.value
        val height = h.value
        if (width < 2 || height < 2) {
            if (moving) postInvalidateOnAnimation()
            return
        }
        val cx = centerX - windowLeft
        pill.set(cx - width / 2, 0f, cx + width / 2, height)
        val radius = min(height / 2, 44 * d)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF000000.toInt()
        canvas.drawRoundRect(pill, radius, radius, paint)

        val save = canvas.save()
        clip.reset()
        clip.addRoundRect(pill, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        val layer = canvas.saveLayerAlpha(pill, (255 * fade).toInt())
        when (mode) {
            Mode.MEDIA -> compactMedia(canvas)
            Mode.LIVE -> compactLive(canvas)
            Mode.TORCH -> {
                torchIcon(canvas, pill.left + baseH / 2 + 4 * d, baseH / 2, 0xFFFFD60A.toInt())
                text(canvas, "Вкл", pill.right - 12 * d, baseH / 2, 14f, 0xFFFFD60A.toInt(), 600, Paint.Align.RIGHT)
            }
            Mode.ALERT -> alert?.let { drawAlert(canvas, it) }
            Mode.BIG_MEDIA -> bigMedia(canvas)
            Mode.BIG_LIVE -> bigLive(canvas)
            Mode.BIG_NOTE -> alert?.let { bigNote(canvas, it) }
            else -> Unit
        }
        canvas.restoreToCount(layer)
        canvas.restoreToCount(save)

        if (second && (mode == Mode.MEDIA || mode == Mode.LIVE)) {
            bubble.set(pill.right + 8 * d, 0f, pill.right + 8 * d + baseH, baseH)
            paint.style = Paint.Style.FILL
            paint.color = 0xFF000000.toInt()
            canvas.drawOval(bubble, paint)
            if (mode == Mode.MEDIA && Hub.live != null) {
                clock(canvas, bubble.centerX(), bubble.centerY(), 0xFFFF9F0A.toInt())
            } else torchIcon(canvas, bubble.centerX(), bubble.centerY(), 0xFFFFD60A.toInt())
        } else bubble.setEmpty()

        removeCallbacks(tick)
        if (moving) postInvalidateOnAnimation()
        else when (mode) {
            // столбики обновляем 20 раз в секунду, чтобы не тратить батарею
            Mode.MEDIA, Mode.BIG_MEDIA -> if (Hub.media?.playing == true) postDelayed(tick, 50)
            Mode.LIVE, Mode.BIG_LIVE -> postDelayed(tick, 500)
            else -> Unit
        }
    }

    private fun text(canvas: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = -1, weight: Int = 500,
        align: Paint.Align = Paint.Align.LEFT, max: Float = 0f) {
        paint.style = Paint.Style.FILL
        paint.typeface = font
        paint.fontVariationSettings = "'wght' $weight"
        paint.textSize = size * d
        paint.textAlign = align
        paint.color = color
        var line = s.replace('\n', ' ')
        if (max > 0 && paint.measureText(line) > max) {
            line = line.take(paint.breakText(line, true, max - paint.measureText("…"), null)) + "…"
        }
        canvas.drawText(line, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }

    private fun picture(canvas: Canvas, image: Bitmap?, box: RectF, radius: Float) {
        if (image == null) {
            paint.style = Paint.Style.FILL
            paint.color = 0xFF2C2C2E.toInt()
            canvas.drawRoundRect(box, radius, radius, paint)
            note(canvas, box.centerX(), box.centerY(), box.width() * 0.5f)
            return
        }
        val save = canvas.save()
        val path = Path().apply { addRoundRect(box, radius, radius, Path.Direction.CW) }
        canvas.clipPath(path)
        paint.color = -1
        paint.isFilterBitmap = true
        canvas.drawBitmap(image, null, box, paint)
        canvas.restoreToCount(save)
    }

    private fun bars(canvas: Canvas, right: Float, cy: Float, color: Int, playing: Boolean) {
        val t = System.currentTimeMillis() / 1000.0
        paint.style = Paint.Style.FILL
        paint.color = color
        for (i in 0 until 5) {
            val wave = if (playing) (0.55 + 0.45 * sin(t * (5.1 + i * 1.3) + i * 1.9)).toFloat() else 0.15f
            val half = (2 + 7 * wave) * d
            val x = right - (4 - i) * 4.5f * d - 3 * d
            canvas.drawRoundRect(x, cy - half, x + 3 * d, cy + half, 1.5f * d, 1.5f * d, paint)
        }
    }

    private fun compactMedia(canvas: Canvas) {
        val media = Hub.media ?: return
        val size = baseH - 10 * d
        picture(canvas, media.art, RectF(pill.left + 8 * d, 5 * d, pill.left + 8 * d + size, 5 * d + size), 6 * d)
        bars(canvas, pill.right - 10 * d, baseH / 2, media.color, media.playing)
    }

    private fun duration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun elapsed(live: Hub.Live): String {
        if (live.time == 0L) return ""
        val now = System.currentTimeMillis()
        return duration((if (live.countDown) live.time - now else now - live.time).coerceAtLeast(0))
    }

    private fun compactLive(canvas: Canvas) {
        val live = Hub.live ?: return
        val color = if (live.call) GREEN else ORANGE
        if (live.call) phone(canvas, pill.left + 20 * d, baseH / 2, color)
        else clock(canvas, pill.left + 20 * d, baseH / 2, color)
        text(canvas, elapsed(live).ifEmpty { "●" }, pill.right - 12 * d, baseH / 2, 14f, color, 600, Paint.Align.RIGHT)
    }

    private fun locked() = prefs.flag("private") &&
        context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun drawAlert(canvas: Canvas, alert: Hub.Alert) {
        val middle = baseH / 2
        when (alert.kind) {
            Hub.Kind.CHARGE -> {
                text(canvas, alert.title, pill.left + 16 * d, middle, 14f, -1, 600)
                val right = pill.right - 14 * d
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.2f * d
                paint.color = 0x80FFFFFF.toInt()
                canvas.drawRoundRect(right - 27 * d, middle - 6.5f * d, right - 3 * d, middle + 6.5f * d, 4 * d, 4 * d, paint)
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(right - 2 * d, middle - 2.5f * d, right, middle + 2.5f * d, d, d, paint)
                paint.color = GREEN
                val fill = 20 * d * alert.value / 100f
                canvas.drawRoundRect(right - 25 * d, middle - 4.5f * d, right - 25 * d + fill, middle + 4.5f * d, 2 * d, 2 * d, paint)
                text(canvas, "${alert.value}%", right - 33 * d, middle, 14f, GREEN, 600, Paint.Align.RIGHT)
            }
            Hub.Kind.RINGER -> {
                val color = if (alert.value == 2) -1 else 0xFFFF453A.toInt()
                bell(canvas, pill.left + 22 * d, middle, color, alert.value != 2)
                text(canvas, alert.title, pill.right - 14 * d, middle, 14f, color, 600, Paint.Align.RIGHT)
            }
            Hub.Kind.NOTE -> {
                val y = baseH + 2 * d
                val box = RectF(pill.left + 16 * d, y + 4 * d, pill.left + 60 * d, y + 48 * d)
                icon(canvas, alert, box)
                val x = box.right + 12 * d
                val max = pill.right - x - 18 * d
                text(canvas, if (locked()) "Уведомление" else alert.title, x, y + 16 * d, 15f, -1, 650, max = max)
                text(canvas, if (locked()) "Разблокируйте, чтобы прочитать" else alert.text, x, y + 37 * d, 14f, GRAY, max = max)
            }
        }
    }

    private fun icon(canvas: Canvas, alert: Hub.Alert, box: RectF) {
        if (alert.icon != null && !locked()) picture(canvas, alert.icon, box, box.width() * 0.24f)
        else {
            paint.style = Paint.Style.FILL
            paint.color = 0xFF2C2C2E.toInt()
            canvas.drawRoundRect(box, box.width() * 0.24f, box.width() * 0.24f, paint)
            bell(canvas, box.centerX(), box.centerY(), -1, false)
        }
    }

    private fun bigNote(canvas: Canvas, alert: Hub.Alert) {
        val y = baseH + 4 * d
        val box = RectF(pill.left + 18 * d, y, pill.left + 58 * d, y + 40 * d)
        icon(canvas, alert, box)
        val x = box.right + 12 * d
        text(canvas, if (locked()) "Уведомление" else alert.title, x, y + 20 * d, 15f, -1, 650, max = pill.right - x - 18 * d)
        if (locked()) return
        // текст в три строки с переносом по словам
        paint.typeface = font
        paint.textSize = 14 * d
        var rest = alert.text.replace('\n', ' ')
        val max = pill.width() - 36 * d
        for (i in 0 until 3) {
            if (rest.isEmpty()) break
            var count = paint.breakText(rest, true, max, null)
            if (count < rest.length && i < 2) rest.lastIndexOf(' ', count).let { if (it > 0) count = it }
            val line = if (i == 2 && count < rest.length) rest else rest.take(count)
            text(canvas, line, pill.left + 18 * d, y + (54 + i * 19) * d, 14f, 0xFFD1D1D6.toInt(), max = max)
            rest = rest.drop(count).trim()
        }
    }

    private fun bigMedia(canvas: Canvas) {
        val media = Hub.media ?: return
        val left = pill.left + 20 * d
        val right = pill.right - 20 * d
        val y = baseH - 6 * d
        picture(canvas, media.art, RectF(left, y, left + 58 * d, y + 58 * d), 12 * d)
        val x = left + 70 * d
        text(canvas, media.title, x, y + 19 * d, 16f, -1, 650, max = right - x - 34 * d)
        text(canvas, media.artist, x, y + 41 * d, 14f, GRAY, max = right - x - 34 * d)
        bars(canvas, right, y + 29 * d, media.color, media.playing)

        val line = y + 80 * d
        val position = media.now()
        text(canvas, duration(position), left, line, 11f, GRAY)
        text(canvas, if (media.duration > 0) "−" + duration(media.duration - position) else "", right, line, 11f, GRAY,
            align = Paint.Align.RIGHT)
        seek.set(left + 44 * d, line - 3 * d, right - 44 * d, line + 3 * d)
        paint.style = Paint.Style.FILL
        paint.color = 0x40FFFFFF
        canvas.drawRoundRect(seek, 3 * d, 3 * d, paint)
        if (media.duration > 0) {
            paint.color = -1
            canvas.drawRoundRect(seek.left, seek.top, seek.left + seek.width() * position / media.duration,
                seek.bottom, 3 * d, 3 * d, paint)
        }

        val cy = y + 118 * d
        val cx = pill.centerX()
        fun area(r: RectF, at: Float) = r.set(at - 30 * d, cy - 24 * d, at + 30 * d, cy + 24 * d)
        area(prev, cx - 72 * d)
        area(play, cx)
        area(next, cx + 72 * d)
        skip(canvas, cx - 72 * d, cy, -1f)
        skip(canvas, cx + 72 * d, cy, 1f)
        paint.color = -1
        if (media.playing) {
            canvas.drawRoundRect(cx - 10 * d, cy - 13 * d, cx - 3 * d, cy + 13 * d, 2 * d, 2 * d, paint)
            canvas.drawRoundRect(cx + 3 * d, cy - 13 * d, cx + 10 * d, cy + 13 * d, 2 * d, 2 * d, paint)
        } else triangle(canvas, cx - 9 * d, cy, 22 * d, 28 * d)
    }

    private fun bigLive(canvas: Canvas) {
        val live = Hub.live ?: return
        val color = if (live.call) GREEN else ORANGE
        val y = baseH + 26 * d
        if (live.call) phone(canvas, pill.left + 34 * d, y, color) else clock(canvas, pill.left + 34 * d, y, color)
        text(canvas, live.title, pill.left + 56 * d, y, 16f, -1, 600, max = pill.width() - 190 * d)
        text(canvas, elapsed(live), pill.right - 22 * d, y, 30f, color, 400, Paint.Align.RIGHT)
    }

    private fun triangle(canvas: Canvas, x: Float, cy: Float, width: Float, height: Float) {
        val path = Path().apply {
            moveTo(x, cy - height / 2)
            lineTo(x + width, cy)
            lineTo(x, cy + height / 2)
            close()
        }
        paint.style = Paint.Style.FILL
        canvas.drawPath(path, paint)
    }

    private fun skip(canvas: Canvas, cx: Float, cy: Float, direction: Float) {
        val save = canvas.save()
        canvas.scale(direction, 1f, cx, cy)
        paint.color = -1
        triangle(canvas, cx - 14 * d, cy, 14 * d, 18 * d)
        triangle(canvas, cx, cy, 14 * d, 18 * d)
        canvas.restoreToCount(save)
    }

    private fun stroke(color: Int, width: Float) {
        paint.style = Paint.Style.STROKE
        paint.color = color
        paint.strokeWidth = width * d
        paint.strokeCap = Paint.Cap.ROUND
    }

    private fun note(canvas: Canvas, x: Float, y: Float, size: Float) {
        val s = size / 20
        stroke(GRAY, 1.6f)
        canvas.drawLine(x - 4 * s, y + 6 * s, x - 4 * s, y - 7 * s, paint)
        canvas.drawLine(x - 4 * s, y - 7 * s, x + 7 * s, y - 9 * s, paint)
        canvas.drawLine(x + 7 * s, y - 9 * s, x + 7 * s, y + 4 * s, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x - 7 * s, y + 6 * s, 3.5f * s, paint)
        canvas.drawCircle(x + 4 * s, y + 4 * s, 3.5f * s, paint)
    }

    private fun clock(canvas: Canvas, x: Float, y: Float, color: Int) {
        stroke(color, 2f)
        canvas.drawCircle(x, y, 8 * d, paint)
        canvas.drawLine(x, y, x, y - 4.5f * d, paint)
        canvas.drawLine(x, y, x + 3.5f * d, y, paint)
    }

    private fun phone(canvas: Canvas, x: Float, y: Float, color: Int) {
        stroke(color, 4.5f)
        canvas.drawArc(x - 4 * d, y - 12 * d, x + 12 * d, y + 4 * d, 100f, 70f, false, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x - 3.5f * d, y - 4 * d, 3 * d, paint)
        canvas.drawCircle(x + 4 * d, y + 3.5f * d, 3 * d, paint)
    }

    private fun torchIcon(canvas: Canvas, x: Float, y: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawRoundRect(x - 5 * d, y - 9 * d, x + 5 * d, y - 4 * d, 1.5f * d, 1.5f * d, paint)
        canvas.drawRoundRect(x - 3.5f * d, y - 3 * d, x + 3.5f * d, y + 9 * d, 2 * d, 2 * d, paint)
    }

    private fun bell(canvas: Canvas, x: Float, y: Float, color: Int, crossed: Boolean) {
        paint.style = Paint.Style.FILL
        paint.color = color
        val path = Path().apply {
            moveTo(x - 8 * d, y + 5 * d)
            quadTo(x - 6 * d, y + 3 * d, x - 6 * d, y - 2 * d)
            cubicTo(x - 6 * d, y - 11 * d, x + 6 * d, y - 11 * d, x + 6 * d, y - 2 * d)
            quadTo(x + 6 * d, y + 3 * d, x + 8 * d, y + 5 * d)
            close()
        }
        canvas.drawPath(path, paint)
        canvas.drawCircle(x, y + 7.5f * d, 2.2f * d, paint)
        if (!crossed) return
        stroke(0xFF000000.toInt(), 4f)
        canvas.drawLine(x - 9 * d, y - 9 * d, x + 9 * d, y + 9 * d, paint)
        stroke(color, 1.8f)
        canvas.drawLine(x - 9 * d, y - 9 * d, x + 9 * d, y + 9 * d, paint)
    }

    // ---------- касания ----------

    private var downX = 0f
    private var downY = 0f
    private var held = false
    private val longPress = Runnable {
        held = true
        val big = when (mode) {
            Mode.MEDIA -> Mode.BIG_MEDIA
            Mode.LIVE -> Mode.BIG_LIVE
            Mode.ALERT -> if (alert?.kind == Hub.Kind.NOTE) Mode.BIG_NOTE else null
            Mode.IDLE -> if (Hub.media != null) Mode.BIG_MEDIA else if (Hub.live != null) Mode.BIG_LIVE else null
            else -> null
        } ?: return@Runnable
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        dismissed = ""
        expanded = big
        removeCallbacks(endAlert)
        keepOpen()
        refresh()
    }

    private fun keepOpen() {
        removeCallbacks(collapse)
        removeCallbacks(endAlert)
        postDelayed(if (expanded == Mode.BIG_NOTE) endAlert else collapse, 7000)
    }

    private fun close() {
        removeCallbacks(collapse)
        if (expanded == Mode.BIG_NOTE || mode == Mode.ALERT) alert = null
        expanded = null
        refresh()
    }

    private fun open(intent: PendingIntent?) {
        if (intent != null) runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                intent.send(context, 0, null, null, null, null, options.toBundle())
            } else intent.send()
        }
        close()
    }

    private fun openMedia() {
        val controller = Hub.media?.controller ?: return
        val activity = controller.sessionActivity
        if (activity != null) return open(activity)
        context.packageManager.getLaunchIntentForPackage(controller.packageName)?.let {
            runCatching { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        close()
    }

    private fun tap(x: Float, y: Float) {
        when (mode) {
            Mode.MEDIA -> if (bubble.contains(x, y)) Hub.live?.let { open(it.intent) } else openMedia()
            Mode.LIVE -> open(Hub.live?.intent)
            Mode.ALERT -> if (alert?.kind == Hub.Kind.NOTE) open(alert?.intent) else close()
            Mode.BIG_NOTE -> open(alert?.intent)
            Mode.BIG_LIVE -> open(Hub.live?.intent)
            Mode.BIG_MEDIA -> {
                val media = Hub.media ?: return
                val controls = media.controller.transportControls
                keepOpen()
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                when {
                    prev.contains(x, y) -> controls.skipToPrevious()
                    next.contains(x, y) -> controls.skipToNext()
                    play.contains(x, y) -> if (media.playing) controls.pause() else controls.play()
                    media.duration > 0 && x in seek.left..seek.right && abs(y - seek.centerY()) < 18 * d ->
                        controls.seekTo((media.duration * (x - seek.left) / seek.width()).toLong())
                    y < baseH + 56 * d -> openMedia()
                }
            }
            else -> Unit
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val slop = 12 * d
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> if (expanded != null) close()
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                held = false
                postDelayed(longPress, 350)
            }
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) {
                removeCallbacks(longPress)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val dx = event.x - downX
                val dy = event.y - downY
                if (held) return true
                when {
                    // смахнуть вверх: свернуть
                    dy < -slop * 2 -> close()
                    // смахнуть вбок: убрать с острова, пока не появится что-то новое
                    abs(dx) > slop * 3 && expanded == null -> {
                        if (mode == Mode.ALERT) alert = null else dismissed = key()
                        refresh()
                    }
                    abs(dx) < slop && abs(dy) < slop -> tap(event.x, event.y)
                }
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }

    private companion object {
        const val GREEN = 0xFF30D158.toInt()
        const val ORANGE = 0xFFFF9F0A.toInt()
        const val GRAY = 0xFF8E8E93.toInt()
    }
}
