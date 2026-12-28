package com.rockomnadzor.control

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.min

/** Кисть и шрифт для окон поверх панели. */
class Ink(val font: Typeface) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    fun round(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = color
        box.set(l, t, r, b)
        canvas.drawRoundRect(box, radius, radius, paint)
    }

    fun circle(canvas: Canvas, x: Float, y: Float, r: Float, color: Int) =
        round(canvas, x - r, y - r, x + r, y + r, r, color)

    private fun style(size: Float, weight: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.typeface = font
        paint.fontVariationSettings = "'wght' $weight"
        paint.textSize = size
    }

    fun text(canvas: Canvas, value: String, x: Float, y: Float, size: Float, width: Float, color: Int = -1,
        weight: Int = 500, align: Paint.Align = Paint.Align.CENTER) {
        style(size, weight)
        paint.textAlign = align
        paint.color = color
        val count = paint.breakText(value, true, width, null)
        val shown = if (count >= value.length) value else value.take((count - 1).coerceAtLeast(0)) + "…"
        canvas.drawText(shown, x, y, paint)
    }
}

/**
 * Окно поверх панели: вырастает из нажатой плитки, касание мимо закрывает.
 * Всё внутри рисуется в своих координатах от левого верхнего угла.
 */
abstract class Overlay(protected val ink: Ink, private val close: () -> Unit) {
    protected abstract val width: Float
    protected abstract val height: Float
    /** Откуда растёт окно; null — из центра экрана. */
    var anchor: RectF? = null

    private var open = 0f
    private var speed = 0f
    private var left = 0f
    private var top = 0f
    private var k = 1f
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var moved = false
    private var outside = false
    private var touched = false
    /** Палец сейчас внутри окна. */
    var pressed = false
        private set
    protected var scroll = 0f

    fun step(dt: Float, brake: Float) {
        speed += (1f - open) * 380f * dt
        speed -= speed * 30f * brake * dt
        open += speed * dt
    }

    fun moving() = abs(1f - open) > 0.002f || abs(speed) > 0.02f

    fun draw(canvas: Canvas, view: RectF) {
        val shown = open.coerceIn(0f, 1f)
        ink.round(canvas, view.left, view.top, view.right, view.bottom, 0f, (170 * shown).toInt() shl 24)
        val full = min(1f, min((view.width() - 30f) / width, (view.height() - 40f) / height))
        val from = anchor
        val x = if (from == null) view.centerX() else from.centerX() + (view.centerX() - from.centerX()) * open
        val y = if (from == null) view.centerY() else from.centerY() + (view.centerY() - from.centerY()) * open
        k = full * (0.45f + 0.55f * open)
        left = x - width * k / 2
        top = y - height * k / 2
        val save = canvas.saveLayerAlpha(view.left, view.top, view.right, view.bottom, (255 * shown).toInt())
        canvas.translate(left, top)
        canvas.scale(k, k)
        ink.round(canvas, 0f, 0f, width, height, 60f, 0xF2242428.toInt())
        ink.paint.style = Paint.Style.STROKE
        ink.paint.strokeWidth = 2f
        ink.paint.color = 0x40FFFFFF
        canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, 59f, 59f, ink.paint)
        content(canvas)
        canvas.restoreToCount(save)
    }

    fun touch(event: MotionEvent, x: Float, y: Float) {
        val lx = (x - left) / k
        val ly = (y - top) / k
        if (event.actionMasked == MotionEvent.ACTION_DOWN) touched = true
        if (!touched) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = lx
                downY = ly
                lastY = ly
                moved = false
                outside = lx < 0 || ly < 0 || lx > width || ly > height
                pressed = !outside
                if (!outside) down(lx, ly)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(lx - downX) > 14f || abs(ly - downY) > 14f) moved = true
                if (!outside && !drag(lx, ly) && moved) {
                    scroll = (scroll - (ly - lastY)).coerceIn(0f, maxScroll())
                }
                lastY = ly
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                if (!outside) up()
            }
            MotionEvent.ACTION_UP -> {
                pressed = false
                if (outside) {
                    if (!moved) close()
                } else {
                    up()
                    if (!moved) tap(lx, ly)
                }
            }
        }
    }

    protected abstract fun content(canvas: Canvas)
    protected open fun down(x: Float, y: Float) {}
    /** true, если палец что-то тянет и список прокручивать не надо. */
    protected open fun drag(x: Float, y: Float) = false
    protected open fun up() {}
    protected open fun tap(x: Float, y: Float) {}
    protected open fun maxScroll() = 0f
}

class Choice(val title: String, val icon: (Canvas, Float, Float) -> Unit, val pick: () -> Unit)

