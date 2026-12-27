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
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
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
        /** Элемент сетки, которому принадлежит кнопка; у остальных страниц пусто. */
        var key: String? = null
        /** Для элементов сетки — место относительно угла элемента, для прочих — на экране. */
        val base = RectF(box)
    }

    private fun circle(id: String, x: Float, y: Float, r: Float, size: Float, icon: String = id, page: Int = 0) =
        Item(id, RectF(x - r, y - r, x + r, y + r), page, icon, size)

    private fun pill(id: String, title: String, column: Int, row: Int, icon: String = id): Item {
        val x = 73f + column * 303f
        val y = 104f + row * 150f
        return Item(id, RectF(x, y, x + 287f, y + 124f), 2, icon, 46f, title)
    }

    private fun anchorX(col: Int) = 73f + col * STEP_X
    private fun anchorY(row: Int) = 104f + row * STEP_Y

    /** Кнопки элемента, заданные так, будто он стоит в клетке (col, row). */
    private fun tile(key: String, col: Int, row: Int, vararg parts: Item) = key to parts.toList().onEach {
        it.key = key
        it.base.offset(-anchorX(col), -anchorY(row))
    }

    private fun single(id: String, size: Float, icon: String = id) =
        tile(id, 0, 0, circle(id, 135f, 166f, 63f, size, icon))

    private val templates = mapOf(
        tile("net", 0, 0,
            circle("plane", 148f, 180f, 51f, 54f),
            circle("share", 276f, 180f, 51f, 50f),
            circle("wifi", 148f, 308f, 51f, 56f),
            circle("cell", 248f, 279f, 23f, 30f),
            circle("bluetooth", 304f, 279f, 23f, 28f),
            circle("hotspot", 248f, 336f, 23f, 34f),
            circle("vpn", 304f, 336f, 23f, 32f)),
        tile("music", 2, 0,
            circle("output", 601f, 168f, 37f, 40f),
            circle("prev", 446f, 339f, 38f, 52f),
            circle("play", 525f, 339f, 40f, 50f),
            circle("next", 601f, 339f, 38f, 52f)),
        tile("focus", 0, 0, Item("focus", RectF(73f, 104f, 352f, 228f), 0)),
        tile("brightness", 0, 0, Item("brightness", RectF(73f, 104f, 197f, 384f), 0, "sun", 56f)),
        tile("volume", 0, 0, Item("volume", RectF(73f, 104f, 197f, 384f), 0, "speaker", 56f)),
        single("plane", 62f), single("wifi", 66f), single("cell", 74f), single("bluetooth", 66f),
        single("hotspot", 74f), single("vpn", 64f), single("torch", 60f), single("record", 60f),
        single("contrast", 62f), single("song", 62f), single("rotation", 74f), single("calc", 64f),
        single("nfc", 62f), single("mirror", 60f), single("shot", 60f), single("qr", 60f),
        single("battery", 62f), single("gear", 62f),
    )

    private val others = listOf(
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

    private var layout = Grid.parse(PanelService.prefs(context).getString("layout", null))
    private var items = layout.flatMap { templates.getValue(it.key) } + others
    /** Кнопки над плитками: редактирование и выключение. */
    private val tops = listOf(circle("edit", 103f, 40f, 32f, 0f), circle("power", 633f, 40f, 32f, 0f))
    private var editing = false
    private var picking = false
    private var dragging: Place? = null
    private var dragX = 0f
    private var dragY = 0f
    private var tapped = false

    private val pages = listOf(
        circle("page0", 700f, 550f, 34f, 38f, "heart", -1),
        circle("page1", 699f, 655f, 34f, 38f, "note", -1),
        circle("page2", 699f, 757f, 34f, 42f, "antenna", -1),
    )
    private val state = HashSet<String>()
    private var page = 0
    private var position = 0f
    private var positionSpeed = 0f
    /** Панель тянется за пальцем и пружинит обратно; в единицах макета. */
    private var pullX = 0f
    private var pullY = 0f
    private var pullSpeedX = 0f
    private var pullSpeedY = 0f
    private var pullToX = 0f
    private var pullToY = 0f
    /** Растяжение ползунка, когда палец уходит за его край. */
    private var stretch = 0f
    private var stretchSpeed = 0f
    private var stretchTo = 0f
    private var stretched = ""

    /** Чем дальше тянешь, тем сильнее сопротивление; дальше [limit] не уедет. */
    private fun resist(distance: Float, limit: Float) = distance * limit / (limit + abs(distance) * 2f)

    private fun set(id: String, on: Boolean) {
        if (on) state.add(id) else state.remove(id)
    }

    private fun cardsOf(page: Int) = when (page) {
        0 -> layout.filter { it.key == "net" || it.key == "music" }.map { tileRect(it) }
        1 -> listOf(if (wide) RectF(73f, 104f, span - 140f, 695f) else RectF(73f, 104f, 663f, 944f))
        else -> emptyList()
    }

    /** Горизонтальный экран: своя раскладка на всю ширину. [span] — ширина макета. */
    private var wide = false
    private var span = 736f

    private fun place(box: RectF, x: Float, y: Float, r: Float) = box.set(x - r, y - r, x + r, y + r)

    // в горизонтальном положении нижние ряды (с пятого) переезжают вправо и делят свободное место
    private val rightLeft = 694f
    private val rightStep get() = (span - 140f - rightLeft) / 4
    private val rightRadius get() = minOf(76f, rightStep * 0.4f)

    /** Левый верхний угол элемента на экране. */
    private fun corner(place: Place): Pair<Float, Float> =
        if (wide && place.row >= 4) rightLeft + rightStep * place.col to 104f + (place.row - 4) * rightStep
        else anchorX(place.col) to anchorY(place.row)

    private fun tileRect(place: Place): RectF {
        val (x, y) = corner(place)
        return RectF(x, y, x + 124f + (Grid.width(place.key) - 1) * STEP_X, y + 124f + (Grid.height(place.key) - 1) * STEP_Y)
    }

    private fun arrange() {
        for (place in layout) {
            val (x, y) = corner(place)
            val small = wide && place.row >= 4 && Grid.width(place.key) == 1 && Grid.height(place.key) == 1
            for (item in templates.getValue(place.key)) {
                if (small) {
                    place(item.box, rightLeft + rightStep * (place.col + 0.5f),
                        104f + rightRadius + (place.row - 4) * rightStep, rightRadius)
                } else {
                    item.box.set(item.base)
                    item.box.offset(x, y)
                }
            }
        }
        (others + pages).forEach { it.box.set(it.base) }
        if (!wide) return
        for (item in others) {
            val b = item.box
            if (item.page == 1) {
                val middle = (610f + span - 140f) / 2
                when (item.id) {
                    "output" -> place(b, span - 205f, 169f, 40f)
                    "prev" -> place(b, middle - 160f, 530f, 60f)
                    "play" -> place(b, middle, 530f, 62f)
                    "next" -> place(b, middle + 160f, 530f, 60f)
                }
            } else {
                val index = others.filter { it.page == 2 }.indexOf(item)
                val w = (span - 140f - 73f - 3 * 16f) / 4
                val x = 73f + (index % 4) * (w + 16f)
                val y = 187f + (index / 4) * 150f
                b.set(x, y, x + w, y + 124f)
            }
        }
        // значки страниц по центру блока кнопок
        pages.forEachIndexed { i, item ->
            place(item.box, span - 70f, 104f + rightRadius + rightStep / 2 + (i - 1) * 104f, 34f)
        }
    }

    private fun change(new: List<Place>) {
        layout = new
        PanelService.prefs(context).edit().putString("layout", Grid.format(new)).apply()
        items = layout.flatMap { templates.getValue(it.key) } + others
        arrange()
        invalidate()
    }

    private fun startEdit() {
        release()
        editing = true
        page = 0
        active = null
        animateNow()
    }

    private fun stopEdit() {
        editing = false
        picking = false
        dragging = null
        animateNow()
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
    private var velocity: VelocityTracker? = null
    private var held = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPress = Runnable {
        val item = active
        held = true
        if (item == null) {
            // долгое нажатие по пустому месту включает редактирование, как в iOS
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (!wide && page == 0) startEdit() else openSettings("gear")
            return@Runnable
        }
        if (item.page < 0 || item in tops) return@Runnable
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
            "edit" -> startEdit()
            "power" -> powerMenu()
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

    private fun powerMenu() {
        if (!Shell.granted()) return shell("true")
        val app = context.applicationContext
        dismiss()
        Handler(Looper.getMainLooper()).postDelayed({ Shell.run(app, "input keyevent --longpress 26") }, 500)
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
        if (editing) return editTouch(event, x, y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                velocity?.recycle()
                velocity = VelocityTracker.obtain().apply { addMovement(event) }
                downX = event.x
                downY = event.y
                dragged = false
                held = false
                // у маленьких кружков зона нажатия чуть больше самих кружков
                val visible = items.filter { it.page == page } + pages +
                    if (page != 0) emptyList() else if (wide) tops.drop(1) else tops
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
                    val raw = startValue + (downY - event.y) / scale / item.box.height()
                    stretched = item.id
                    stretchTo = resist(raw - raw.coerceIn(0f, 1f), 0.14f)
                    setLevel(item.id, raw.coerceIn(0f, 1f))
                } else if (dragged && !held) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    // боковой свайп листает страницы и панель не двигает
                    val move = if (abs(dy) < abs(dx)) 0f else dy / scale
                    pullToY = if (move < 0) move else resist(move, 90f)
                    pullY = pullToY
                    pullSpeedY = 0f
                }
                velocity?.addMovement(event)
                animateNow()
            }
            MotionEvent.ACTION_UP -> {
                ui.removeCallbacks(longPress)
                val item = active
                active = null
                release()
                val swipe = downY - event.y
                if (held) {
                    // долгое нажатие уже всё сделало
                } else if (item != null && slider(item)) {
                    if (dragged) flushBrightness()
                } else if (dragged) {
                    val side = event.x - downX
                    velocity?.addMovement(event)
                    velocity?.computeCurrentVelocity(1000)
                    val fling = (velocity?.yVelocity ?: 0f) / resources.displayMetrics.density
                    if (abs(side) > abs(swipe)) {
                        if (abs(side) > 70 * scale) turn(page + if (side < 0) 1 else -1)
                    } else if (swipe > 180 * scale || (swipe > 30 * scale && fling < -700)) {
                        // панель уезжает вверх вслед за пальцем
                        pullToY = -height / scale
                        dismiss()
                    } else if (swipe < -90 * scale) {
                        turn(page - 1)
                    }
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
                release()
                animateNow()
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                when {
                    picking -> { picking = false; animateNow() }
                    editing -> stopEdit()
                    else -> dismiss()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun release() {
        pullToX = 0f
        pullToY = 0f
        stretchTo = 0f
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
            if (layout.any { it.row < 4 && it.row + Grid.height(it.key) > 4 }) {
                scale = min(w / 1500f, h / 920f)
                span = w / scale
                top0 = h / 2f - 450f * scale
            }
        } else {
            scale = min(w / 736f, h / 1100f)
            span = 736f
            left0 = (w - 736f * scale) / 2
            top0 = ((h - 1308f * scale) * 0.3f).coerceAtLeast(0f)
        }
        if (wide) stopEdit()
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
            pullSpeedX += ((pullToX - pullX) * 420f - pullSpeedX * 26f) * dt
            pullSpeedY += ((pullToY - pullY) * 420f - pullSpeedY * 26f) * dt
            pullX += pullSpeedX * dt
            pullY += pullSpeedY * dt
            stretchSpeed += ((stretchTo - stretch) * 500f - stretchSpeed * 22f) * dt
            stretch += stretchSpeed * dt
            for (item in items + pages + tops) {
                val press = if (item === active) 1f else 0f
                item.speed += (press - item.press) * 500f * dt
                item.speed -= item.speed * 28f * dt
                item.press += item.speed * dt
            }
            left -= dt
        }
        if (abs((if (closing) 0f else 1f) - appear) > 0.002f) moving = true
        if ((items + pages + tops).any { abs((if (it === active) 1f else 0f) - it.press) > 0.002f }) moving = true
        if (abs(page - position) > 0.001f || abs(positionSpeed) > 0.01f) moving = true
        if (abs(pullToX - pullX) > 0.2f || abs(pullToY - pullY) > 0.2f || abs(pullSpeedX) + abs(pullSpeedY) > 2f) {
            moving = true
        }
        if (abs(stretchTo - stretch) > 0.001f || abs(stretchSpeed) > 0.01f) moving = true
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
        if (!editing) status(canvas)
        canvas.translate(left0, top0)
        canvas.scale(scale, scale)
        world.setTranslate(left0, top0)
        world.preScale(scale, scale)
        // панель выезжает сверху и тянется за пальцем как одно целое
        val slide = pullY - (1f - appear) * 700f
        canvas.translate(0f, slide)
        world.preTranslate(0f, slide)

        for (number in 0..pages.lastIndex) {
            val distance = number - position
            if (abs(distance) >= 0.98f) continue
            val save = canvas.saveLayerAlpha(-80f, -300f, span + 84f, 1700f, (255 * (1 - abs(distance))).toInt())
            canvas.translate(0f, distance * 900f)
            val outer = Matrix(world)
            world.preTranslate(0f, distance * 900f)
            if (number == 0) {
                grid(canvas)
                if (!editing) tops.forEachIndexed { i, item -> if (i == 1 || !wide) topButton(canvas, item) }
            } else {
                cardsOf(number).forEach { glass(canvas, it, 60f, 0x3A) }
                if (number == 1) player(canvas)
                others.forEach { if (it.page == number) draw(canvas, it) }
            }
            canvas.restoreToCount(save)
            world.set(outer)
        }
        pages.forEachIndexed { number, item ->
            Icons.draw(canvas, item.icon, item.box.centerX(), item.box.centerY(),
                item.iconSize * (1 - item.press * 0.15f), if (number == page) -1 else 0x80FFFFFF.toInt())
        }
        if (editing) addButton(canvas)
        if (picking) picker(canvas)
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
        val tight = !wide && top0 + 8f * scale < y + 16f * scale
        if (tight) canvas.translate(52f, 0f)
        if ("plane" in state) {
            Icons.draw(canvas, "plane", 101f, 0f, 30f, -1)
        } else {
            Icons.draw(canvas, "cell", 101f, -1f, 40f, -1)
            label(canvas, carrier, 130f, 10f, 27f, -1, 600)
        }
        canvas.translate(span - 736f - if (tight) 104f else 0f, 0f)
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

    /** Плитка целиком: подложка, кнопки и всё, что на ней нарисовано. */
    private fun tileDraw(canvas: Canvas, place: Place) {
        if (place.key == "net" || place.key == "music") glass(canvas, tileRect(place), 60f, 0x3A)
        if (place.key == "music") {
            // обложка и название нарисованы для клетки (2, 0) и сдвигаются вместе с плиткой
            val (x, y) = corner(place)
            val save = canvas.save()
            canvas.translate(x - anchorX(2), y - anchorY(0))
            media(canvas)
            canvas.restoreToCount(save)
        }
        templates.getValue(place.key).forEach { draw(canvas, it) }
    }

    private fun grid(canvas: Canvas) {
        if (!editing) return layout.forEach { tileDraw(canvas, it) }
        paint.shader = null
        paint.style = Paint.Style.FILL
        for (row in 0 until Grid.ROWS) for (col in 0 until Grid.COLS) {
            paint.color = 0x16FFFFFF
            canvas.drawCircle(anchorX(col) + 62f, anchorY(row) + 62f, 60f, paint)
        }
        val held = dragging
        layout.forEach { if (it != held) editTile(canvas, it) }
        if (held != null) {
            val rect = tileRect(held)
            val save = canvas.save()
            val before = Matrix(world)
            canvas.translate(dragX, dragY)
            world.preTranslate(dragX, dragY)
            canvas.scale(1.06f, 1.06f, rect.centerX(), rect.centerY())
            world.preScale(1.06f, 1.06f, rect.centerX(), rect.centerY())
            editTile(canvas, held)
            canvas.restoreToCount(save)
            world.set(before)
        }
    }

    private fun editTile(canvas: Canvas, place: Place) {
        tileDraw(canvas, place)
        val rect = tileRect(place)
        val radius = if (place.key == "net" || place.key == "music") 66f else min(rect.width(), rect.height()) / 2 + 6f
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f
        paint.color = 0x40FFFFFF
        box.set(rect)
        box.inset(-6f, -6f)
        canvas.drawRoundRect(box, radius, radius, paint)
        // кружок с минусом убирает элемент
        paint.style = Paint.Style.FILL
        paint.color = 0xF0606066.toInt()
        canvas.drawCircle(rect.left + 12f, rect.top + 12f, 24f, paint)
        paint.color = -1
        canvas.drawRoundRect(rect.left, rect.top + 9.5f, rect.left + 24f, rect.top + 14.5f, 2.5f, 2.5f, paint)
    }

    private fun topButton(canvas: Canvas, item: Item) {
        val x = item.box.centerX()
        val y = item.box.centerY()
        val save = canvas.save()
        val s = 1f - item.press * 0.12f
        canvas.scale(s, s, x, y)
        glass(canvas, item.box, 32f, 0x34)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = -1
        if (item.id == "edit") {
            canvas.drawLine(x - 12f, y, x + 12f, y, paint)
            canvas.drawLine(x, y - 12f, x, y + 12f, paint)
        } else {
            canvas.drawArc(x - 13f, y - 12f, x + 13f, y + 14f, -60f, 300f, false, paint)
            canvas.drawLine(x, y - 16f, x, y - 1f, paint)
        }
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(save)
    }

    private val addBox = RectF(178f, 1184f, 558f, 1284f)

    private fun addButton(canvas: Canvas) {
        glass(canvas, addBox, 50f, 0x34)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = -1
        canvas.drawCircle(addBox.left + 40f, addBox.centerY(), 16f, paint)
        paint.color = 0xFF2A2624.toInt()
        canvas.drawRect(addBox.left + 31f, addBox.centerY() - 2f, addBox.left + 49f, addBox.centerY() + 2f, paint)
        canvas.drawRect(addBox.left + 38f, addBox.centerY() - 9f, addBox.left + 42f, addBox.centerY() + 9f, paint)
        label(canvas, "Добавить элемент", addBox.left + 74f, addBox.centerY() - 7f, 29f, -1, 600)
        label(canvas, "управления", addBox.left + 74f, addBox.centerY() + 28f, 29f, -1, 600)
    }

    private val names = mapOf(
        "net" to "Связь", "music" to "Плеер", "brightness" to "Яркость", "volume" to "Громкость", "focus" to "Фокус",
        "plane" to "Авиарежим", "wifi" to "Wi-Fi", "cell" to "Данные", "bluetooth" to "Bluetooth",
        "hotspot" to "Модем", "vpn" to "VPN", "torch" to "Фонарик", "record" to "Запись", "contrast" to "Тема",
        "song" to "Что играет", "rotation" to "Поворот", "calc" to "Калькулятор", "nfc" to "NFC",
        "mirror" to "Трансляция", "shot" to "Снимок", "qr" to "Камера", "battery" to "Экономия", "gear" to "Настройки",
    )

    private fun hidden() = Grid.keys.filter { key -> layout.none { it.key == key } }

    private fun choice(index: Int) = 135f + (index % 4) * STEP_X to 200f + (index / 4) * 185f

    private fun picker(canvas: Canvas) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0xF21C1C1E.toInt()
        canvas.drawRoundRect(40f, 40f, 696f, 1290f, 60f, 60f, paint)
        label(canvas, "Добавить элемент", 368f, 110f, 32f, -1, 650, Paint.Align.CENTER)
        val list = hidden()
        if (list.isEmpty()) label(canvas, "Всё уже на экране", 368f, 300f, 28f, 0xA0FFFFFF.toInt(), align = Paint.Align.CENTER)
        list.forEachIndexed { i, key ->
            val (x, y) = choice(i)
            paint.color = 0x30FFFFFF
            canvas.drawCircle(x, y, 56f, paint)
            val icon = when (key) {
                "net", "wifi" -> "wifi"
                "music" -> "note"
                "brightness" -> "sun"
                "volume" -> "speaker"
                "focus" -> "moon"
                "hotspot" -> "link"
                "vpn" -> "globe"
                else -> key
            }
            Icons.draw(canvas, icon, x, y, 56f, -1)
            label(canvas, names[key].orEmpty(), x, y + 90f, 21f, -1, align = Paint.Align.CENTER)
        }
    }

    private fun editTouch(event: MotionEvent, x: Float, y: Float): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragged = false
                tapped = false
                dragging = null
                dragX = 0f
                dragY = 0f
                if (picking) {
                    tapped = true
                    return true
                }
                val minus = layout.firstOrNull {
                    val rect = tileRect(it)
                    abs(x - rect.left - 12f) < 36f && abs(y - rect.top - 12f) < 36f
                }
                if (minus != null) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    change(layout - minus)
                    return true
                }
                dragging = layout.firstOrNull { tileRect(it).contains(x, y) }
                if (dragging == null) tapped = true
                else performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) dragged = true
                if (dragging != null && dragged) {
                    dragX = (event.x - downX) / scale
                    dragY = (event.y - downY) / scale
                }
            }
            MotionEvent.ACTION_UP -> {
                val held = dragging
                dragging = null
                if (held != null && dragged) {
                    val col = ((anchorX(held.col) + dragX - 73f) / STEP_X).roundToInt()
                    val row = ((anchorY(held.row) + dragY - 104f) / STEP_Y).roundToInt()
                    change(Grid.move(layout, held.key, col, row))
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                } else if (tapped && !dragged) {
                    if (picking) pick(x, y)
                    else if (addBox.contains(x, y)) picking = true
                    else stopEdit()
                }
                tapped = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = null
        }
        animateNow()
        return true
    }

    private fun pick(x: Float, y: Float) {
        val key = hidden().withIndex().firstOrNull { (i, _) ->
            val (cx, cy) = choice(i)
            abs(x - cx) < 70f && y > cy - 70f && y < cy + 105f
        }?.value
        picking = false
        if (key == null) return
        val spot = Grid.free(layout, key)
        if (spot == null) Toast.makeText(context, "Нет свободного места", Toast.LENGTH_SHORT).show()
        else change(layout + spot)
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
        if (item.id == stretched && slider(item)) {
            val pivot = if (stretch > 0) rect.bottom else rect.top
            val long = 1f + abs(stretch)
            val narrow = 1f - abs(stretch) * 0.5f
            canvas.scale(narrow, long, rect.centerX(), pivot)
            world.preScale(narrow, long, rect.centerX(), pivot)
        }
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
                val cx = rect.left + 61f
                val cy = rect.centerY()
                canvas.drawCircle(cx, cy, 37f, paint)
                Icons.draw(canvas, "moon", cx, cy, 46f, if (on) 0xFF5E5CE6.toInt() else -1)
                label(canvas, "Focus", rect.left + 115f, cy + 9f, 26f, -1, 600)
                Icons.draw(canvas, "updown", rect.left + 206f, cy, 30f, 0xA0FFFFFF.toInt())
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

    private companion object {
        /** Шаг сетки в макете. */
        const val STEP_X = 155.33f
        const val STEP_Y = 155.4f
    }
}
