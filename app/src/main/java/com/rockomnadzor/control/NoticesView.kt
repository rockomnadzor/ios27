package com.rockomnadzor.control

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import java.util.Date
import kotlin.math.abs
import kotlin.math.min

/** Список уведомлений стеклянными карточками вместо системной шторки. */
@SuppressLint("ViewConstructor")
class NoticesView(context: Context, private val close: () -> Unit) : View(context), Sheet {
    private class Action(val title: String, val intent: PendingIntent) {
        val box = RectF()
    }

    private class Card(val key: String) {
        var app = ""
        var icon: Drawable? = null
        var time = ""
        var title: StaticLayout? = null
        var text: StaticLayout? = null
        var open: PendingIntent? = null
        var clearable = true
        var autoCancel = false
        var actions = emptyList<Action>()
        var height = 0f
        /** Место в списке без учёта прокрутки. */
        var top = 0f
        /** Где карточка нарисована сейчас: догоняет [top], когда соседние исчезают. */
        var shown = Float.NaN
        /** Сдвиг вбок под пальцем и при уезде. */
        var side = 0f
        var sideTo = 0f
        var gone = false
    }

    private val style = Style(context)
    private val theme = PanelService.prefs(context).getInt("theme", Style.LIQUID)
    private val refraction = style.flag(Style.REFRACTION)
    private val d = resources.displayMetrics.density
    private val sp = d * resources.configuration.fontScale.coerceIn(0.85f, 1.3f)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private var lens: Lens? = null
    override var blurred = false
    override var backdrop: Glass? = null
        set(value) {
            field = value
            lens = if (value != null && Build.VERSION.SDK_INT >= 33) Lens(value, style) else null
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bold = Typeface.create(Typeface.createFromAsset(context.assets, "fonts/inter.ttf"), 600, false)
    private val plain = Typeface.createFromAsset(context.assets, "fonts/inter.ttf")
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = bold
        textSize = 15f * sp
        color = -1
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = plain
        textSize = 14f * sp
        color = 0xF2FFFFFF.toInt()
    }
    private val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = plain
        textSize = 12f * sp
        color = 0xB3FFFFFF.toInt()
    }
    private val world = Matrix()
    private val screen = RectF()
    private val box = RectF()
    private val clearBox = RectF()

    private var cards = emptyList<Card>()
    private var margin = 0f
    private var span = 0f
    private val headerTop = 44 * d
    private val listTop = headerTop + 64 * d
    private var contentHeight = 0f
    private var scroll = 0f
    private val scroller = OverScroller(context)
    /** Насколько окно оттянуто вверх или вниз сверх положения «открыто», в пикселях. */
    private var lift = 0f

    private var appear = 0f
    private var closing = false
    private var following = false
    private var followTo = 0f
    private var frame = 0L

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var axis = 0
    private var touched: Card? = null
    private var velocity: VelocityTracker? = null

    override fun follow(fraction: Float) {
        following = true
        followTo = fraction.coerceIn(0f, 1f)
        animateNow()
    }

    override fun settle(open: Boolean) {
        following = false
        if (!open) dismiss() else animateNow()
    }

    private fun dismiss() {
        if (closing) return
        closing = true
        following = false
        animateNow()
    }

    private fun animateNow() {
        if (frame == 0L) frame = System.nanoTime()
        postInvalidateOnAnimation()
    }

    private fun allowed() = context.getSystemService(android.app.NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(context, MediaListener::class.java))

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isFocusableInTouchMode = true
        requestFocus()
        MediaListener.changed = { reload() }
        if (MediaListener.instance == null && allowed()) {
            NotificationListenerService.requestRebind(ComponentName(context, MediaListener::class.java))
        }
        reload()
    }

    override fun onDetachedFromWindow() {
        MediaListener.changed = null
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        span = min(w - 28 * d, 420 * d)
        margin = (w - span) / 2
        reload()
    }

    private fun reload() {
        if (span <= 0f) return
        val all = MediaListener.instance?.let { runCatching { it.activeNotifications }.getOrNull() }.orEmpty()
        // сводку группы показываем, только если кроме неё в группе ничего нет
        val filled = all.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .map { it.groupKey }.toSet()
        val before = cards.associateBy { it.key }
        cards = all.asSequence()
            .filter { it.packageName != context.packageName }
            .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 || it.groupKey !in filled }
            .sortedByDescending { it.postTime }
            .mapNotNull { build(it) }
            .onEach { card ->
                before[card.key]?.let {
                    card.shown = it.shown
                    card.side = it.side
                    card.sideTo = it.sideTo
                    card.gone = it.gone
                    if (touched === it) touched = card
                }
            }
            .toList() +
            // смахнутые доезжают за край, даже если система их уже убрала
            before.values.filter { old -> old.gone && abs(old.sideTo - old.side) > 0.5f &&
                all.none { it.key == old.key } }
        arrange()
        animateNow()
    }

    private fun label(packageName: String): String = runCatching {
        val manager = context.packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault("Приложение")

    private fun wrap(value: CharSequence, paint: TextPaint, width: Int, lines: Int) =
        StaticLayout.Builder.obtain(value, 0, value.length, paint, width)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()

    private fun build(source: StatusBarNotification): Card? {
        val note = source.notification
        val extras = note.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return null
        val card = Card(source.key)
        card.app = label(source.packageName)
        card.icon = runCatching { context.packageManager.getApplicationIcon(source.packageName) }.getOrNull()
        card.time = if (DateUtils.isToday(source.postTime)) DateFormat.getTimeFormat(context).format(Date(source.postTime))
        else DateFormat.format("d MMM", source.postTime).toString()
        card.open = note.contentIntent
        card.clearable = source.isClearable
        card.autoCancel = note.flags and Notification.FLAG_AUTO_CANCEL != 0
        // действия с вводом текста здесь не поддерживаются: клавиатуре некуда печатать
        card.actions = note.actions.orEmpty()
            .filter { it.remoteInputs.isNullOrEmpty() && !it.title.isNullOrBlank() && it.actionIntent != null }
            .take(3)
            .map { Action(it.title.toString(), it.actionIntent) }
        val width = (span - 76 * d).toInt().coerceAtLeast(1)
        val timeWidth = smallPaint.measureText(card.time) + 8 * d
        card.title = wrap(title.ifEmpty { card.app }, titlePaint, (width - timeWidth).toInt().coerceAtLeast(1), 1)
        card.text = if (text.isEmpty()) null else wrap(text, textPaint, width, 4)
        var height = 12 * d + 15 * sp + card.title!!.height + (card.text?.height ?: 0) + 14 * d
        if (card.actions.isNotEmpty()) height += 40 * d
        card.height = height.coerceAtLeast(66 * d)
        return card
    }

    private fun arrange() {
        var y = listTop
        for (card in cards) {
            if (card.gone) continue
            card.top = y
            y += card.height + 10 * d
        }
        contentHeight = y + 24 * d
        scroll = scroll.coerceIn(0f, limit())
    }

    private fun limit() = (contentHeight - height).coerceAtLeast(0f)

    override fun onDraw(canvas: Canvas) {
        var moving = false
        val now = System.nanoTime()
        val step = if (frame == 0L) 0f else min((now - frame) / 1e9f, 0.05f) * style.part(Style.SPEED)
        frame = now
        val goal = if (closing) 0f else if (following) followTo else 1f
        appear += (goal - appear) * min(1f, step * if (following) 40f else 14f)
        if (abs(goal - appear) > 0.003f) moving = true else appear = goal
        if (closing && appear <= 0.003f) {
            post { close() }
            return
        }
        if (scroller.computeScrollOffset()) {
            scroll = scroller.currY.toFloat().coerceIn(0f, limit())
            moving = true
        }
        if (axis == 0 && lift != 0f) {
            lift -= lift * min(1f, step * 14f)
            if (abs(lift) < 0.5f) lift = 0f else moving = true
        }
        val shown = appear.coerceIn(0f, 1f)
        drawBackdrop(canvas, shown)

        val slide = (shown - 1f) * height * 0.6f + lift
        canvas.save()
        canvas.translate(0f, slide)
        world.setTranslate(0f, slide)
        val alpha = (255 * shown).toInt()
        if (cards.isEmpty()) {
            empty(canvas, alpha)
        } else {
            var removed = false
            for (card in cards) {
                if (card.shown.isNaN()) card.shown = card.top
                card.shown += (card.top - card.shown) * min(1f, step * 16f)
                if (abs(card.top - card.shown) > 0.5f) moving = true
                if (card !== touched || axis != 1) card.side += (card.sideTo - card.side) * min(1f, step * 18f)
                if (abs(card.sideTo - card.side) > 0.5f) moving = true
                else if (card.gone && card.height > 0f) removed = true
                val y = card.shown - scroll
                if (y > height || y + card.height < 0 || (card.gone && abs(card.side) >= width)) continue
                drawCard(canvas, card, y, alpha)
            }
            if (removed) {
                cards = cards.filterNot { it.gone && abs(it.sideTo - it.side) <= 0.5f }
                // ещё кадр: после последней карточки надо нарисовать «Нет уведомлений»
                moving = true
            }
        }
        header(canvas, alpha)
        canvas.restore()
        if (moving) postInvalidateOnAnimation() else frame = 0L
    }

    private fun drawBackdrop(canvas: Canvas, shown: Float) {
        val image = backdrop?.takeIf { (it.width > it.height) == (width > height) }
        if (image != null) {
            paint.reset()
            paint.isFilterBitmap = true
            screen.set(0f, 0f, image.width.toFloat(), image.height.toFloat())
            val blur = style.part(Style.BLUR)
            if (blur < 1f) {
                paint.alpha = (255 * shown).toInt()
                canvas.drawBitmap(image.sharp, null, screen, paint)
            }
            paint.alpha = (255 * shown * blur).toInt()
            canvas.drawBitmap(image.soft, null, screen, paint)
        }
        val extra = if (image != null || blurred) 0f else 0.4f
        val dim = (255 * (style.part(Style.DIM) * 0.8f + extra).coerceAtMost(0.95f) * shown).toInt()
        val tone = Style.backgrounds.getOrElse(PanelService.prefs(context).getInt("background", 0)) { Style.backgrounds[0] }
        canvas.drawColor((dim shl 24) or tone.second)
    }

    /** Стекло того же вида, что и плитки в пункте управления. */
    private fun glass(canvas: Canvas, rect: RectF, radius: Float, alpha: Int) {
        paint.reset()
        paint.isAntiAlias = true
        if (theme == Style.DARK) {
            paint.color = ((0x99 * alpha / 255) shl 24) or 0x101014
            canvas.drawRoundRect(rect, radius, radius, paint)
            return
        }
        val liquid = lens.takeIf { theme == Style.LIQUID && refraction }
        val fits = backdrop?.let { (it.width > it.height) == (width > height) } == true
        if (liquid != null && fits && canvas.isHardwareAccelerated && Build.VERSION.SDK_INT >= 33) {
            paint.color = -1
            paint.alpha = alpha
            paint.shader = liquid.shader(rect, radius, world, d)
            canvas.drawRoundRect(rect, radius, radius, paint)
            return
        }
        paint.color = ((0x34 * alpha / 255) shl 24) or 0xFFFFFF
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = d
        paint.color = -1
        paint.alpha = alpha
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0x90FFFFFF.toInt(), 0x14FFFFFF, 0x10FFFFFF, 0x70FFFFFF),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, radius, radius, paint)
    }

    private fun write(canvas: Canvas, value: String, x: Float, y: Float, size: Float, face: Typeface,
        color: Int, alpha: Int, align: Paint.Align = Paint.Align.LEFT) {
        paint.reset()
        paint.isAntiAlias = true
        paint.typeface = face
        paint.textSize = size
        paint.textAlign = align
        paint.color = color
        paint.alpha = (color ushr 24) * alpha / 255
        canvas.drawText(value, x, y, paint)
    }

    private fun header(canvas: Canvas, alpha: Int) {
        // карточки уходят под заголовок: прячем их под затемнением
        if (scroll > 0f) {
            paint.reset()
            paint.shader = LinearGradient(0f, listTop - 40 * d, 0f, listTop,
                (0xE6 * alpha / 255) shl 24, 0, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, -height.toFloat(), width.toFloat(), listTop, paint)
        }
        write(canvas, "Уведомления", margin + 4 * d, headerTop + 30 * d, 28 * sp, bold, -1, alpha)
        if (cards.any { it.clearable && !it.gone }) {
            val w = 108 * d
            clearBox.set(margin + span - w, headerTop + 4 * d, margin + span, headerTop + 40 * d)
            glass(canvas, clearBox, 18 * d, alpha)
            write(canvas, "Очистить", clearBox.centerX(), clearBox.centerY() + 5 * sp, 14 * sp, bold, -1, alpha,
                Paint.Align.CENTER)
        } else {
            clearBox.setEmpty()
        }
    }

    private fun empty(canvas: Canvas, alpha: Int) {
        val access = allowed()
        box.set(margin, listTop, margin + span, listTop + 86 * d)
        glass(canvas, box, 26 * d, alpha)
        val x = box.centerX()
        if (access) {
            write(canvas, "Нет уведомлений", x, box.centerY() + 6 * sp, 16 * sp, bold, -1, alpha, Paint.Align.CENTER)
        } else {
            write(canvas, "Нет доступа к уведомлениям", x, box.centerY() - 3 * sp, 16 * sp, bold, -1, alpha,
                Paint.Align.CENTER)
            write(canvas, "Нажми, чтобы включить", x, box.centerY() + 19 * sp, 14 * sp, plain,
                0xB3FFFFFF.toInt(), alpha, Paint.Align.CENTER)
        }
    }

    private fun drawCard(canvas: Canvas, card: Card, y: Float, alpha: Int) {
        val x = margin + card.side
        val fade = (alpha * (1f - (abs(card.side) / width).coerceIn(0f, 1f) * 0.8f)).toInt()
        box.set(x, y, x + span, y + card.height)
        glass(canvas, box, 26 * d, fade)
        card.icon?.let {
            val top = (y + 14 * d).toInt()
            it.setBounds((x + 14 * d).toInt(), top, (x + 52 * d).toInt(), top + (38 * d).toInt())
            it.alpha = fade
            it.draw(canvas)
        }
        val textX = x + 62 * d
        var line = y + 12 * d
        write(canvas, card.app, textX, line + 11 * sp, 12 * sp, plain, 0xB3FFFFFF.toInt(), fade)
        write(canvas, card.time, x + span - 16 * d, line + 11 * sp, 12 * sp, plain, 0xB3FFFFFF.toInt(), fade,
            Paint.Align.RIGHT)
        line += 15 * sp
        for (part in listOfNotNull(card.title, card.text)) {
            part.paint.alpha = (if (part === card.title) 255 else 242) * fade / 255
            canvas.save()
            canvas.translate(textX, line)
            part.draw(canvas)
            canvas.restore()
            line += part.height
        }
        if (card.actions.isEmpty()) return
        val gap = 8 * d
        val each = (span - 76 * d - gap * (card.actions.size - 1)) / card.actions.size
        card.actions.forEachIndexed { index, action ->
            val start = textX + index * (each + gap)
            val top = y + card.height - 46 * d
            action.box.set(start, top, start + each, top + 34 * d)
            paint.reset()
            paint.isAntiAlias = true
            paint.color = ((0x2E * fade / 255) shl 24) or 0xFFFFFF
            canvas.drawRoundRect(action.box, 17 * d, 17 * d, paint)
            smallPaint.textSize = 13 * sp
            val title = TextUtils.ellipsize(action.title, smallPaint, each - 12 * d, TextUtils.TruncateAt.END).toString()
            smallPaint.textSize = 12 * sp
            write(canvas, title, action.box.centerX(), action.box.centerY() + 5 * sp, 13 * sp, bold, -1, fade,
                Paint.Align.CENTER)
        }
    }

    private fun cardAt(x: Float, y: Float) = cards.firstOrNull {
        !it.gone && y >= listTop - 4 * d && x >= margin && x <= margin + span &&
            y + scroll >= it.top && y + scroll <= it.top + it.height
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (closing) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                following = false
                scroller.forceFinished(true)
                downX = event.x
                downY = event.y
                lastY = event.y
                axis = 0
                touched = cardAt(event.x, event.y)
                velocity?.recycle()
                velocity = VelocityTracker.obtain().apply { addMovement(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                val dx = event.x - downX
                val dy = event.y - downY
                if (axis == 0 && (abs(dx) > slop || abs(dy) > slop)) {
                    axis = if (abs(dx) > abs(dy) && touched != null) 1 else 2
                    lastY = event.y
                }
                if (axis == 1) {
                    // несмахиваемое уведомление поддаётся только чуть-чуть
                    touched?.let {
                        it.side = if (it.clearable) dx else dx * 0.15f
                        it.sideTo = it.side
                    }
                } else if (axis == 2) {
                    drag(event.y - lastY)
                    lastY = event.y
                }
                animateNow()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocity?.addMovement(event)
                velocity?.computeCurrentVelocity(1000)
                val speedX = velocity?.xVelocity ?: 0f
                val speedY = velocity?.yVelocity ?: 0f
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                val card = touched
                if (axis == 1 && card != null) {
                    val far = abs(card.side) > span * 0.35f || (abs(speedX) > 900 * d && speedX * card.side > 0)
                    if (!cancelled && far && card.clearable) swipeAway(card) else card.sideTo = 0f
                } else if (axis == 2) {
                    if (!cancelled && (lift < -100 * d || (lift < -20 * d && speedY < -600 * d))) {
                        dismiss()
                    } else if (lift == 0f) {
                        scroller.fling(0, scroll.toInt(), 0, -speedY.toInt(), 0, 0, 0, limit().toInt())
                    }
                } else if (!cancelled) {
                    tap(event.x, event.y)
                }
                axis = 0
                touched = null
                animateNow()
            }
        }
        return true
    }

    /** Сначала прокручивается список, а за его краями двигается всё окно. */
    private fun drag(by: Float) {
        var rest = by
        if (lift != 0f) {
            val next = lift + rest
            if (next * lift > 0) {
                lift = next
                return
            }
            lift = 0f
            rest = next
        }
        val wanted = scroll - rest
        scroll = wanted.coerceIn(0f, limit())
        val over = scroll - wanted
        if (over < 0) lift += over else lift += over * 0.3f
    }

    private fun swipeAway(card: Card) {
        card.gone = true
        card.sideTo = if (card.side < 0) -width.toFloat() else width.toFloat()
        MediaListener.instance?.let { runCatching { it.cancelNotification(card.key) } }
        arrange()
    }

    private fun tap(x: Float, y: Float) {
        if (clearBox.contains(x, y)) {
            buzz()
            cards.filter { it.clearable && !it.gone }.forEachIndexed { index, card ->
                // уезжают лесенкой; к своей очереди карточка могла обновиться, поэтому ищем по ключу
                val key = card.key
                postDelayed({
                    cards.firstOrNull { it.key == key }?.let { swipeAway(it) }
                    animateNow()
                }, index * 45L)
            }
            return
        }
        if (cards.isEmpty() && y in listTop..(listTop + 86 * d) && x in margin..(margin + span)) {
            if (!allowed()) {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            dismiss()
            return
        }
        val card = cardAt(x, y) ?: return dismiss()
        buzz()
        val action = card.actions.firstOrNull { it.box.contains(x, y) }
        if (action != null) {
            send(action.intent)
            return
        }
        val intent = card.open ?: return
        send(intent)
        if (card.autoCancel) MediaListener.instance?.let { runCatching { it.cancelNotification(card.key) } }
        dismiss()
    }

    private fun send(intent: PendingIntent) {
        runCatching {
            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 34) {
                options.pendingIntentBackgroundActivityStartMode =
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            intent.send(context, 0, null, null, null, null, options.toBundle())
        }
    }

    private fun buzz() {
        if (style.flag(Style.HAPTIC)) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) dismiss()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
