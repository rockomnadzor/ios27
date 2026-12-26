package com.rockomnadzor.control

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Пункт управления. Всё рисуется в макете 736×1308. */
@SuppressLint("ViewConstructor")
class PanelView(context: Context, private val close: () -> Unit) : View(context) {
    private class Item(
        val id: String,
        val box: RectF,
        val icon: String = "",
        val iconSize: Float = 48f,
    ) {
        var on = false
        var press = 0f
        var speed = 0f
    }

    private fun circle(id: String, x: Float, y: Float, r: Float, icon: String = id, size: Float = 58f) =
        Item(id, RectF(x - r, y - r, x + r, y + r), icon, size)

    private val cards = listOf(RectF(73f, 161f, 352f, 440f), RectF(384f, 161f, 663f, 440f))
    private val items = listOf(
        circle("plane", 148f, 237f, 51f, size = 52f),
        circle("share", 276f, 237f, 51f, size = 50f),
        circle("wifi", 148f, 364f, 51f, size = 56f),
        circle("cell", 248f, 336f, 23f, size = 30f),
        circle("bluetooth", 304f, 336f, 23f, size = 28f),
        circle("vpn", 248f, 392f, 23f, size = 28f),
        circle("hotspot", 304f, 392f, 23f, size = 28f),
        circle("output", 601f, 224f, 37f, size = 40f),
        circle("prev", 446f, 395f, 38f, size = 52f),
        circle("play", 525f, 395f, 40f, size = 50f),
        circle("next", 601f, 395f, 38f, size = 52f),
        circle("rotation", 135f, 533f, 63f, size = 72f),
        circle("mirror", 290f, 533f, 63f, size = 66f),
        Item("focus", RectF(73f, 627f, 352f, 751f)),
        Item("brightness", RectF(384f, 471f, 508f, 751f), "sun", 52f),
        Item("volume", RectF(539f, 471f, 663f, 751f), "speaker", 52f),
        circle("torch", 135f, 844f, 63f),
        circle("qr", 290f, 844f, 63f),
        circle("battery", 445f, 844f, 63f, size = 66f),
        circle("record", 601f, 844f, 63f),
        circle("contrast", 135f, 999f, 63f),
        circle("shot", 290f, 999f, 63f),
        circle("nfc", 445f, 999f, 63f),
        circle("calc", 601f, 999f, 63f),
        circle("gear", 368f, 1150f, 42f, size = 44f),
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val clip = Path()
    private val font = Typeface.createFromAsset(context.assets, "fonts/inter.ttf")
    private val audio = context.getSystemService(AudioManager::class.java)
    private val camera = context.getSystemService(CameraManager::class.java)
    private val ui = Handler(Looper.getMainLooper())
    private val resolver = context.contentResolver

    private var scale = 1f
    private var left0 = 0f
    private var top0 = 0f
    private var appear = 0f
    private var appearSpeed = 0f
    private var closing = false
    private var frame = 0L

    private var brightness = 0.5f
    private var volume = 0.5f
    private var media: NowPlaying? = null
    private var art: Bitmap? = null
    private var battery = 100
    private var carrier = ""

    private var active: Item? = null
    private var downX = 0f
    private var downY = 0f
    private var startValue = 0f
    private var dragged = false
    private var held = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPress = Runnable {
        val item = active ?: return@Runnable
        held = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        openSettings(item.id)
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != torchId()) return
            item("torch").on = enabled
            invalidate()
        }
    }
    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }
    private val poll = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1500)
        }
    }

    init {
        isFocusableInTouchMode = true
        isHapticFeedbackEnabled = true
    }

    private fun item(id: String) = items.first { it.id == id }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        camera.registerTorchCallback(torch, ui)
        val filter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(changes, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(changes, filter)
        }
        poll.run()
        requestFocus()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            post { windowInsetsController?.hide(android.view.WindowInsets.Type.statusBars()) }
        }
    }

    override fun onDetachedFromWindow() {
        camera.unregisterTorchCallback(torch)
        context.unregisterReceiver(changes)
        ui.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private fun global(name: String) = Settings.Global.getInt(resolver, name, 0)
    private fun system(name: String, fallback: Int) = Settings.System.getInt(resolver, name, fallback)

    private val maxBrightness: Int by lazy {
        val id = resources.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
        if (id != 0) resources.getInteger(id) else 255
    }

    /** Читает всё, что можно узнать без особых прав. */
    private fun refresh() {
        item("plane").on = global(Settings.Global.AIRPLANE_MODE_ON) != 0
        item("wifi").on = context.applicationContext.getSystemService(WifiManager::class.java).isWifiEnabled
        item("cell").on = global("mobile_data") != 0
        item("bluetooth").on = global("bluetooth_on") != 0
        item("rotation").on = system(Settings.System.ACCELEROMETER_ROTATION, 1) == 0
        item("focus").on = global("zen_mode") != 0
        item("battery").on = context.getSystemService(PowerManager::class.java).isPowerSaveMode
        item("contrast").on = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        item("nfc").on = runCatching { NfcAdapter.getDefaultAdapter(context)?.isEnabled == true }.getOrDefault(false)
        Shell.run(context, "pidof screenrecord") {
            item("record").on = it.isNotBlank()
            invalidate()
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (active?.id != "volume") volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        if (active?.id != "brightness") {
            brightness = sqrt((system(Settings.System.SCREEN_BRIGHTNESS, 128).toFloat() / maxBrightness).coerceIn(0f, 1f))
        }
        media = NowPlaying.read(context)
        art = media?.art
        battery = context.getSystemService(BatteryManager::class.java)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        carrier = context.getSystemService(TelephonyManager::class.java).networkOperatorName.orEmpty()
        invalidate()
    }

    // --- действия ---

    private fun shell(command: String) {
        val sent = Shell.run(context, command) { ui.postDelayed({ if (isAttachedToWindow) refresh() }, 700) }
        if (!sent) {
            Toast.makeText(context, "Запусти Shizuku и дай доступ в приложении", Toast.LENGTH_SHORT).show()
        }
    }

    private fun flip(item: Item, enable: String, disable: String) {
        if (!Shell.granted()) return openSettings(item.id)
        item.on = !item.on
        shell(if (item.on) enable else disable)
    }

    private fun tap(item: Item) {
        when (item.id) {
            "plane" -> flip(item, "cmd connectivity airplane-mode enable", "cmd connectivity airplane-mode disable")
            "wifi" -> flip(item, "svc wifi enable", "svc wifi disable")
            "cell" -> flip(item, "svc data enable", "svc data disable")
            "bluetooth" -> flip(item, "svc bluetooth enable", "svc bluetooth disable")
            "nfc" -> flip(item, "svc nfc enable", "svc nfc disable")
            "rotation" -> flip(item, "settings put system accelerometer_rotation 0",
                "settings put system accelerometer_rotation 1")
            "focus" -> flip(item, "cmd notification set_dnd priority", "cmd notification set_dnd off")
            "battery" -> flip(item, "cmd power set-mode 1", "cmd power set-mode 0")
            "contrast" -> flip(item, "cmd uimode night yes", "cmd uimode night no")
            "record" -> record(item)
            "shot" -> screenshot()
            "torch" -> torchId()?.let { runCatching { camera.setTorchMode(it, !item.on) } }
            "prev" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            else -> openSettings(item.id)
        }
        invalidate()
    }

    private fun torchId(): String? = runCatching {
        camera.cameraIdList.firstOrNull {
            camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    private fun mediaKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        ui.postDelayed({ if (isAttachedToWindow) refresh() }, 400)
    }

    private fun record(item: Item) {
        if (!Shell.granted()) return shell("true")
        item.on = !item.on
        if (item.on) {
            shell("mkdir -p /sdcard/Movies; screenrecord --time-limit 180 " +
                "/sdcard/Movies/control_${System.currentTimeMillis()}.mp4 >/dev/null 2>&1 &")
            Toast.makeText(context, "Запись экрана: без звука, до 3 минут", Toast.LENGTH_SHORT).show()
            dismiss()
        } else {
            shell("pkill -INT screenrecord")
            Toast.makeText(context, "Видео сохранено в Movies", Toast.LENGTH_SHORT).show()
        }
    }

    private fun screenshot() {
        if (!Shell.granted()) return shell("true")
        dismiss()
        val file = "/sdcard/Pictures/Screenshots/control_${System.currentTimeMillis()}.png"
        val app = context.applicationContext
        // ждём, пока панель исчезнет с экрана
        Handler(Looper.getMainLooper()).postDelayed({
            Shell.run(app, "mkdir -p /sdcard/Pictures/Screenshots; screencap -p $file; " +
                "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$file") {
                Toast.makeText(app, "Снимок экрана сохранён", Toast.LENGTH_SHORT).show()
            }
        }, 700)
    }

    private fun openSettings(id: String) {
        val intent = when (id) {
            "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "plane" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "cell" -> Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
            "vpn" -> Intent(Settings.ACTION_VPN_SETTINGS)
            "hotspot" -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            "share" -> Intent("com.google.android.gms.settings.NEARBY_SHARING")
            "nfc" -> Intent(Settings.ACTION_NFC_SETTINGS)
            "mirror" -> Intent(Settings.ACTION_CAST_SETTINGS)
            "focus" -> Intent("android.settings.ZEN_MODE_SETTINGS")
            "battery" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "contrast", "rotation", "brightness" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "volume", "output" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "qr" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "calc" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            "gear" -> Intent(context, MainActivity::class.java)
            else -> return
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        dismiss()
    }

    fun dismiss() {
        if (closing) return
        closing = true
        animateNow()
    }

    // --- касания ---

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = (event.x - left0) / scale
        val y = (event.y - top0) / scale
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragged = false
                held = false
                // у маленьких кружков зона нажатия чуть больше самих кружков
                active = items.firstOrNull { it.box.contains(x, y) }
                    ?: items.firstOrNull { it.box.width() < 60 && RectF(it.box).apply { inset(-5f, -5f) }.contains(x, y) }
                startValue = if (active?.id == "volume") volume else brightness
                if (active != null) ui.postDelayed(longPress, 450)
                animateNow()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragged && (abs(event.x - downX) > slop || abs(event.y - downY) > slop)) {
                    dragged = true
                    ui.removeCallbacks(longPress)
                }
                val item = active
                if (dragged && !held && item != null && slider(item)) {
                    val value = (startValue + (downY - event.y) / scale / item.box.height()).coerceIn(0f, 1f)
                    setLevel(item.id, value)
                }
            }
            MotionEvent.ACTION_UP -> {
                ui.removeCallbacks(longPress)
                val item = active
                active = null
                if (item == null) {
                    // нажатие мимо или свайп вверх закрывают панель
                    val onCard = cards.any { it.contains(x, y) }
                    if (!onCard || downY - event.y > 120 * scale) dismiss()
                } else if (!held && !dragged && !slider(item)) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    tap(item)
                } else if (slider(item) && dragged) {
                    flushBrightness()
                }
                animateNow()
            }
            MotionEvent.ACTION_CANCEL -> {
                ui.removeCallbacks(longPress)
                active = null
                animateNow()
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) dismiss()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun slider(item: Item) = item.id == "brightness" || item.id == "volume"

    private var brightnessSent = 0L

    private fun setLevel(id: String, value: Float) {
        if (id == "volume") {
            volume = value
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max + 0.5f).toInt(), 0) }
        } else {
            brightness = value
            // не чаще 10 раз в секунду, чтобы команды не копились
            if (SystemClock.uptimeMillis() - brightnessSent > 100) flushBrightness()
        }
        invalidate()
    }

    private fun flushBrightness() {
        if (active?.id == "volume") return
        brightnessSent = SystemClock.uptimeMillis()
        val level = (brightness.pow(2) * maxBrightness).toInt().coerceIn(1, maxBrightness)
        if (!Shell.run(context, "settings put system screen_brightness_mode 0; " +
                "settings put system screen_brightness $level")
        ) {
            Toast.makeText(context, "Для яркости нужен Shizuku", Toast.LENGTH_SHORT).show()
        }
    }

    // --- отрисовка ---

    private fun animateNow() {
        if (frame == 0L) frame = System.nanoTime()
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scale = min(w / 736f, h / 1308f)
        left0 = (w - 736f * scale) / 2
        top0 = (h - 1308f * scale) / 2
        appear = 0f
        animateNow()
    }

    private fun advance() {
        if (frame == 0L) return
        val now = System.nanoTime()
        var left = min((now - frame) / 1e9f, 0.064f)
        frame = now
        var moving = false
        while (left > 0f) {
            val dt = min(left, 0.004f)
            val target = if (closing) 0f else 1f
            appearSpeed += (target - appear) * 320f * dt
            appearSpeed -= appearSpeed * 30f * dt
            appear += appearSpeed * dt
            for (item in items) {
                val press = if (item === active) 1f else 0f
                item.speed += (press - item.press) * 500f * dt
                item.speed -= item.speed * 28f * dt
                item.press += item.speed * dt
            }
            left -= dt
        }
        if (abs((if (closing) 0f else 1f) - appear) > 0.002f) moving = true
        if (items.any { abs((if (it === active) 1f else 0f) - it.press) > 0.002f }) moving = true
        if (closing && appear < 0.05f) {
            frame = 0L
            post(close)
            return
        }
        if (moving) postInvalidateOnAnimation() else frame = 0L
    }

    override fun onDraw(canvas: Canvas) {
        advance()
        val shown = appear.coerceIn(0f, 1f)
        canvas.drawColor((((if (blurred) 0x66 else 0xE6) * shown).toInt() shl 24) or 0x3C3C40)
        val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * shown).toInt())
        canvas.translate(left0, top0)
        canvas.scale(scale, scale)
        // плитки «собираются» из чуть увеличенного состояния
        val zoom = 1f + (1f - appear) * 0.12f
        canvas.scale(zoom, zoom, 368f, 560f)

        status(canvas)
        cards.forEach { glass(canvas, it, 60f, 0x30) }
        media(canvas)
        items.forEach { draw(canvas, it) }
        canvas.restoreToCount(layer)
    }

    var blurred = false

    private fun label(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, weight: Int = 500,
        align: Paint.Align = Paint.Align.LEFT) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.typeface = font
        paint.fontVariationSettings = "'wght' $weight"
        paint.textSize = size
        paint.textAlign = align
        paint.color = color
        canvas.drawText(text, x, y, paint)
    }

    private fun status(canvas: Canvas) {
        Icons.draw(canvas, "cell", 105f, 86f, 44f, -1)
        label(canvas, carrier, 134f, 97f, 27f, -1, 600)
        label(canvas, "$battery%", 585f, 97f, 27f, -1, 600, Paint.Align.RIGHT)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = 0xAAFFFFFF.toInt()
        canvas.drawRoundRect(596f, 76f, 643f, 99f, 8f, 8f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(646f, 83f, 650f, 92f, 2f, 2f, paint)
        paint.color = -1
        canvas.drawRoundRect(600f, 80f, 600f + 39f * battery / 100f, 95f, 5f, 5f, paint)
    }

    /** Стеклянная пластина: полупрозрачная заливка и блик по кромке сверху-слева и снизу-справа. */
    private fun glass(canvas: Canvas, rect: RectF, radius: Float, alpha: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = (alpha shl 24) or 0xFFFFFF
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = -1
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0xB0FFFFFF.toInt(), 0x18FFFFFF, 0x10FFFFFF, 0x90FFFFFF.toInt()),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
        box.set(rect)
        box.inset(1f, 1f)
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    private fun media(canvas: Canvas) {
        val cover = art
        box.set(409f, 187f, 505f, 282f)
        if (cover != null) {
            val save = canvas.save()
            clip.reset()
            clip.addRoundRect(box, 18f, 18f, Path.Direction.CW)
            canvas.clipPath(clip)
            canvas.drawBitmap(cover, null, box, paint)
            canvas.restoreToCount(save)
        } else {
            paint.color = 0x22FFFFFF
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(box, 18f, 18f, paint)
        }
        fun fit(text: String, size: Float): String {
            paint.textSize = size
            val count = paint.breakText(text, true, 236f, null)
            return if (count >= text.length) text else text.take((count - 1).coerceAtLeast(0)) + "…"
        }
        paint.typeface = font
        val playing = media
        if (playing == null) {
            label(canvas, "Не играет", 413f, 336f, 27f, -1, 600)
        } else {
            label(canvas, fit(playing.title, 25f), 413f, 320f, 25f, -1, 600)
            label(canvas, fit(playing.artist, 21f), 413f, 348f, 21f, 0xB0FFFFFF.toInt())
        }
    }

    private fun draw(canvas: Canvas, item: Item) {
        val rect = item.box
        val save = canvas.save()
        val press = item.press
        val small = rect.width() < 100
        // крупные плитки под пальцем растут, мелкие кружки проседают
        val s = 1f + press * if (small) -0.1f else 0.07f
        canvas.scale(s, s, rect.centerX(), rect.centerY())
        val radius = min(rect.width(), rect.height()) / 2
        val dark = 0xFF4A4A4F.toInt()
        when (item.id) {
            "prev", "next", "play" -> {
                val icon = if (item.id == "play" && media?.playing == true) "pause" else item.icon
                Icons.draw(canvas, icon, rect.centerX(), rect.centerY(), item.iconSize, -1)
            }
            "focus" -> {
                glass(canvas, rect, radius, 0x30)
                paint.color = if (item.on) -1 else 0x30FFFFFF
                canvas.drawCircle(134f, 689f, 37f, paint)
                Icons.draw(canvas, "moon", 134f, 689f, 46f, if (item.on) 0xFF5E5CE6.toInt() else -1)
                label(canvas, "Не тревожить", 182f, 697f, 22f, -1, 600)
            }
            "brightness", "volume" -> {
                val value = if (item.id == "volume") volume else brightness
                glass(canvas, rect, radius, 0x30)
                val inner = canvas.save()
                clip.reset()
                clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
                canvas.clipPath(clip)
                paint.color = 0xE6FFFFFF.toInt()
                val edge = rect.bottom - rect.height() * value
                canvas.drawRect(rect.left, edge, rect.right, rect.bottom, paint)
                canvas.restoreToCount(inner)
                val icon = if (item.id == "volume" && value == 0f) "muted" else item.icon
                Icons.draw(canvas, icon, rect.centerX(), rect.bottom - 62f, item.iconSize,
                    if (edge < rect.bottom - 62f) dark else -1)
            }
            else -> {
                if (item.on) {
                    paint.color = -1
                    canvas.drawCircle(rect.centerX(), rect.centerY(), radius, paint)
                } else {
                    glass(canvas, rect, radius, 0x34)
                }
                val tint = when {
                    !item.on -> -1
                    item.id == "record" -> 0xFFFF3B30.toInt()
                    item.id == "plane" -> 0xFFFF9500.toInt()
                    item.id == "cell" -> 0xFF34C759.toInt()
                    item.id == "wifi" || item.id == "bluetooth" -> 0xFF0A84FF.toInt()
                    item.id == "battery" -> 0xFFE6A800.toInt()
                    item.id == "rotation" -> 0xFFFF3B30.toInt()
                    else -> dark
                }
                Icons.draw(canvas, item.icon, rect.centerX(), rect.centerY(), item.iconSize, tint)
            }
        }
        canvas.restoreToCount(save)
    }
}
