package com.rockomnadzor.ioslauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Весь главный экран: страницы, док, виджеты, папки, перетаскивание и библиотека приложений. */
@SuppressLint("ViewConstructor")
class HomeView(context: Context, private val prefs: Prefs, private val host: Host) : View(context) {
    interface Host {
        fun launch(app: AppInfo)
        fun appMenu(app: AppInfo, folder: Item.Folder?)
        fun uninstall(app: AppInfo)
        fun rename(folder: Item.Folder)
        fun search()
        fun settings()
        fun openClock()
        fun openBattery()
        fun save()
    }

    /** Что нарисовано на экране и куда можно нажать. */
    private class Hit(val box: RectF, val item: Item?, val app: AppInfo?, val action: (() -> Unit)? = null)

    var apps: Map<String, AppInfo> = emptyMap()
    var layout = Layout()
    var battery = 100
    var charging = false
    var wifi = false
    var signal = 4

    private var page = 0
    private var offset = 0f
    private var target = 0f
    private var editing = false
    private var folder: Item.Folder? = null
    private var folderTime = 0L
    private var libraryScroll = 0f

    private var drag: Item? = null
    private var dragX = 0f
    private var dragY = 0f
    private var hover: Item? = null
    private var hoverSince = 0L
    private var edgeSince = 0L
    /** Место, куда хотим переставить значок: переставляем, только если палец там задержался. */
    private var pending = ""
    private var pendingSince = 0L

    private val hits = ArrayList<Hit>()
    private val positions = HashMap<String, FloatArray>()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downHit: Hit? = null
    private var mode = Mode.NONE
    private var longPressed = false
    private var velocity: VelocityTracker? = null
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var topInset = 0
    private var bottomInset = 0

    private enum class Mode { NONE, TAP, PAGE, SCROLL, DRAG, DONE }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val font = prefs.font()

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private val columns get() = prefs.columns
    private val cellW get() = (width - dp(24f)) / columns
    private val iconSize get() = minOf(cellW * 0.72f, dp(64f))
    private val gridTop get() = topInset + dp(38f)
    private val dockHeight get() = iconSize + dp(32f)
    private val dockTop get() = height - bottomInset - dockHeight - dp(10f)
    private val dotsY get() = dockTop - dp(20f)
    private val rows get() = maxOf(3, ((dotsY - dp(14f) - gridTop) / (iconSize + dp(36f))).toInt()).coerceAtMost(6)
    private val cellH get() = (dotsY - dp(14f) - gridTop) / rows

    fun capacity(index: Int) = columns * (rows - if (index == 0 && prefs.widgets) 2 else 0)

    private val libraryPage get() = layout.pages.size

