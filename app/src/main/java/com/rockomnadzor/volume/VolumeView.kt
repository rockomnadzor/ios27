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
import kotlin.math.sqrt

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
    private var glass: Glass?,
    private val gone: () -> Unit,
) : View(service) {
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
            if (abs(target - value) > 0.002f || abs(speed) > 0.02f) return false
            value = target
            speed = 0f
            return true
        }
    }

    private class Bar(val stream: Int, val title: String) {
        val box = RectF()
        val fill = Spring(0f, 420f, 1f)
        /** Растяжение за край шкалы: плюс вверх, минус вниз. */
        val stretch = Spring(0f, 380f, 0.55f)
    }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val font = Typeface.createFromAsset(context.assets, "fonts/inter.ttf")
    private val clip = Path()
    private val ring = Path()
    private val target = RectF()
    private val at = IntArray(2)
    private val onLeft get() = prefs.store.getBoolean("left", true)
    private val screenH get() = resources.displayMetrics.heightPixels

    private val small = Bar(service.stream(), "")
    private val bars = listOf(
        Bar(AudioManager.STREAM_MUSIC, "Медиа"),
        Bar(AudioManager.STREAM_RING, "Звонок"),
        Bar(AudioManager.STREAM_ALARM, "Будильник"),
    )
    private var expanded = false
    private val slide = Spring(0f, 300f, 0.82f)
    private val wide = Spring(0f, 320f, 0.78f)
    private var fresh = true
    private val press = Spring(0f, 500f, 0.6f)
    private var frame = 0L
    // если шейдер не соберётся на какой-то прошивке, останется простое стекло
    private var lens = makeLens(false)
    /** В большой панели стекло лежит на уже размытом фоне, поэтому преломляет именно его. */
    private var backLens = makeLens(true)

    /** Свежий снимок: стекло преломляет то, что сейчас под ним. */
    fun refresh(fresh: Glass) {
        glass = fresh
        if (lens == null) lens = makeLens(false) else if (android.os.Build.VERSION.SDK_INT >= 33) lens?.update(fresh)
        if (backLens == null) backLens = makeLens(true)
        else if (android.os.Build.VERSION.SDK_INT >= 33) backLens?.update(fresh)
        invalidate()
    }

    /** Экран под ползунком изменился, а нового снимка взять неоткуда: лучше без него, чем застывший. */
    fun forget() {
        if (glass == null) return
        glass = null
        lens = null
        backLens = null
        invalidate()
    }

    private fun makeLens(blurred: Boolean): Lens? {
        val image = glass ?: return null
        if (!prefs.flag("refraction")) return null
        if (android.os.Build.VERSION.SDK_INT < 33) return null
        return runCatching { Lens(image, blurred) }.getOrNull()
    }
    private var leaving = false

    private var dragging: Bar? = null
    private var downY = 0f
    private var startValue = 0f
    private var moved = false

    private val length get() = min(prefs.number("length", 150) * d, screenH * 0.55f)

    private val narrow = Runnable { wide.target = 0f; animateNow() }
    private val leave = Runnable { leaving = true; slide.target = 0f; animateNow() }
    private val longPress = Runnable {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        expand()
    }

    init {
        small.fill.value = level(small.stream)
        small.fill.target = small.fill.value
        slide.target = 1f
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
        params.width = (76 * d).toInt()
        params.height = (length + 2 * MARGIN * d).toInt()
        params.gravity = android.view.Gravity.TOP or
            if (onLeft) android.view.Gravity.LEFT else android.view.Gravity.RIGHT
        params.x = 0
        params.y = (screenH * prefs.number("y", 18) / 100f - (MARGIN - 12) * d).toInt()
            .coerceIn(0, maxOf(0, screenH - params.height))
    }

    private fun expand() {
        expanded = true
        dragging = null
        press.target = 0f
        bars.forEach { it.fill.value = level(it.stream); it.fill.target = it.fill.value }
        slide.value = 0f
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

    private fun show() {
        // уехавший ползунок возвращается снова широким
        if (leaving) fresh = true
        leaving = false
        slide.target = 1f
    }

    /** Нажали кнопку громкости. */
    fun wake() {
        show()
        // как на айфоне: широким он выезжает только в первый раз, дальше уровень меняется в тонкой полоске
        if (fresh || wide.target > 0f) {
            fresh = false
            wide.target = 1f
            removeCallbacks(narrow)
            postDelayed(narrow, 1100)
        }
        keep(if (expanded) 5000 else 3200)
        sync()
    }

    fun bump(up: Boolean) {
        small.stretch.speed += if (up) 3.2f else -3.2f
        animateNow()
    }

    fun sync() = animateNow()

    private fun animateNow() {
        if (frame == 0L) frame = System.nanoTime()
        postInvalidateOnAnimation()
    }

    private fun advance(): Boolean {
        if (frame == 0L) return false
        val now = System.nanoTime()
        var left = min((now - frame) / 1e9f, 0.05f)
        frame = now
        val shown = if (expanded) bars else listOf(small)
        shown.forEach { if (it !== dragging) it.fill.target = level(it.stream) }
        val springs = listOf(slide, wide, press) + shown.flatMap { listOf(it.fill, it.stretch) }
        while (left > 0f) {
            val dt = min(left, 0.004f)
            springs.forEach { it.step(dt) }
            left -= dt
        }
        var moving = false
        springs.forEach { if (!it.rest()) moving = true }
        return moving
    }

    override fun onDraw(canvas: Canvas) {
        val moving = advance()
        getLocationOnScreen(at)
        if (expanded) drawBig(canvas) else drawSmall(canvas)
        if (moving) postInvalidateOnAnimation()
        else {
            frame = 0L
            if (leaving) post { if (leaving) gone() }
        }
    }

    private fun drawSmall(canvas: Canvas) {
        val open = wide.value
        val grow = 1f + 0.08f * press.value
        val width = (6 + 40 * open) * d * grow
        val margin = 6 * d + 2 * d * open
        // тонкая полоска чуть короче широкой капсулы
        val height = length * (0.77f + 0.23f * open.coerceIn(0f, 1.1f))
        // при появлении и уходе выезжает из-за края
        val offset = (1 - slide.value) * (width + margin + 8 * d)
        val x = if (onLeft) margin - offset else this.width - margin - width + offset
        val top = MARGIN * d + (length - height) / 2
        small.box.set(x, top, x + width, top + height)
        deform(small)
        capsule(canvas, small, slide.value.coerceIn(0f, 1f), ((open - 0.55f) / 0.45f).coerceIn(0f, 1f))
    }

    /** За краем шкалы капсула вытягивается в ту сторону и становится уже. */
    private fun deform(bar: Bar) {
        val s = bar.stretch.value
        val extra = min(abs(s), 1f) * 22 * d
        if (s > 0) bar.box.top -= extra else bar.box.bottom += extra
        bar.box.inset(bar.box.width() * min(abs(s), 1f) * 0.1f, 0f)
    }

    private fun drawBig(canvas: Canvas) {
        val shown = slide.value.coerceIn(0f, 1f)
        glass?.let {
            paint.reset()
            paint.isFilterBitmap = true
            paint.alpha = (255 * shown).toInt()
            place(it)
            canvas.drawBitmap(it.soft, null, target, paint)
            paint.alpha = 255
        }
        canvas.drawColor((((if (glass != null) 0x55 else 0xB0) * shown).toInt() shl 24))
        val zoom = 0.85f + 0.15f * slide.value
        val w = 72 * d
        val gap = 22 * d
        val h = min(220 * d, height * 0.6f)
        val start = (width - 3 * w - 2 * gap) / 2
        val top = (height - h) / 2 - 10 * d
        val save = canvas.save()
        canvas.scale(zoom, zoom, width / 2f, height / 2f)
        bars.forEachIndexed { i, bar ->
            val x = start + i * (w + gap)
            bar.box.set(x, top, x + w, top + h)
            deform(bar)
            capsule(canvas, bar, shown, 1f)
            paint.reset()
            paint.isAntiAlias = true
            paint.typeface = font
            paint.textSize = 13 * d
            paint.textAlign = Paint.Align.CENTER
            paint.color = -1
            paint.alpha = (220 * shown).toInt()
            canvas.drawText(bar.title, bar.box.centerX(), top + h + 30 * d, paint)
        }
        canvas.restoreToCount(save)
    }

    /** Прямоугольник, в который ложится снимок всего экрана в координатах вида. */
    private fun place(glass: Glass) {
        target.set(-at[0].toFloat(), -at[1].toFloat(),
            -at[0] + glass.sharp.width.toFloat(), -at[1] + glass.sharp.height.toFloat())
    }

    private fun capsule(canvas: Canvas, bar: Bar, alpha: Float, iconAlpha: Float) {
        if (alpha <= 0.01f) return
        val box = bar.box
        val radius = if (expanded) 26 * d else box.width() / 2
        val bounds = RectF(box).apply { inset(-24 * d, -24 * d) }
        val layer = canvas.saveLayerAlpha(bounds, (255 * alpha).toInt())

        // мягкая тень отделяет капсулу от обоев
        paint.reset()
        paint.isAntiAlias = true
        paint.color = 0xFF2A2A2E.toInt()
        paint.setShadowLayer(16 * d, 0f, 6 * d, 0x66000000)
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.clearShadowLayer()

        val save = canvas.save()
        clip.reset()
        clip.addRoundRect(box, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        val image = glass
        val liquid = if (expanded) backLens else lens
        if (liquid != null && canvas.isHardwareAccelerated && android.os.Build.VERSION.SDK_INT >= 33) {
            paint.color = -1
            paint.shader = liquid.shader(box, radius, at[0], at[1], if (expanded) 1f else 0.55f,
                if (expanded) 0.3f else 0.16f, d)
            canvas.drawRoundRect(box, radius, radius, paint)
            paint.shader = null
        } else if (image != null) {
            paint.color = -1
            paint.isFilterBitmap = true
            place(image)
            canvas.drawBitmap(image.soft, null, target, paint)
            canvas.drawColor(0x2EFFFFFF)
            canvas.drawColor(0x33000000)
            // преломление: у кромки фон виден увеличенным, как через линзу
            val rim = min(6 * d, box.width() * 0.22f)
            ring.reset()
            ring.fillType = Path.FillType.EVEN_ODD
            ring.addRoundRect(box, radius, radius, Path.Direction.CW)
            ring.addRoundRect(box.left + rim, box.top + rim, box.right - rim, box.bottom - rim,
                maxOf(0f, radius - rim), maxOf(0f, radius - rim), Path.Direction.CW)
            val lens = canvas.save()
            // без преломления кромка остаётся ровной
            if (!prefs.flag("refraction")) ring.reset()
            canvas.clipPath(ring)
            canvas.scale(1f + 2.2f * rim / box.width(), 1f + 2.2f * rim / box.height(), box.centerX(), box.centerY())
            paint.alpha = 200
            canvas.drawBitmap(image.sharp, null, target, paint)
            paint.alpha = 255
            canvas.restoreToCount(lens)
        }

        val value = bar.fill.value.coerceIn(0f, 1f)
        val edge = box.bottom - box.height() * value
        // заполнение чуть прозрачное: сквозь него угадывается фон
        paint.color = 0xE3FFFFFF.toInt()
        canvas.drawRect(box.left, edge, box.right, box.bottom, paint)

        if (iconAlpha > 0f) {
            // значок перекрашивается ровно по линии заполнения
            val y = box.bottom - (if (expanded) 34 * d else 24 * d)
            val size = if (expanded) 1.25f else 0.95f
            for (filled in listOf(false, true)) {
                val part = canvas.save()
                if (filled) canvas.clipRect(box.left, edge, box.right, box.bottom)
                else canvas.clipRect(box.left, box.top, box.right, edge)
                canvas.scale(size, size, box.centerX(), y)
                val color = if (filled) 0x3C3C43 else 0xFFFFFF
                icon(canvas, bar.stream, value, box.centerX(), y, color or ((255 * iconAlpha).toInt() shl 24))
                canvas.restoreToCount(part)
            }
        }
        canvas.restoreToCount(save)

        // блик по кромке; у шейдерного стекла он уже есть
        if (lens != null && canvas.isHardwareAccelerated) {
            canvas.restoreToCount(layer)
            return
        }
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * d
        paint.color = -1
        paint.shader = LinearGradient(box.left, box.top, box.right, box.top + box.width() * 2.4f,
            intArrayOf(0xCCFFFFFF.toInt(), 0x26FFFFFF, 0x14FFFFFF, 0x8CFFFFFF.toInt()),
            floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.MIRROR)
        val inner = RectF(box).apply { inset(0.6f * d, 0.6f * d) }
        canvas.drawRoundRect(inner, radius, radius, paint)
        paint.shader = null
        canvas.restoreToCount(layer)
    }

    private fun icon(canvas: Canvas, stream: Int, value: Float, x: Float, y: Float, color: Int) {
        paint.reset()
        paint.isAntiAlias = true
        paint.color = color
        paint.strokeWidth = 1.8f * d
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        when (stream) {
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
            else -> speaker(canvas, x, y, value)
        }
    }

    private fun speaker(canvas: Canvas, x: Float, y: Float, value: Float) {
        paint.style = Paint.Style.FILL_AND_STROKE
        val body = Path().apply {
            moveTo(x - 10 * d, y - 3.5f * d)
            lineTo(x - 6.5f * d, y - 3.5f * d)
            lineTo(x - 1.5f * d, y - 8 * d)
            lineTo(x - 1.5f * d, y + 8 * d)
            lineTo(x - 6.5f * d, y + 3.5f * d)
            lineTo(x - 10 * d, y + 3.5f * d)
            close()
        }
        canvas.drawPath(body, paint)
        paint.style = Paint.Style.STROKE
        if (value < 0.005f) {
            canvas.drawLine(x + 2.5f * d, y - 3.5f * d, x + 9.5f * d, y + 3.5f * d, paint)
            canvas.drawLine(x + 9.5f * d, y - 3.5f * d, x + 2.5f * d, y + 3.5f * d, paint)
            return
        }
        // волны появляются плавно по мере роста громкости
        val base = paint.alpha
        for (i in 0 until 3) {
            val part = if (i == 0) 1f else ((value - i * 0.28f) / 0.14f).coerceIn(0f, 1f)
            paint.alpha = (base * (0.25f + 0.75f * part)).toInt()
            val r = (3.6f + i * 3.6f) * d
            canvas.drawArc(x - 1.5f * d - r, y - r, x - 1.5f * d + r, y + r, -44f, 88f, false, paint)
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
                    removeCallbacks(leave)
                    leave.run()
                    return true
                }
                dragging = bar
                show()
                if (!expanded) wide.target = 1f
                press.target = 1f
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
                    val raw = startValue + (downY - event.y) / length
                    val value = raw.coerceIn(0f, 1f)
                    setLevel(bar.stream, value)
                    bar.fill.target = value
                    bar.fill.value = value
                    // чем дальше за край, тем туже тянется
                    val over = raw - value
                    bar.stretch.value = over / (1f + abs(over) * 2f)
                    bar.stretch.target = bar.stretch.value
                    animateNow()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging != null) {
                    dragging?.stretch?.target = 0f
                    dragging = null
                    press.target = 0f
                    postDelayed(narrow, 900)
                    keep(if (expanded) 3000 else 2000)
                    animateNow()
                }
            }
        }
        return true
    }

    private companion object {
        /** Запас окна сверху и снизу под тень и растяжение, dp. */
        const val MARGIN = 30
    }
}
