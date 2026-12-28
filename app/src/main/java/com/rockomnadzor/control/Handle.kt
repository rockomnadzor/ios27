package com.rockomnadzor.control

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/** Как выглядит полоска: цвет, видимость, толщина в точках. */
private fun paintBar(canvas: Canvas, paint: Paint, style: Style, side: Int, width: Float, height: Float,
    from: Float, to: Float, thick: Float, d: Float) {
    val flat = side == Geometry.TOP || side == Geometry.BOTTOM
    // полоска прижата к своему краю
    val near = when (side) {
        Geometry.LEFT, Geometry.TOP -> 2 * d
        Geometry.RIGHT -> width - thick - 2 * d
        else -> height - thick - 2 * d
    }
    val alpha = (255 * style.part(Style.ALPHA)).toInt()
    val rgb = style.handleColor
    fun bar(grow: Float) {
        val radius = thick / 2 + grow
        if (flat) canvas.drawRoundRect(from - grow, near - grow, to + grow, near + thick + grow, radius, radius, paint)
        else canvas.drawRoundRect(near - grow, from - grow, near + thick + grow, to + grow, radius, radius, paint)
    }
    // обводка противоположного тона, чтобы полоска читалась на любом фоне
    val outline = if (rgb == 0) 0xFFFFFF else 0
    paint.color = ((alpha * 0.4f).toInt() shl 24) or outline
    bar(d)
    paint.color = (alpha shl 24) or rgb
    bar(0f)
}

/**
 * Полоска у края. Нажатие открывает панель, потяни к центру — она пойдёт за пальцем.
 * Долгое нажатие и движение переносят полоску, долгое нажатие на месте открывает настройку.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Handle(context: Context, private val side: Int, private val style: Style, private val events: Events) :
    View(context) {
    interface Events {
        fun tap()
        fun pullStart()
        fun pull(fraction: Float)
        fun pullEnd(open: Boolean)
        fun move(x: Float, y: Float)
        fun drop(x: Float, y: Float)
        fun edit()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val flat = side == Geometry.TOP || side == Geometry.BOTTOM
    private var startX = 0f
    private var startY = 0f
    private var held = false
    private var moved = false
    private var pulling = false
    private var fraction = 0f
    private var velocity: VelocityTracker? = null
    /** Пока панель открыта, окно полоски остаётся, но ничего не рисует: оно ещё получает касания. */
    var hidden = false
        set(value) {
            field = value
            invalidate()
        }
    private val hold = Runnable {
        held = true
        if (style.flag(Style.HAPTIC)) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    init {
        contentDescription = "Открыть пункт управления"
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // иначе при управлении жестами свайп от края уходит системе как «Назад»
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
    }

    override fun onDraw(canvas: Canvas) {
        if (hidden) return
        val thick = (style.number(Style.THICK) + if (held) 4 else 0) * d
        val length = (if (flat) width else height).toFloat()
        paintBar(canvas, paint, style, side, width.toFloat(), height.toFloat(), 13 * d, length - 13 * d, thick, d)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val dx = event.rawX - startX
        val dy = event.rawY - startY
        // насколько палец ушёл от края к середине экрана
        val inward = when (side) {
            Geometry.LEFT -> dx
            Geometry.RIGHT -> -dx
            Geometry.TOP -> dy
            else -> -dy
        }
        // скорость считаем по экранным координатам
        val screen = MotionEvent.obtain(event).apply { setLocation(event.rawX, event.rawY) }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                held = false
                moved = false
                pulling = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain()
                postDelayed(hold, 450)
            }
            MotionEvent.ACTION_MOVE -> {
                if (held) {
                    if (moved || hypot(event.rawX - startX, event.rawY - startY) > 16 * d) {
                        moved = true
                        events.move(event.rawX, event.rawY)
                    }
                } else {
                    if (abs(event.rawX - startX) > 8 * d || abs(event.rawY - startY) > 8 * d) removeCallbacks(hold)
                    if (!pulling && inward > 10 * d) {
                        pulling = true
                        events.pullStart()
                    }
                    if (pulling) {
                        fraction = (inward / (240 * d)).coerceIn(0f, 1f)
                        events.pull(fraction)
                    }
                }
            }
        }
        velocity?.addMovement(screen)
        screen.recycle()
        when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (held) {
                    if (moved) events.drop(event.rawX, event.rawY) else if (!cancelled) events.edit()
                } else if (pulling) {
                    velocity?.computeCurrentVelocity(1000)
                    val vx = velocity?.xVelocity ?: 0f
                    val vy = velocity?.yVelocity ?: 0f
                    val speed = when (side) {
                        Geometry.LEFT -> vx
                        Geometry.RIGHT -> -vx
                        Geometry.TOP -> vy
                        else -> -vy
                    } / d
                    // короткий резкий рывок тоже открывает, рывок назад — закрывает
                    events.pullEnd(!cancelled && speed > -400 && (fraction > 0.35f || speed > 400))
                } else if (!cancelled && abs(dx) < 8 * d && abs(dy) < 8 * d) {
                    events.tap()
                }
                held = false
                pulling = false
                invalidate()
            }
        }
        return true
    }
}