    init {
        setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 30) {
                // строку состояния прячем, но место под нашу оставляем
                val bars = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                topInset = bars.top
                bottomInset = bars.bottom
            } else {
                topInset = insets.systemWindowInsetTop
                bottomInset = insets.systemWindowInsetBottom
            }
            host.save()
            invalidate()
            insets
        }
    }

    fun goHome() {
        cancel()
        if (folder != null) folder = null
        else if (editing) editing = false
        else page = 0
        target = page * width.toFloat()
        invalidate()
    }

    fun back() {
        if (folder != null) folder = null
        else if (editing) finishEditing()
        else if (page > 0) setPage(0)
        invalidate()
    }

    private fun setPage(value: Int) {
        page = value.coerceIn(0, libraryPage)
        target = page * width.toFloat()
        invalidate()
    }

    private fun finishEditing() {
        editing = false
        layout.normalize(::capacity)
        setPage(minOf(page, layout.pages.lastIndex))
        host.save()
    }

    fun refresh() {
        page = page.coerceAtMost(libraryPage)
        target = page * width.toFloat()
        folder = folder?.takeIf { f -> (layout.pages.flatten() + layout.dock).contains(f) }
        invalidate()
    }

    // ---------- рисование ----------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        offset = page * w.toFloat()
        target = offset
        positions.clear()
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        var animating = false
        hits.clear()
        drawWallpaper(canvas)

        if (mode != Mode.PAGE) {
            offset += (target - offset) * 0.22f
            if (abs(target - offset) < 1f) offset = target else animating = true
        }

        layout.pages.forEachIndexed { index, items ->
            val x = index * width - offset
            if (x > -width && x < width) {
                if (index == 0 && prefs.widgets) drawWidgets(canvas, x)
                val shift = if (index == 0 && prefs.widgets) 2 else 0
                items.forEachIndexed { i, item ->
                    val col = i % columns
                    val row = i / columns + shift
                    val goalX = dp(12f) + col * cellW + cellW / 2
                    val goalY = gridTop + row * cellH + iconSize / 2 + dp(4f)
                    // значки плавно переезжают на новое место
                    val pos = positions.getOrPut(item.key) { floatArrayOf(goalX, goalY) }
                    pos[0] += (goalX - pos[0]) * 0.25f
                    pos[1] += (goalY - pos[1]) * 0.25f
                    if (abs(goalX - pos[0]) > 0.5f || abs(goalY - pos[1]) > 0.5f) animating = true
                    if (item !== drag) drawItem(canvas, item, pos[0] + x, pos[1], prefs.labels, index == page)
                }
            }
        }
        val libraryX = libraryPage * width - offset
        if (libraryX < width) drawLibrary(canvas, libraryX)

        // док уезжает вместе с переходом в библиотеку
        val dockShift = minOf(0f, libraryX - width)
        drawDock(canvas, dockShift)
        drawDots(canvas, dockShift)
        if (prefs.iosStatus && Build.VERSION.SDK_INT >= 30) drawStatus(canvas)
        if (editing) drawEditButtons(canvas)
        if (folder != null) animating = drawFolder(canvas) || animating
        drag?.let {
            updateHover()
            drawItem(canvas, it, dragX, dragY, false, false, 1.12f)
            animating = true
        }
        if (animating || editing) postInvalidateOnAnimation()
    }

    private val glass = Glass(resources.displayMetrics.density)

    private fun drawWallpaper(canvas: Canvas) {
        val index = prefs.wallpaper - 1
        if (index < 0) {
            glass.forget()
            canvas.drawColor(0x22000000)
        } else glass.wallpaper(canvas, index.coerceAtMost(Prefs.WALLPAPERS.lastIndex), width, height)
    }

    private fun panel(canvas: Canvas, box: RectF, radius: Float, color: Int) {
        if (prefs.glass) {
            // светлую подкраску почти убираем, чтобы стекло оставалось прозрачным
            val light = color and 0x00FFFFFF == 0x00FFFFFF
            val tint = if (light) ((color ushr 24) / 6 shl 24) or 0x00FFFFFF else color
            glass.draw(canvas, box, radius, tint)
            return
        }
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawRoundRect(box, radius, radius, paint)
    }

    /** Строка состояния как на айфоне: время слева, сеть и батарея справа. */
    private fun drawStatus(canvas: Canvas) {
        val y = maxOf(topInset / 2f, dp(16f))
        val time = SimpleDateFormat("H:mm", Locale("ru")).format(Date())
        text(canvas, time, dp(48f), y + dp(6f), 17f, shadow = true)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.1f)
        paint.color = 0x99FFFFFF.toInt()
        val right = width - dp(24f)
        val body = RectF(right - dp(27f), y - dp(6.5f), right - dp(3f), y + dp(6.5f))
        canvas.drawRoundRect(body, dp(4f), dp(4f), paint)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(right - dp(2f), y - dp(2.5f), right, y + dp(2.5f), dp(1f), dp(1f), paint)
        paint.color = if (charging) 0xFF34C759.toInt() else if (battery <= 20) 0xFFFF453A.toInt() else -1
        val full = body.width() - dp(4f)
        canvas.drawRoundRect(body.left + dp(2f), body.top + dp(2f), body.left + dp(2f) + full * battery / 100f,
            body.bottom - dp(2f), dp(2.5f), dp(2.5f), paint)

        var x = body.left - dp(9f)
        paint.color = -1
        if (wifi) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2.4f)
            paint.strokeCap = Paint.Cap.BUTT
            val cx = x - dp(9f)
            val base = y + dp(6f)
            for (r in floatArrayOf(dp(11f), dp(6.8f))) {
                canvas.drawArc(cx - r, base - r, cx + r, base + r, 228f, 84f, false, paint)
            }
            paint.style = Paint.Style.FILL
            canvas.drawArc(cx - dp(3.4f), base - dp(3.4f), cx + dp(3.4f), base + dp(3.4f), 225f, 90f, true, paint)
            x -= dp(23f)
        }
        paint.style = Paint.Style.FILL
        for (i in 0 until 4) {
            val left = x - dp(18f) + i * dp(5f)
            paint.color = if (i < signal) -1 else 0x55FFFFFF
            canvas.drawRoundRect(left, y + dp(3f) - i * dp(2.8f), left + dp(3.3f), y + dp(6f), dp(1f), dp(1f), paint)
        }
    }

    private fun text(
        canvas: Canvas, value: String, x: Float, y: Float, size: Float, color: Int = -1,
        maxWidth: Float = 0f, align: Paint.Align = Paint.Align.CENTER, shadow: Boolean = false,
    ) {
        paint.style = Paint.Style.FILL
        paint.typeface = font
        paint.textSize = dp(size)
        paint.textAlign = align
        paint.color = color
        var shown = value
        if (maxWidth > 0 && paint.measureText(shown) > maxWidth) {
            shown = shown.take(paint.breakText(shown, true, maxWidth - paint.measureText("…"), null)) + "…"
        }
        if (shadow) paint.setShadowLayer(dp(3f), 0f, dp(0.5f), 0x66000000)
        canvas.drawText(shown, x, y, paint)
        paint.clearShadowLayer()
    }

    private fun bitmap(canvas: Canvas, icon: Bitmap, box: RectF) {
        paint.color = -1
        canvas.drawBitmap(icon, null, box, paint)
    }

    private fun drawItem(
        canvas: Canvas, item: Item, cx: Float, cy: Float, label: Boolean, touchable: Boolean, scale: Float = 1f,
    ) {
        val size = iconSize * scale
        val box = RectF(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
        val save = canvas.save()
        if (editing && item !== drag) {
            val phase = SystemClock.uptimeMillis() / 55.0 + (item.key.hashCode() and 15)
            canvas.rotate((sin(phase) * 1.8).toFloat(), cx, cy)
        }
        if (downHit?.item === item && mode == Mode.TAP && !editing) canvas.scale(0.92f, 0.92f, cx, cy)
        // подсветка значка, на который сейчас бросят приложение
        if (hover === item && SystemClock.uptimeMillis() - hoverSince > FOLDER_DELAY) {
            panel(canvas, RectF(box).apply { inset(-dp(9f), -dp(9f)) }, size * 0.34f, 0x66FFFFFF)
        }
        val name = when (item) {
            is Item.App -> {
                val app = apps[item.id]
                if (app != null) bitmap(canvas, app.icon, box)
                app?.label.orEmpty()
            }
            is Item.Folder -> {
                drawFolderIcon(canvas, item.apps, box)
                item.name
            }
        }
        if (label && name.isNotEmpty()) {
            text(canvas, name, cx, box.bottom + dp(17f), 12f, maxWidth = cellW - dp(4f), shadow = true)
        }
        canvas.restoreToCount(save)
        if (editing && touchable && item is Item.App) {
            val app = apps[item.id]
            if (app != null) {
                paint.color = 0xEEDADADF.toInt()
                canvas.drawCircle(box.left + dp(3f), box.top + dp(3f), dp(10f), paint)
                paint.color = 0xFF222222.toInt()
                canvas.drawRect(box.left - dp(2f), box.top + dp(2f), box.left + dp(8f), box.top + dp(4f), paint)
                hits.add(Hit(
                    RectF(box.left - dp(12f), box.top - dp(12f), box.left + dp(18f), box.top + dp(18f)),
                    null, null,
                ) { host.uninstall(app) })
            }
        }
        if (touchable) hits.add(Hit(RectF(box).apply { bottom += dp(22f) }, item, (item as? Item.App)?.let { apps[it.id] }))
    }

    private fun drawFolderIcon(canvas: Canvas, ids: List<String>, box: RectF) {
        panel(canvas, box, box.width() * 0.26f, 0x66FFFFFF)
        val pad = box.width() * 0.11f
        val gap = box.width() * 0.05f
        val mini = (box.width() - 2 * pad - 2 * gap) / 3
        ids.take(9).forEachIndexed { i, id ->
            val x = box.left + pad + (i % 3) * (mini + gap)
            val y = box.top + pad + (i / 3) * (mini + gap)
            apps[id]?.let { bitmap(canvas, it.icon, RectF(x, y, x + mini, y + mini)) }
        }
    }

    private fun drawWidgets(canvas: Canvas, x: Float) {
        val side = dp(12f) + (cellW - iconSize) / 2
        val gap = dp(18f)
        val w = (width - 2 * side - gap) / 2
        val h = minOf(w, 2 * cellH - dp(34f))
        val background = if (prefs.darkWidgets) 0x991C1C1E.toInt() else 0x22FFFFFF
        val now = Calendar.getInstance()

        val clock = RectF(x + side, gridTop, x + side + w, gridTop + h)
        panel(canvas, clock, dp(24f), background)
        dial(canvas, clock.centerX(), clock.centerY(), minOf(w, h) * 0.42f, now)

        val power = RectF(clock.right + gap, gridTop, clock.right + gap + w, gridTop + h)
        panel(canvas, power, dp(24f), background)
        val r = minOf(w, h) * 0.17f
        for (i in 0 until 4) {
            val cx = power.left + w * if (i % 2 == 0) 0.29f else 0.71f
            val cy = power.top + h * if (i / 2 == 0) 0.29f else 0.71f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(5.5f)
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = 0x38FFFFFF
            canvas.drawCircle(cx, cy, r, paint)
            if (i > 0) continue
            paint.color = if (battery <= 20 && !charging) 0xFFFF453A.toInt() else 0xFF30D158.toInt()
            canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, battery * 3.6f, false, paint)
            // телефон в середине кольца
            paint.strokeWidth = dp(1.8f)
            paint.color = -1
            canvas.drawRoundRect(cx - r * 0.3f, cy - r * 0.52f, cx + r * 0.3f, cy + r * 0.52f, dp(3f), dp(3f), paint)
            canvas.drawLine(cx - r * 0.1f, cy - r * 0.34f, cx + r * 0.1f, cy - r * 0.34f, paint)
        }
        paint.style = Paint.Style.FILL

        if (abs(x) < 1f) {
            hits.add(Hit(clock, null, null) { host.openClock() })
            hits.add(Hit(power, null, null) { host.openBattery() })
        }
        if (prefs.labels) {
            text(canvas, "Часы", clock.centerX(), clock.bottom + dp(17f), 12f, shadow = true)
            text(canvas, "$battery% · Батарея", power.centerX(), power.bottom + dp(17f), 12f, shadow = true)
        }
    }

    private fun dial(canvas: Canvas, cx: Float, cy: Float, r: Float, now: Calendar) {
        paint.style = Paint.Style.FILL
        paint.color = 0xF7FFFFFF.toInt()
        canvas.drawCircle(cx, cy, r, paint)
        for (i in 1..12) {
            val a = Math.PI * i / 6
            text(canvas, "$i", cx + (sin(a) * r * 0.77f).toFloat(), cy - (cos(a) * r * 0.77f).toFloat() + r * 0.055f,
                r * 0.155f / d, 0xFF111114.toInt())
        }
        fun hand(turn: Float, length: Float, width: Float, color: Int) {
            val a = turn * 2 * Math.PI
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = width
            paint.color = color
            canvas.drawLine(cx, cy, cx + (sin(a) * length).toFloat(), cy - (cos(a) * length).toFloat(), paint)
        }
        val minutes = now.get(Calendar.MINUTE)
        hand((now.get(Calendar.HOUR) + minutes / 60f) / 12f, r * 0.44f, dp(3.6f), 0xFF111114.toInt())
        hand(minutes / 60f, r * 0.66f, dp(2.6f), 0xFF111114.toInt())
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFF9F0A.toInt()
        canvas.drawCircle(cx, cy, dp(3.2f), paint)
    }

    private fun dockBox() = RectF(dp(12f), dockTop, width - dp(12f), dockTop + dockHeight)

    private fun drawDock(canvas: Canvas, shift: Float) {
        val box = dockBox().apply { offset(shift, 0f) }
        panel(canvas, box, dp(36f), 0x30FFFFFF)
        val step = box.width() / maxOf(1, layout.dock.size)
        layout.dock.forEachIndexed { i, item ->
            if (item !== drag) drawItem(canvas, item, box.left + step * (i + 0.5f), box.centerY(), false, shift == 0f)
        }
    }

    private fun drawDots(canvas: Canvas, shift: Float) {
        val count = layout.pages.size
        if (count == 1 && !editing) {
            val pill = RectF(width / 2 - dp(42f) + shift, dotsY - dp(14f), width / 2 + dp(42f) + shift, dotsY + dp(14f))
            panel(canvas, pill, dp(14f), 0x33FFFFFF)
            text(canvas, "Поиск", pill.centerX() + dp(8f), dotsY + dp(4.5f), 13f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1.6f)
            paint.color = -1
            val lens = pill.centerX() - dp(20f)
            canvas.drawCircle(lens, dotsY - dp(1f), dp(4f), paint)
            canvas.drawLine(lens + dp(3f), dotsY + dp(2f), lens + dp(6f), dotsY + dp(5f), paint)
            paint.style = Paint.Style.FILL
            if (shift == 0f) hits.add(Hit(pill, null, null) { host.search() })
            return
        }
        val gap = dp(15f)
        val start = width / 2 - (count - 1) * gap / 2 + shift
        for (i in 0 until count) {
            paint.color = if (i == page) -1 else 0x66FFFFFF
            canvas.drawCircle(start + i * gap, dotsY, dp(3.5f), paint)
        }
    }

    private fun drawEditButtons(canvas: Canvas) {
        fun button(label: String, left: Float, w: Float, action: () -> Unit) {
            val box = RectF(left, topInset + dp(2f), left + w, topInset + dp(30f))
            panel(canvas, box, dp(14f), 0xB3505058.toInt())
            text(canvas, label, box.centerX(), box.centerY() + dp(4.5f), 13f)
            hits.add(0, Hit(box, null, null, action))
        }
        button("Настройки", dp(14f), dp(100f)) { finishEditing(); host.settings() }
        button("Готово", width - dp(94f), dp(80f)) { finishEditing() }
    }

    private fun categories(): List<Pair<String, List<AppInfo>>> = apps.values
        .groupBy { it.category }
        .map { (name, list) -> name to list.sortedBy { it.label.lowercase() } }
        .sortedByDescending { it.second.size }

    private fun drawLibrary(canvas: Canvas, x: Float) {
        paint.color = 0x55000000
        canvas.drawRect(x, 0f, x + width, height.toFloat(), paint)
        val visible = abs(x) < 1f

        val bar = RectF(x + dp(20f), topInset + dp(14f), x + width - dp(20f), topInset + dp(56f))
        panel(canvas, bar, dp(14f), 0x40FFFFFF)
        text(canvas, "Библиотека приложений", bar.centerX(), bar.centerY() + dp(5.5f), 15f, 0xCCFFFFFF.toInt())
        if (visible) hits.add(Hit(bar, null, null) { host.search() })

        val side = dp(20f)
        val gap = dp(18f)
        val w = (width - 2 * side - gap) / 2
        val rowH = w + dp(34f)
        val top = bar.bottom + dp(18f)
        val groups = categories()
        val content = (groups.size + 1) / 2 * rowH
        libraryScroll = libraryScroll.coerceIn(0f, maxOf(0f, content - (height - bottomInset - top)))

        val save = canvas.save()
        canvas.clipRect(x, top - dp(8f), x + width, height.toFloat())
        groups.forEachIndexed { i, (name, list) ->
            val left = x + side + (i % 2) * (w + gap)
            val y = top + (i / 2) * rowH - libraryScroll
            if (y > height || y + rowH < 0) return@forEachIndexed
            val box = RectF(left, y, left + w, y + w)
            panel(canvas, box, dp(24f), 0x40FFFFFF)
            val pad = w * 0.1f
            val cell = (w - 3 * pad) / 2
            val open = { openFolder(Item.Folder(-1, name, list.map { it.id }.toMutableList())) }
            for (slot in 0 until minOf(4, list.size)) {
                val cl = left + pad + (slot % 2) * (cell + pad)
                val ct = y + pad + (slot / 2) * (cell + pad)
                val icon = RectF(cl, ct, cl + cell, ct + cell)
                if (slot == 3 && list.size > 4) {
                    drawFolderIcon(canvas, list.drop(3).map { it.id }, icon)
                    if (visible) hits.add(Hit(icon, null, null, open))
                } else {
                    bitmap(canvas, list[slot].icon, icon)
                    if (visible) hits.add(Hit(icon, null, list[slot]))
                }
            }
            text(canvas, name, box.centerX(), box.bottom + dp(19f), 13f, shadow = true)
            if (visible) hits.add(Hit(box, null, null, open))
        }
        canvas.restoreToCount(save)
    }

    private fun openFolder(value: Item.Folder) {
        folder = value
        folderTime = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Возвращает true, пока папка раскрывается. */
    private fun drawFolder(canvas: Canvas): Boolean {
        val f = folder ?: return false
        hits.clear()
        val t = ((SystemClock.uptimeMillis() - folderTime) / 250f).coerceIn(0f, 1f)
        val grow = 1f - (1f - t) * (1f - t) * (1f - t)
        paint.color = ((0x99 * grow).toInt() shl 24)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        hits.add(Hit(RectF(0f, 0f, width.toFloat(), height.toFloat()), null, null) { folder = null })

        val perRow = 3
        val w = width - dp(56f)
        val cw = w / perRow
        val ch = iconSize + dp(42f)
        val count = f.apps.size
        val lines = (count + perRow - 1) / perRow
        val maxH = height - topInset - bottomInset - dp(160f)
        val scale = minOf(1f, maxH / (lines * ch + dp(28f)))
        val h = (lines * ch + dp(28f))
        val box = RectF(dp(28f), height / 2f - h / 2, dp(28f) + w, height / 2f + h / 2)

        val save = canvas.save()
        val s = (0.6f + 0.4f * grow) * scale
        canvas.scale(s, s, width / 2f, height / 2f)
        panel(canvas, box, dp(38f), 0x59FFFFFF)
        hits.add(Hit(RectF(box), null, null) {})
        text(canvas, f.name, width / 2f, box.top - dp(22f), 28f, maxWidth = w, shadow = true)
        if (f.number >= 0) {
            hits.add(Hit(RectF(box.left, box.top - dp(60f), box.right, box.top), null, null) { host.rename(f) })
        }
        f.apps.forEachIndexed { i, id ->
            val app = apps[id] ?: return@forEachIndexed
            val cx = box.left + (i % perRow) * cw + cw / 2
            val cy = box.top + dp(18f) + (i / perRow) * ch + iconSize / 2
            val icon = RectF(cx - iconSize / 2, cy - iconSize / 2, cx + iconSize / 2, cy + iconSize / 2)
            bitmap(canvas, app.icon, icon)
            text(canvas, app.label, cx, icon.bottom + dp(17f), 12f, maxWidth = cw - dp(6f))
            // зоны нажатия считаем с учётом масштаба панели
            val hit = RectF(icon).apply { bottom += dp(22f) }
            val zone = RectF(
                width / 2f + (hit.left - width / 2f) * s, height / 2f + (hit.top - height / 2f) * s,
                width / 2f + (hit.right - width / 2f) * s, height / 2f + (hit.bottom - height / 2f) * s,
            )
            hits.add(Hit(zone, null, app))
        }
        canvas.restoreToCount(save)
        return t < 1f
    }

    // ---------- касания ----------

    private fun hitAt(x: Float, y: Float): Hit? {
        // кнопки «−», «Готово» и «Настройки» важнее значков под ними
        if (editing && folder == null) hits.firstOrNull { it.action != null && it.box.contains(x, y) }?.let { return it }
        return if (folder != null) hits.lastOrNull { it.box.contains(x, y) }
        else hits.firstOrNull { it.box.contains(x, y) }
    }

    private val longPress = Runnable {
        if (mode != Mode.TAP) return@Runnable
        longPressed = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val hit = downHit
        val item = hit?.item
        when {
            item != null && folder == null -> {
                editing = true
                mode = Mode.DRAG
                drag = item
                dragX = lastX
                dragY = lastY
            }
            hit?.app != null -> {
                mode = Mode.DONE
                host.appMenu(hit.app, folder?.takeIf { it.number >= 0 })
            }
            folder == null && page < libraryPage -> {
                editing = true
                mode = Mode.DONE
            }
        }
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                lastX = x
                lastY = y
                longPressed = false
                mode = Mode.TAP
                downHit = hitAt(x, y)
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                handler.postDelayed(longPress, if (editing) 120L else 400L)
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                if (mode == Mode.TAP && hypot(x - downX, y - downY) > slop) {
                    handler.removeCallbacks(longPress)
                    mode = when {
                        folder != null -> Mode.DONE
                        abs(x - downX) > abs(y - downY) -> Mode.PAGE
                        page == libraryPage -> Mode.SCROLL
                        y - downY > 0 && !editing -> {
                            host.search()
                            Mode.DONE
                        }
                        else -> Mode.DONE
                    }
                }
                when (mode) {
                    Mode.PAGE -> {
                        var next = offset - (x - lastX)
                        // за краями тянется с сопротивлением
                        if (next < 0 || next > libraryPage * width) next = offset - (x - lastX) / 3
                        offset = next
                    }
                    Mode.SCROLL -> libraryScroll -= y - lastY
                    Mode.DRAG -> {
                        dragX = x
                        dragY = y
                    }
                    else -> {}
                }
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                // на загруженном телефоне свайп может прийти без промежуточных движений
                if (mode == Mode.TAP && !longPressed && hypot(x - downX, y - downY) > slop * 2) {
                    mode = Mode.DONE
                    if (folder == null && abs(x - downX) > abs(y - downY)) setPage(page + if (x < downX) 1 else -1)
                }
                android.util.Log.i("ioshome", "up mode=$mode page=$page of $libraryPage dx=${x - downX} dy=${y - downY}")
                when (mode) {
                    Mode.TAP -> if (!longPressed) tap(downHit)
                    Mode.PAGE -> {
                        velocity?.addMovement(event)
                        velocity?.computeCurrentVelocity(1000)
                        val speed = velocity?.xVelocity ?: 0f
                        val next = when {
                            speed < -dp(400f) -> page + 1
                            speed > dp(400f) -> page - 1
                            else -> (offset / width).roundToInt()
                        }
                        setPage(next.coerceIn(page - 1, page + 1))
                    }
                    Mode.DRAG -> drop()
                    else -> {}
                }
                finishTouch()
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        invalidate()
        return true
    }

    private fun finishTouch() {
        velocity?.recycle()
        velocity = null
        downHit = null
        mode = Mode.NONE
    }

    private fun cancel() {
        handler.removeCallbacks(longPress)
        if (drag != null) {
            drag = null
            hover = null
            layout.normalize(::capacity)
        }
        finishTouch()
    }

    private fun tap(hit: Hit?) {
        if (hit == null) {
            if (editing) finishEditing()
            return
        }
        val item = hit.item
        when {
            hit.action != null -> hit.action.invoke()
            item is Item.Folder -> openFolder(item)
            hit.app != null && !editing -> host.launch(hit.app)
        }
    }

    // ---------- перетаскивание ----------

    /** Каждый кадр: папка, перестановка или переход на соседнюю страницу. */
    private fun updateHover() {
        val item = drag ?: return
        val now = SystemClock.uptimeMillis()
        val edge = when {
            dragX < dp(24f) -> -1
            dragX > width - dp(24f) -> 1
            else -> 0
        }
        if (edge != 0) {
            if (edgeSince == 0L) edgeSince = now
            else if (now - edgeSince > 600) {
                edgeSince = now
                if (edge > 0 && page == layout.pages.lastIndex && layout.pages[page].any { it !== item }) {
                    layout.pages.add(mutableListOf())
                }
                setPage((page + edge).coerceIn(0, layout.pages.lastIndex))
            }
            return
        }
        edgeSince = 0L
        if (abs(target - offset) > 1f) return

        val over = hits.firstOrNull {
            it.item != null && it.item !== item &&
                hypot(dragX - it.box.centerX(), dragY - (it.box.top + iconSize / 2)) < iconSize * 0.42f
        }?.item
        if (over != null && item is Item.App) {
            if (hover !== over) {
                hover = over
                hoverSince = now
            }
            return
        }
        hover = null

        if (dragY > dockTop - dp(10f)) {
            val others = layout.dock.filter { it !== item }
            if (others.size >= 4) return
            val index = (dragX / (width / (others.size + 1f))).toInt().coerceIn(0, others.size)
            moveAfterDelay(item, layout.dock, index, now)
        } else {
            val list = layout.pages[page]
            val shift = if (page == 0 && prefs.widgets) 2 else 0
            val col = ((dragX - dp(12f)) / cellW).toInt().coerceIn(0, columns - 1)
            val row = (((dragY - gridTop) / cellH).toInt() - shift).coerceAtLeast(0)
            val others = list.count { it !== item }
            moveAfterDelay(item, list, (row * columns + col).coerceAtMost(others), now)
        }
    }

    private fun moveAfterDelay(item: Item, list: MutableList<Item>, index: Int, now: Long) {
        val place = "${System.identityHashCode(list)}:$index"
        if (place != pending) {
            pending = place
            pendingSince = now
        } else if (now - pendingSince > 280) move(item, list, index)
    }

    private fun move(item: Item, list: MutableList<Item>, index: Int) {
        if (list.indexOf(item) == index) return
        layout.remove(item)
        list.add(index.coerceIn(0, list.size), item)
    }

    private fun drop() {
        val item = drag ?: return
        val over = hover
        // отпустили раньше задержки: значок всё равно встаёт туда, куда его вели
        if (over == null) pendingSince = 0L
        if (over == null && pending.isNotEmpty()) updateHover()
        pending = ""
        drag = null
        hover = null
        if (over != null && item is Item.App && SystemClock.uptimeMillis() - hoverSince > FOLDER_DELAY) {
            layout.merge(item, over)
        }
        positions[item.key] = floatArrayOf(dragX, dragY)
        // подержали и отпустили, не двигая: меню приложения
        if (hypot(dragX - downX, dragY - downY) < slop * 2 && item is Item.App) {
            apps[item.id]?.let { host.appMenu(it, null) }
        }
        val before = layout.pages.getOrNull(page)
        layout.normalize(::capacity)
        val now = layout.pages.indexOfFirst { it === before }
        setPage(if (now >= 0) now else minOf(page, layout.pages.lastIndex))
        host.save()
    }

    private companion object {
        const val FOLDER_DELAY = 450L
    }
}