/** Сетка значков для добавления элементов и приложений. */
class Picker(ink: Ink, private val title: String, private val choices: List<Choice>, close: () -> Unit) :
    Overlay(ink, close) {
    override val width = 660f
    override val height = 1080f
    private val first = 120f

    private fun at(i: Int) = 90f + (i % 4) * 160f to first + 62f + (i / 4) * 170f - scroll

    override fun maxScroll() = maxOf(0f, ((choices.size + 3) / 4) * 170f - (height - first - 20f))

    override fun content(canvas: Canvas) {
        ink.text(canvas, title, width / 2, 76f, 34f, 560f, weight = 650)
        if (choices.isEmpty()) ink.text(canvas, "Всё уже на экране", width / 2, 260f, 28f, 560f, 0xA0FFFFFF.toInt())
        val save = canvas.save()
        canvas.clipRect(0f, first - 10f, width, height - 20f)
        choices.forEachIndexed { i, choice ->
            val (x, y) = at(i)
            if (y < -100f || y > height + 100f) return@forEachIndexed
            ink.circle(canvas, x, y, 56f, 0x30FFFFFF)
            choice.icon(canvas, x, y)
            ink.text(canvas, choice.title, x, y + 90f, 21f, 150f)
        }
        canvas.restoreToCount(save)
    }

    override fun tap(x: Float, y: Float) {
        if (y < first - 10f) return
        choices.withIndex().firstOrNull { (i, _) ->
            val (cx, cy) = at(i)
            abs(x - cx) < 76f && y > cy - 66f && y < cy + 100f
        }?.value?.pick?.invoke()
    }
}

class Row(val title: String, val note: String, val icon: String?, val on: Boolean, val run: () -> Unit)

/** Список строк: связь, сети Wi-Fi, устройства Bluetooth, режимы фокуса. */
class Rows(ink: Ink, private val title: String, private val rows: () -> List<Row>, close: () -> Unit) :
    Overlay(ink, close) {
    override val width = 640f
    override val height = 920f
    private val first = 120f
    private val step = 108f

    override fun maxScroll() = maxOf(0f, rows().size * step - (height - first - 24f))

    override fun content(canvas: Canvas) {
        ink.text(canvas, title, width / 2, 76f, 36f, 540f, weight = 650)
        val save = canvas.save()
        canvas.clipRect(0f, first, width, height - 24f)
        rows().forEachIndexed { i, row ->
            val y = first + i * step - scroll
            if (y > height || y + step < first) return@forEachIndexed
            ink.round(canvas, 30f, y + 6f, width - 30f, y + step - 6f, 34f, 0x18FFFFFF)
            var x = 58f
            if (row.icon != null) {
                ink.circle(canvas, 88f, y + step / 2, 34f, if (row.on) 0xFF0A84FF.toInt() else 0x30FFFFFF)
                Icons.draw(canvas, row.icon, 88f, y + step / 2, 38f, -1)
                x = 142f
            }
            val middle = if (row.note.isEmpty()) y + step / 2 + 10f else y + step / 2 - 4f
            ink.text(canvas, row.title, x, middle, 29f, width - x - 90f, weight = 600, align = Paint.Align.LEFT)
            if (row.note.isNotEmpty()) {
                ink.text(canvas, row.note, x, y + step / 2 + 30f, 22f, width - x - 90f, 0xA0FFFFFF.toInt(),
                    align = Paint.Align.LEFT)
            }
            if (row.on) ink.circle(canvas, width - 64f, y + step / 2, 9f, 0xFF34C759.toInt())
        }
        canvas.restoreToCount(save)
    }

    override fun tap(x: Float, y: Float) {
        if (y < first || y > height - 24f) return
        rows().getOrNull(((y - first + scroll) / step).toInt())?.run?.invoke()
    }
}

class Level(val icon: String, val get: () -> Float, val set: (Float) -> Unit, val done: () -> Unit = {})
class Button(val title: String, val on: () -> Boolean, val run: () -> Unit)