/** Настройка полоски на весь экран: тяни за середину — перенесёшь, за концы — растянешь. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HandleEditor(context: Context, private val style: Style, private val done: () -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val prefs = PanelService.prefs(context)
    private var side = PanelService.side(context)
    private var position = PanelService.position(context, side)
    private var length = style.number(Style.LENGTH) * d
    /** 1 и 2 — концы, 0 — перенос, -1 — ничего. */
    private var grip = -1
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    private val flat get() = side == Geometry.TOP || side == Geometry.BOTTOM
    private val screen get() = (if (flat) width else height).toFloat()
    private val from get() = (position * screen - length / 2).coerceIn(0f, maxOf(0f, screen - length))

    private fun point(along: Float): Pair<Float, Float> {
        val across = 9 * d
        return when (side) {
            Geometry.LEFT -> across to along
            Geometry.RIGHT -> width - across to along
            Geometry.TOP -> along to across
            else -> along to height - across
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
    }

    private fun button() = floatArrayOf(width / 2f - 90 * d, height / 2f + 20 * d, width / 2f + 90 * d, height / 2f + 72 * d)

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xB0000000.toInt())
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.WHITE
        paint.textSize = 18 * d
        canvas.drawText("Тяни полоску к любому краю", width / 2f, height / 2f - 40 * d, paint)
        canvas.drawText("За кружки на концах — растянуть", width / 2f, height / 2f - 12 * d, paint)
        val b = button()
        paint.color = 0xFF0A84FF.toInt()
        canvas.drawRoundRect(b[0], b[1], b[2], b[3], 26 * d, 26 * d, paint)
        paint.color = Color.WHITE
        canvas.drawText("Готово", width / 2f, b[1] + 33 * d, paint)
        paintBar(canvas, paint, style, side, width.toFloat(), height.toFloat(), from, from + length,
            style.number(Style.THICK) * d, d)
        for (end in listOf(from, from + length)) {
            val (x, y) = point(end)
            paint.color = 0xFF0A84FF.toInt()
            canvas.drawCircle(x, y, 13 * d, paint)
            paint.color = Color.WHITE
            canvas.drawCircle(x, y, 6 * d, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        val along = if (flat) x else y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val b = button()
                if (x > b[0] && x < b[2] && y > b[1] && y < b[3]) {
                    save()
                    done()
                    return true
                }
                val (sx, sy) = point(from)
                val (ex, ey) = point(from + length)
                val start = hypot(x - sx, y - sy)
                val end = hypot(x - ex, y - ey)
                downX = x
                downY = y
                dragging = false
                grip = if (minOf(start, end) < 34 * d) (if (start < end) 1 else 2) else 0
            }
            MotionEvent.ACTION_MOVE -> {
                val least = Style.LENGTH.min * d
                val most = minOf(Style.LENGTH.max * d, screen)
                if (!dragging && hypot(x - downX, y - downY) < slop) return true
                dragging = true
                when (grip) {
                    // растягиваем один конец, второй стоит на месте
                    1 -> {
                        val end = from + length
                        length = (end - along).coerceIn(least, maxOf(least, minOf(most, end)))
                        position = (end - length / 2) / screen
                    }
                    2 -> {
                        val start = from
                        length = (along - start).coerceIn(least, maxOf(least, minOf(most, screen - start)))
                        position = (start + length / 2) / screen
                    }
                    0 -> {
                        side = Geometry.edge(x, y, width.toFloat(), height.toFloat())
                        length = minOf(length, screen)
                        position = ((if (flat) x else y) / screen).coerceIn(0f, 1f)
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                grip = -1
                save()
            }
        }
        return true
    }

    private fun save() {
        prefs.edit().putInt("side", side).putFloat("hpos", position)
            .putInt("hlen", (length / d).toInt()).apply()
    }
}
