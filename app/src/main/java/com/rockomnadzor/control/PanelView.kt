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
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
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
        val page: Int,
        val icon: String = id,
        val iconSize: Float = 58f,
        val title: String = "",
    ) {
        var press = 0f
        var speed = 0f
    }

    private fun circle(id: String, x: Float, y: Float, r: Float, size: Float, icon: String = id, page: Int = 0) =
        Item(id, RectF(x - r, y - r, x + r, y + r), page, icon, size)

    private fun pill(id: String, title: String, column: Int, row: Int, icon: String = id): Item {
        val x = 73f + column * 303f
        val y = 104f + row * 150f
        return Item(id, RectF(x, y, x + 287f, y + 124f), 2, icon, 46f, title)
    }

    private val items = listOf(
        circle("plane", 148f, 180f, 51f, 54f),
        circle("share", 276f, 180f, 51f, 50f),
        circle("wifi", 148f, 308f, 51f, 56f),
        circle("cell", 248f, 279f, 23f, 30f),
        circle("bluetooth", 304f, 279f, 23f, 28f),
        circle("hotspot", 248f, 336f, 23f, 34f),
        circle("vpn", 304f, 336f, 23f, 32f),
        circle("output", 601f, 168f, 37f, 40f),
        circle("prev", 446f, 339f, 38f, 52f),
        circle("play", 525f, 339f, 40f, 50f),
        circle("next", 601f, 339f, 38f, 52f),
        circle("cell", 135f, 477f, 63f, 74f),
        circle("bluetooth", 290f, 477f, 63f, 66f),
        Item("focus", RectF(73f, 570f, 352f, 694f), 0),
        Item("brightness", RectF(384f, 415f, 508f, 695f), 0, "sun", 56f),
        Item("volume", RectF(539f, 415f, 663f, 695f), 0, "speaker", 56f),
        circle("torch", 135f, 788f, 63f, 60f),
        circle("record", 290f, 788f, 63f, 60f),
        circle("contrast", 445f, 788f, 63f, 62f),
        circle("song", 601f, 788f, 63f, 62f),
        circle("rotation", 135f, 943f, 63f, 74f),
        circle("hotspot", 290f, 943f, 63f, 74f),
        circle("calc", 445f, 943f, 63f, 64f),
        circle("vpn", 601f, 943f, 63f, 64f),
        // вторая страница: плеер
        circle("output", 601f, 180f, 40f, 44f, page = 1),
        circle("prev", 240f, 850f, 60f, 80f, page = 1),
        circle("play", 368f, 850f, 62f, 74f, page = 1),
        circle("next", 496f, 850f, 60f, 80f, page = 1),
        // третья страница: всё о связи и то, что не поместилось на первой
        pill("plane", "Авиарежим", 0, 0),
        pill("wifi", "Wi-Fi", 1, 0),
        pill("cell", "Данные", 0, 1),
        pill("bluetooth", "Bluetooth", 1, 1),
        pill("hotspot", "Модем", 0, 2),
        pill("vpn", "VPN", 1, 2),
        pill("nfc", "NFC", 0, 3),
        pill("mirror", "Экран", 1, 3),
        pill("shot", "Снимок", 0, 4),
        pill("qr", "Камера", 1, 4),
        pill("battery", "Экономия", 0, 5),
        pill("gear", "Настройки", 1, 5),
    )
    private val pages = listOf(
        circle("page0", 700f, 550f, 34f, 38f, "heart", -1),
        circle("page1", 699f, 655f, 34f, 38f, "note", -1),
        circle("page2", 699f, 757f, 34f, 42f, "antenna", -1),
    )
    private val state = HashSet<String>()
    private var page = 0
    private var position = 0f
    private var positionSpeed = 0f

    private fun set(id: String, on: Boolean) {
        if (on) state.add(id) else state.remove(id)
    }

    private fun cardsOf(page: Int) = when (page) {
        0 -> listOf(RectF(73f, 104f, 352f, 383f), RectF(384f, 104f, 663f, 383f))
        1 -> listOf(if (wide) RectF(73f, 104f, span - 140f, 695f) else RectF(73f, 104f, 663f, 944f))
        else -> emptyList()
    }

    /** Горизонтальный экран: своя раскладка на всю ширину. [span] — ширина макета. */
    private var wide = false
    private var span = 736f
    private val original by lazy { (items + pages).map { RectF(it.box) } }

    private fun place(box: RectF, x: Float, y: Float, r: Float) = box.set(x - r, y - r, x + r, y + r)

    private fun arrange() {
        val all = items + pages
        all.forEachIndexed { i, item -> item.box.set(original[i]) }
        if (!wide) return
        // кнопки из двух нижних рядов переезжают вправо и делят свободное место
        val left = 694f
        val step = (span - 140f - left) / 4
        val r = minOf(76f, step * 0.4f)
        for (item in items) {
            val b = item.box
            when {
                item.page == 0 && b.top > 700f -> {
                    val column = ((b.centerX() - 135f) / 155f + 0.5f).toInt()
                    val row = if (b.centerY() < 860f) 0 else 1
                    place(b, left + step * (column + 0.5f), 104f + r + row * step, r)
                }
                item.page == 1 -> {
                    val middle = (610f + span - 140f) / 2
                    when (item.id) {
                        "output" -> place(b, span - 205f, 169f, 40f)
                        "prev" -> place(b, middle - 160f, 530f, 60f)
                        "play" -> place(b, middle, 530f, 62f)
                        "next" -> place(b, middle + 160f, 530f, 60f)
                    }
                }
                item.page == 2 -> {
                    val index = items.filter { it.page == 2 }.indexOf(item)
                    val w = (span - 140f - 73f - 3 * 16f) / 4
                    val x = 73f + (index % 4) * (w + 16f)
                    val y = 187f + (index / 4) * 150f
                    b.set(x, y, x + w, y + 124f)
                }
            }
        }
        // значки страниц по центру блока кнопок
        pages.forEachIndexed { i, item -> place(item.box, span - 70f, 104f + r + step / 2 + (i - 1) * 104f, 34f) }
    }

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
        val item = active
        held = true
        if (item == null) {
            // долгое нажатие по пустому месту открывает настройки приложения
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            openSettings("gear")
            return@Runnable
        }
        if (item.page < 0) return@Runnable
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        openSettings(item.id)
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != torchId()) return
            set("torch", enabled)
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
        set("plane", global(Settings.Global.AIRPLANE_MODE_ON) != 0)
        set("wifi", context.applicationContext.getSystemService(WifiManager::class.java).isWifiEnabled)
        set("cell", global("mobile_data") != 0 && "plane" !in state)
        set("bluetooth", global("bluetooth_on").let { it != 0 })
        set("vpn", runCatching {
            val net = context.getSystemService(ConnectivityManager::class.java)
            net.allNetworks.any { net.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        }.getOrDefault(false))
        set("rotation", system(Settings.System.ACCELEROMETER_ROTATION, 1) == 0)
        set("focus", global("zen_mode") != 0)
        set("battery", context.getSystemService(PowerManager::class.java).isPowerSaveMode)
        set("contrast", resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES)
        set("nfc", runCatching { NfcAdapter.getDefaultAdapter(context)?.isEnabled == true }.getOrDefault(false))
        Shell.run(context, "pidof screenrecord") {
            set("record", it.isNotBlank())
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
        set(item.id, item.id !in state)
        shell(if (item.id in state) enable else disable)
    }

    private fun tap(item: Item) {
        when (item.id) {
            "page0", "page1", "page2" -> turn(item.id.last() - '0')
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
            "record" -> record()
            "shot" -> screenshot()
            "torch" -> torchId()?.let { runCatching { camera.setTorchMode(it, "torch" !in state) } }
            "prev" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            else -> openSettings(item.id)
        }
        invalidate()
    }

    private fun turn(to: Int) {
        page = to.coerceIn(0, pages.lastIndex)
        animateNow()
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

    private fun record() {
        if (!Shell.granted()) return shell("true")
        set("record", "record" !in state)
        if ("record" in state) {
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
            "hotspot" -> Intent("android.settings.TETHER_SETTINGS")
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
            "song" -> context.packageManager.getLaunchIntentForPackage("com.shazam.android")
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.shazam.com"))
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
                val visible = items.filter { it.page == page } + pages
                active = visible.firstOrNull { it.box.contains(x, y) }
                    ?: visible.firstOrNull { it.box.width() < 60 && RectF(it.box).apply { inset(-5f, -5f) }.contains(x, y) }
                startValue = if (active?.id == "volume") volume else brightness
                ui.postDelayed(longPress, 450)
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
                val swipe = downY - event.y
                if (held) {
                    // долгое нажатие уже всё сделало
                } else if (item != null && slider(item)) {
                    if (dragged) flushBrightness()
                } else if (dragged && abs(swipe) > 90 * scale) {
                    // свайп листает страницы, на последней (и от нижнего края) вверх закрывает
                    val fromBottom = downY > height * 0.85f
                    if (swipe > 0 && (fromBottom || page == pages.lastIndex)) dismiss()
                    else turn(page + if (swipe > 0) 1 else -1)
                } else if (!dragged) {
                    if (item != null) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        tap(item)
                    } else if (cardsOf(page).none { it.contains(x, y) }) {
                        dismiss()
                    }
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
        wide = w > h
        if (wide) {
            scale = min(w / 1500f, h / 760f)
            span = w / scale
            left0 = 0f
            top0 = h / 2f - 372f * scale
        } else {
            scale = min(w / 736f, h / 1100f)
            span = 736f
            left0 = (w - 736f * scale) / 2
            top0 = ((h - 1308f * scale) * 0.3f).coerceAtLeast(0f)
        }
        arrange()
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
            positionSpeed += (page - position) * 220f * dt
            positionSpeed -= positionSpeed * 27f * dt
            position += positionSpeed * dt
            for (item in items + pages) {
                val press = if (item === active) 1f else 0f
                item.speed += (press - item.press) * 500f * dt
                item.speed -= item.speed * 28f * dt
                item.press += item.speed * dt
            }
            left -= dt
        }
        if (abs((if (closing) 0f else 1f) - appear) > 0.002f) moving = true
        if ((items + pages).any { abs((if (it === active) 1f else 0f) - it.press) > 0.002f }) moving = true
        if (abs(page - position) > 0.001f || abs(positionSpeed) > 0.01f) moving = true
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
        // после поворота старый снимок не подходит
        val image = backdrop?.takeIf { (it.width > it.height) == (width > height) }
        if (image != null) {
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            paint.alpha = (255 * shown).toInt()
            screen.set(0f, 0f, image.width.toFloat(), image.height.toFloat())
            canvas.drawBitmap(image.soft, null, screen, paint)
            paint.alpha = 255
        }
        val dim = if (image != null) 0x80 else if (blurred) 0x55 else 0xE6
        canvas.drawColor(((dim * shown).toInt() shl 24) or 0x2A2624)
        val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * shown).toInt())
        status(canvas)
        canvas.translate(left0, top0)
        canvas.scale(scale, scale)
        // плитки «собираются» из чуть увеличенного состояния
        val zoom = 1f + (1f - appear) * 0.12f
        canvas.scale(zoom, zoom, span / 2, if (wide) 400f else 520f)
        world.setTranslate(left0, top0)
        world.preScale(scale, scale)
        world.preScale(zoom, zoom, span / 2, if (wide) 400f else 520f)

        for (number in 0..pages.lastIndex) {
            val distance = number - position
            if (abs(distance) >= 0.98f) continue
            val save = canvas.saveLayerAlpha(-80f, -300f, span + 84f, 1700f, (255 * (1 - abs(distance))).toInt())
            canvas.translate(0f, distance * 900f)
            val outer = Matrix(world)
            world.preTranslate(0f, distance * 900f)
            cardsOf(number).forEach { glass(canvas, it, 60f, 0x3A) }
            if (number == 0) media(canvas)
            if (number == 1) player(canvas)
            items.forEach { if (it.page == number) draw(canvas, it) }
            canvas.restoreToCount(save)
            world.set(outer)
        }
        pages.forEachIndexed { number, item ->
            Icons.draw(canvas, item.icon, item.box.centerX(), item.box.centerY(),
                item.iconSize * (1 - item.press * 0.15f), if (number == page) -1 else 0x80FFFFFF.toInt())
        }
        canvas.restoreToCount(layer)
    }

    var blurred = false

    /** Снимок того, что было под панелью. Без него остаётся простое полупрозрачное стекло. */
    var backdrop: Glass? = null
        set(value) {
            field = value
            lens = if (value != null && android.os.Build.VERSION.SDK_INT >= 33) {
                runCatching { Lens(value) }.getOrNull()
            } else null
        }
    private var lens: Lens? = null
    /** Повторяет преобразования холста: шейдеру нужно знать, где на экране лежит плитка. */
    private val world = Matrix()
    private val screen = RectF()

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

    /** Строка статуса у самого верха экрана. */
    private fun status(canvas: Canvas) {
        val inset = if (android.os.Build.VERSION.SDK_INT >= 28) rootWindowInsets?.displayCutout?.safeInsetTop ?: 0 else 0
        val y = maxOf(inset / 2f, 28f * scale)
        val save = canvas.save()
        canvas.translate(left0, y)
        canvas.scale(scale, scale)
        if ("plane" in state) {
            Icons.draw(canvas, "plane", 101f, 0f, 30f, -1)
        } else {
            Icons.draw(canvas, "cell", 101f, -1f, 40f, -1)
            label(canvas, carrier, 130f, 10f, 27f, -1, 600)
        }
        canvas.translate(span - 736f, 0f)
        label(canvas, "$battery%", 585f, 10f, 28f, -1, 600, Paint.Align.RIGHT)
        if ("rotation" in state) {
            val x = 585f - paint.measureText("$battery%") - 22f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f
            canvas.drawCircle(x, 0f, 11f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(x - 5f, -1f, x + 5f, 6f, 1.5f, 1.5f, paint)
            paint.style = Paint.Style.STROKE
            canvas.drawCircle(x, -1f, 3f, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = 0xAAFFFFFF.toInt()
        canvas.drawRoundRect(596f, -12f, 643f, 12f, 8f, 8f, paint)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(646f, -5f, 650f, 5f, 2f, 2f, paint)
        paint.color = -1
        canvas.drawRoundRect(600f, -8f, 600f + 39f * battery / 100f, 8f, 5f, 5f, paint)
        canvas.restoreToCount(save)
    }

    /** Стеклянная пластина: полупрозрачная заливка и блик по кромке сверху-слева и снизу-справа. */
    private fun glass(canvas: Canvas, rect: RectF, radius: Float, alpha: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        val liquid = lens
        if (liquid != null && canvas.isHardwareAccelerated && android.os.Build.VERSION.SDK_INT >= 33 &&
            (backdrop!!.width > backdrop!!.height) == (width > height)
        ) {
            paint.color = -1
            paint.shader = liquid.shader(rect, radius, world, resources.displayMetrics.density / scale)
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.shader = null
            return
        }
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

    private fun cover(canvas: Canvas, rect: RectF, radius: Float) {
        val picture = art
        box.set(rect)
        if (picture != null) {
            val save = canvas.save()
            clip.reset()
            clip.addRoundRect(box, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip)
            paint.isFilterBitmap = true
            canvas.drawBitmap(picture, null, box, paint)
            canvas.restoreToCount(save)
        } else {
            paint.shader = null
            paint.color = 0x22FFFFFF
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(box, radius, radius, paint)
            Icons.draw(canvas, "note", rect.centerX(), rect.centerY(), rect.width() * 0.5f, 0x55FFFFFF)
        }
    }

    private fun fit(text: String, size: Float, width: Float): String {
        paint.typeface = font
        paint.textSize = size
        val count = paint.breakText(text, true, width, null)
        return if (count >= text.length) text else text.take((count - 1).coerceAtLeast(0)) + "…"
    }

    private fun media(canvas: Canvas) {
        cover(canvas, RectF(409f, 131f, 505f, 226f), 20f)
        val playing = media
        if (playing == null) {
            label(canvas, "Not Playing", 413f, 278f, 26f, -1, 600)
        } else {
            label(canvas, fit(playing.title, 26f, 236f), 413f, 263f, 26f, -1, 650)
            label(canvas, fit(playing.artist, 25f, 236f), 413f, 294f, 25f, 0xA0FFFFFF.toInt())
        }
    }

    private fun player(canvas: Canvas) {
        cover(canvas, if (wide) RectF(140f, 170f, 600f, 630f) else RectF(188f, 250f, 548f, 610f), 34f)
        val x = if (wide) (610f + span - 140f) / 2 else 368f
        val y = if (wide) 310f else 692f
        label(canvas, fit(media?.title ?: "Not Playing", 34f, 500f), x, y, 34f, -1, 650, Paint.Align.CENTER)
        label(canvas, fit(media?.artist.orEmpty(), 29f, 500f), x, y + 44f, 29f, 0xA0FFFFFF.toInt(),
            align = Paint.Align.CENTER)
    }

    private fun draw(canvas: Canvas, item: Item) {
        val rect = item.box
        val save = canvas.save()
        val press = item.press
        val small = rect.width() < 100
        // крупные плитки под пальцем растут, мелкие кружки проседают
        val s = 1f + press * if (small) -0.1f else 0.07f
        canvas.scale(s, s, rect.centerX(), rect.centerY())
        val before = Matrix(world)
        world.preScale(s, s, rect.centerX(), rect.centerY())
        val radius = min(rect.width(), rect.height()) / 2
        val on = item.id in state
        when {
            item.title.isNotEmpty() -> {
                glass(canvas, rect, radius, 0x34)
                val cx = rect.left + 62f
                paint.color = if (on) fillColor(item.id) else 0x30FFFFFF
                canvas.drawCircle(cx, rect.centerY(), 40f, paint)
                Icons.draw(canvas, iconFor(item, on), cx, rect.centerY(), item.iconSize,
                    if (on) tint(item.id, false) else -1)
                label(canvas, fit(item.title, 24f, rect.width() - 127f), rect.left + 114f, rect.centerY() + 8f, 24f, -1, 600)
            }
            item.id == "prev" || item.id == "next" || item.id == "play" -> {
                val icon = if (item.id == "play" && media?.playing == true) "pause" else item.icon
                Icons.draw(canvas, icon, rect.centerX(), rect.centerY(), item.iconSize, -1)
            }
            item.id == "focus" -> {
                glass(canvas, rect, radius, 0x34)
                paint.color = if (on) -1 else 0x30FFFFFF
                canvas.drawCircle(134f, 632f, 37f, paint)
                Icons.draw(canvas, "moon", 134f, 632f, 46f, if (on) 0xFF5E5CE6.toInt() else -1)
                label(canvas, "Focus", 188f, 641f, 26f, -1, 600)
                Icons.draw(canvas, "updown", 279f, 632f, 30f, 0xA0FFFFFF.toInt())
            }
            slider(item) -> level(canvas, item, radius)
            else -> {
                if (on) {
                    paint.shader = null
                    paint.style = Paint.Style.FILL
                    paint.color = fillColor(item.id)
                    canvas.drawCircle(rect.centerX(), rect.centerY(), radius, paint)
                } else {
                    glass(canvas, rect, radius, 0x3A)
                }
                Icons.draw(canvas, iconFor(item, on), rect.centerX(), rect.centerY(), item.iconSize,
                    if (on) tint(item.id, small) else -1)
            }
        }
        canvas.restoreToCount(save)
        world.set(before)
    }

    private fun iconFor(item: Item, on: Boolean) = when {
        item.id == "wifi" && !on -> "wifiOff"
        item.id == "hotspot" && !on -> "linkOff"
        item.id == "hotspot" -> "link"
        item.id == "vpn" -> "globe"
        else -> item.icon
    }

    /** Цвет включённого кружка: авиарежим оранжевый, Wi-Fi синий, данные зелёные, остальное белое. */
    private fun fillColor(id: String) = when (id) {
        "plane" -> 0xFFFFAA38.toInt()
        "wifi" -> 0xFF0A84FF.toInt()
        "cell" -> 0xFF34C759.toInt()
        else -> 0xFAFFFFFF.toInt()
    }

    private fun tint(id: String, small: Boolean) = when (id) {
        "plane", "wifi", "cell" -> -1
        "rotation" -> 0xFFFF8A8F.toInt()
        "record" -> 0xFFFF3B30.toInt()
        "battery" -> 0xFFE6A800.toInt()
        "bluetooth" -> if (small) 0xFF333338.toInt() else 0xFF0A84FF.toInt()
        else -> 0xFF111114.toInt()
    }

    private fun level(canvas: Canvas, item: Item, radius: Float) {
        val rect = item.box
        val volumeSlider = item.id == "volume"
        val value = if (volumeSlider) volume else brightness
        glass(canvas, rect, radius, 0x34)
        val inner = canvas.save()
        clip.reset()
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0xFAFFFFFF.toInt()
        val edge = rect.bottom - rect.height() * value
        canvas.drawRect(rect.left, edge, rect.right, rect.bottom, paint)
        canvas.restoreToCount(inner)
        val y = rect.bottom - 63f
        val icon = if (volumeSlider && value == 0f) "muted" else item.icon
        val color = when {
            edge >= y -> -1
            volumeSlider -> 0xFF00C3E6.toInt()
            else -> 0xFFFFD60A.toInt()
        }
        Icons.draw(canvas, icon, rect.centerX(), y, item.iconSize, color)
    }
}