/** Большие ползунки и ряд кнопок под ними. */
class Sliders(
    ink: Ink,
    private val title: String,
    private val levels: List<Level>,
    private val buttons: List<Button>,
    close: () -> Unit,
) : Overlay(ink, close) {
    override val width = maxOf(560f, levels.size * 200f + 80f)
    private val first = if (levels.isEmpty()) 120f else 660f
    override val height = first + buttons.size * 92f + 20f
    private var held: Level? = null
    private var startY = 0f
    private var startValue = 0f
    private val clip = Path()
    private val wide = if (levels.size == 1) 220f else 160f

    private fun rect(i: Int): RectF {
        val center = width / 2 + (i - (levels.size - 1) / 2f) * 200f
        return RectF(center - wide / 2, 120f, center + wide / 2, 620f)
    }

    override fun content(canvas: Canvas) {
        ink.text(canvas, title, width / 2, 76f, 36f, width - 80f, weight = 650)
        levels.forEachIndexed { i, level ->
            val r = rect(i)
            val value = level.get()
            val radius = 64f
            ink.round(canvas, r.left, r.top, r.right, r.bottom, radius, 0x30FFFFFF)
            val save = canvas.save()
            clip.reset()
            clip.addRoundRect(r, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip)
            ink.round(canvas, r.left, r.bottom - r.height() * value, r.right, r.bottom, 0f, 0xFAFFFFFF.toInt())
            canvas.restoreToCount(save)
            val y = r.bottom - 70f
            Icons.draw(canvas, level.icon, r.centerX(), y, 64f,
                if (r.bottom - r.height() * value < y) 0xFF3A3A3C.toInt() else -1)
        }
        buttons.forEachIndexed { i, button ->
            val y = first + i * 92f
            val on = button.on()
            ink.round(canvas, 40f, y, width - 40f, y + 76f, 38f, if (on) 0xFF0A84FF.toInt() else 0x22FFFFFF)
            ink.text(canvas, button.title, width / 2, y + 48f, 28f, width - 120f, weight = 600)
        }
    }

    override fun down(x: Float, y: Float) {
        held = levels.withIndex().firstOrNull { (i, _) -> rect(i).contains(x, y) }?.value
        startY = y
        startValue = held?.get() ?: 0f
    }

    override fun drag(x: Float, y: Float): Boolean {
        val level = held ?: return false
        level.set((startValue + (startY - y) / 500f).coerceIn(0f, 1f))
        return true
    }

    override fun up() {
        held?.done?.invoke()
        held = null
    }

    override fun tap(x: Float, y: Float) {
        val index = ((y - first) / 92f).toInt()
        if (y >= first && x > 40f && x < width - 40f) buttons.getOrNull(index)?.run?.invoke()
    }
}

/** Большой плеер с обложкой и громкостью. */
class Player(
    ink: Ink,
    private val playing: () -> NowPlaying?,
    private val art: () -> Bitmap?,
    private val volume: Level,
    private val key: (Int) -> Unit,
    private val output: () -> Unit,
    close: () -> Unit,
) : Overlay(ink, close) {
    override val width = 640f
    override val height = 990f
    private val clip = Path()
    private val cover = RectF(90f, 50f, 550f, 510f)
    private val bar = RectF(70f, 770f, 570f, 826f)
    private var sliding = false

    override fun content(canvas: Canvas) {
        val picture = art()
        ink.round(canvas, cover.left, cover.top, cover.right, cover.bottom, 36f, 0x28FFFFFF)
        if (picture != null) {
            val save = canvas.save()
            clip.reset()
            clip.addRoundRect(cover, 36f, 36f, Path.Direction.CW)
            canvas.clipPath(clip)
            ink.paint.isFilterBitmap = true
            ink.paint.color = -1
            canvas.drawBitmap(picture, null, cover, ink.paint)
            canvas.restoreToCount(save)
        } else {
            Icons.draw(canvas, "note", cover.centerX(), cover.centerY(), 180f, 0x66FFFFFF)
        }
        val now = playing()
        ink.text(canvas, now?.title ?: "Сейчас ничего не играет", 320f, 576f, 34f, 540f, weight = 650)
        ink.text(canvas, now?.artist.orEmpty(), 320f, 618f, 27f, 540f, 0xA0FFFFFF.toInt())
        Icons.draw(canvas, "prev", 180f, 694f, 76f, -1)
        Icons.draw(canvas, if (now?.playing == true) "pause" else "play", 320f, 694f, 76f, -1)
        Icons.draw(canvas, "next", 460f, 694f, 76f, -1)
        ink.round(canvas, bar.left, bar.top, bar.right, bar.bottom, 28f, 0x30FFFFFF)
        val save = canvas.save()
        clip.reset()
        clip.addRoundRect(bar, 28f, 28f, Path.Direction.CW)
        canvas.clipPath(clip)
        ink.round(canvas, bar.left, bar.top, bar.left + bar.width() * volume.get(), bar.bottom, 0f, -1)
        canvas.restoreToCount(save)
        ink.round(canvas, 70f, 860f, 570f, 940f, 40f, 0x22FFFFFF)
        ink.text(canvas, "Куда выводить звук", 320f, 910f, 28f, 440f, weight = 600)
    }

    override fun down(x: Float, y: Float) {
        sliding = y > bar.top - 20f && y < bar.bottom + 20f
        if (sliding) volume.set(((x - bar.left) / bar.width()).coerceIn(0f, 1f))
    }

    override fun drag(x: Float, y: Float): Boolean {
        if (!sliding) return false
        volume.set(((x - bar.left) / bar.width()).coerceIn(0f, 1f))
        return true
    }

    override fun up() {
        sliding = false
    }

    override fun tap(x: Float, y: Float) {
        if (y > 640f && y < 750f) {
            key(if (x < 250f) -1 else if (x > 390f) 1 else 0)
        } else if (y > 860f && y < 940f) {
            output()
        }
    }
}
