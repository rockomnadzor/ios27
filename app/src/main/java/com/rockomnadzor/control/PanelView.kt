package com.rockomnadzor.control

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.bluetooth.BluetoothManager
import android.graphics.drawable.Drawable
import android.provider.AlarmClock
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
    private enum class Form { CIRCLE, PILL, CARD, BARE, SLIDER }

    private class Item(
        val id: String,
        val box: RectF,
        val page: Int,
        var icon: String = id,
        var iconSize: Float = 58f,
        val title: String = "",
    ) {
        var press = 0f
        var speed = 0f
        /** Элемент сетки, которому принадлежит кнопка; у остальных страниц пусто. */
        var key: String? = null
        var form = Form.CIRCLE
        /** Место на экране для страниц вне сетки. */
        val base = RectF(box)
    }

    private val style = Style(context)
    private val theme = PanelService.prefs(context).getInt("theme", Style.LIQUID)

    /** В тёмной теме вытянутые плитки скруглены меньше, чем полная «таблетка». */
    private fun soft(full: Float) = if (theme == Style.DARK) min(full, 44f) else full

    private fun circle(id: String, x: Float, y: Float, r: Float, size: Float, icon: String = id, page: Int = 0) =
        Item(id, RectF(x - r, y - r, x + r, y + r), page, icon, size)

    private fun pill(id: String, title: String, column: Int, row: Int, icon: String = id): Item {
        val x = 73f + column * 303f
        val y = 104f + row * 150f
        return Item(id, RectF(x, y, x + 287f, y + 124f), 2, icon, 46f, title).also { it.form = Form.PILL }
    }

    private fun anchorX(col: Int) = 73f + col * STEP_X
    private fun anchorY(row: Int) = 104f + row * STEP_Y

    /** Кнопки каждого элемента сетки; живут, пока открыта панель, чтобы не терять анимацию нажатия. */
    private val tiles = HashMap<String, List<Item>>()

    private fun parts(key: String) = tiles.getOrPut(key) {
        val ids = when (key) {
            "net" -> listOf("plane", "share", "wifi", "cell", "bluetooth", "hotspot", "vpn", "gear")
            "music" -> listOf("output", "prev", "play", "next")
            else -> listOf(key)
        }
        ids.map { Item(it, RectF(), 0).apply { this.key = key } }
    }

    private fun iconName(id: String) = when (id) {
        "brightness" -> "sun"
        "volume" -> "speaker"
        "focus" -> "moon"
        else -> id
    }

    private fun iconScale(id: String) = when (id) {
        "cell", "rotation", "hotspot" -> 74f
        "wifi", "bluetooth" -> 66f
        "vpn", "calc" -> 64f
        else -> 61f
    }

    /** Расставляет кнопки элемента внутри его прямоугольника. */
    private fun layoutTile(place: Place, rect: RectF) {
        val items = parts(place.key)
        fun at(index: Int, x: Float, y: Float, r: Float, size: Float) = items[index].let {
            place(it.box, rect.left + x, rect.top + y, r)
            it.icon = it.id
            it.iconSize = size
            it.form = if (it.id == "prev" || it.id == "play" || it.id == "next") Form.BARE else Form.CIRCLE
        }
        val kx = rect.width() / (124f + (place.w - 1) * STEP_X)
        when (place.key) {
            "net" -> if (place.w == 2) {
                val k = minOf(kx, 1f)
                at(0, 75f * k, 76f * k, 51f * k, 54f * k)
                at(1, 203f * k, 76f * k, 51f * k, 50f * k)
                at(2, 75f * k, 204f * k, 51f * k, 56f * k)
                at(3, 175f * k, 175f * k, 23f * k, 30f * k)
                at(4, 231f * k, 175f * k, 23f * k, 28f * k)
                at(5, 175f * k, 232f * k, 23f * k, 34f * k)
                at(6, 231f * k, 232f * k, 23f * k, 32f * k)
                items[7].box.setEmpty()
            } else {
                // широкая плитка: восемь крупных кнопок в два ряда
                val step = (rect.width() - 150f) / 3
                for (i in 0..7) at(i, 75f + (i % 4) * step, 76f + (i / 4) * (rect.height() - 152f),
                    minOf(51f, step * 0.42f), minOf(56f, step * 0.45f))
            }
            "music" -> if (place.w == 2) {
                val k = minOf(kx, 1f)
                at(0, 217f * k, 64f * k, 37f * k, 40f * k)
                at(1, 62f * k, 235f * k, 38f * k, 52f * k)
                at(2, 141f * k, 235f * k, 40f * k, 50f * k)
                at(3, 217f * k, 235f * k, 38f * k, 52f * k)
            } else {
                val w = rect.width()
                val h = rect.height()
                at(0, w - 62f, 64f, 37f, 40f)
                at(1, w * 0.56f, h - 56f, 38f, 52f)
                at(2, w * 0.72f, h - 56f, 40f, 50f)
                at(3, w * 0.88f, h - 56f, 38f, 52f)
            }
            else -> {
                val item = items[0]
                item.icon = if (place.key.startsWith(Grid.APP)) "app" else iconName(item.id)
                item.box.set(rect)
                item.form = when {
                    item.id == "brightness" || item.id == "volume" -> Form.SLIDER
                    place.w == 1 && place.h == 1 -> Form.CIRCLE
                    place.h == 1 -> Form.PILL
                    else -> Form.CARD
                }
                if (item.form == Form.CIRCLE) {
                    val r = minOf(rect.width(), rect.height()) / 2 + 1f
                    place(item.box, rect.centerX(), rect.centerY(), r)
                    item.iconSize = iconScale(item.id) * r / 63f
                } else {
                    item.iconSize = when (item.form) {
                        Form.CARD -> 120f
                        Form.SLIDER -> 56f
                        else -> 52f
                    }
                }
            }
        }
    }

    private val others = listOf(
        // вторая страница: плеер
        circle("output", 601f, 180f, 40f, 44f, page = 1),
        circle("prev", 240f, 850f, 60f, 80f, page = 1).also { it.form = Form.BARE },
        circle("play", 368f, 850f, 62f, 74f, page = 1).also { it.form = Form.BARE },
        circle("next", 496f, 850f, 60f, 80f, page = 1).also { it.form = Form.BARE },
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
    private var items = layout.flatMap { parts(it.key) } + others
    /** Кнопки над плитками: редактирование и выключение. */
    private val tops = (if (style.flag(Style.BUTTONS)) {
        listOf(circle("edit", 103f, 40f, 32f, 0f), circle("power", 633f, 40f, 32f, 0f))
    } else emptyList()) + listOfNotNull(
        // системная шторка перехвачена, поэтому к уведомлениям ведёт своя кнопка
        ShadeService.instance?.let { Item("notify", RectF(218f, 1200f, 518f, 1272f), 0) },
    )
    private var editing = false
    private var dragging: Place? = null
    private var resizing: String? = null
    private var beforeResize = emptyList<Place>()
    private var dragX = 0f
    private var dragY = 0f
    private var tapped = false
    /** Открытое поверх панели окно: раскрытая плитка или список. */
    private var overlay: Overlay? = null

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

    /** Палец тянет панель с полоски: [fraction] от 0 (не видно) до 1 (открыта). */
    fun follow(fraction: Float) {
        following = true
        followTo = fraction.coerceIn(0f, 1f)
        animateNow()
    }

    /** Палец отпущен: доехать до конца или уехать обратно. */
    fun settle(open: Boolean) {
        following = false
        if (!open) dismiss() else animateNow()
    }

    private fun buzz(kind: Int = HapticFeedbackConstants.VIRTUAL_KEY) {
        if (style.flag(Style.HAPTIC)) performHapticFeedback(kind)
    }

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
        if (wide && place.row >= 4 && place.w == 1 && place.h == 1) {
            val cx = rightLeft + rightStep * (place.col + 0.5f)
            val cy = 104f + rightRadius + (place.row - 4) * rightStep
            return RectF(cx - rightRadius, cy - rightRadius, cx + rightRadius, cy + rightRadius)
        }
        return RectF(x, y, x + 124f + (place.w - 1) * STEP_X, y + 124f + (place.h - 1) * STEP_Y)
    }

    private fun arrange() {
        layout.forEach { layoutTile(it, tileRect(it)) }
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
        items = layout.flatMap { parts(it.key) } + others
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
        overlay = null
        dragging = null
        resizing = null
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
    private var following = false
    private var followTo = 0f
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
        val x = (downX - left0) / scale
        val y = (downY - top0) / scale
        if (item == null) {
            val card = if (page == 0) layout.firstOrNull { tileRect(it).contains(x, y) } else null
            buzz(HapticFeedbackConstants.LONG_PRESS)
            when {
                card != null -> expand(card.key, tileRect(card))
                // долгое нажатие по пустому месту включает редактирование, как в iOS
                !wide && page == 0 -> startEdit()
                else -> openSettings("gear")
            }
            return@Runnable
        }
        if (item.page < 0 || item in tops) return@Runnable
        buzz(HapticFeedbackConstants.LONG_PRESS)
        active = null
        expand(item.id, RectF(item.box))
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
        if (layout.any { it.key == "night" } || overlay is Sliders) {
            Shell.run(context, "settings get secure night_display_activated") {
                set("night", it.trim() == "1")
                invalidate()
            }
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (active?.id != "volume" && overlay?.pressed != true) volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        if (active?.id != "brightness" && overlay?.pressed != true) {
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
            "notify" -> {
                dismiss()
                Handler(Looper.getMainLooper()).postDelayed({ ShadeService.instance?.notifications() }, 350)
            }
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
            "night" -> flip(item, "settings put secure night_display_activated 1",
                "settings put secure night_display_activated 0")
            "memory" -> cleanMemory()
            "lock" -> lockScreen()
            "record" -> record()
            "shot" -> screenshot()
            "torch" -> torchId()?.let { runCatching { camera.setTorchMode(it, "torch" !in state) } }
            "prev" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "play" -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            else -> if (item.id.startsWith(Grid.APP)) launch(item.id.removePrefix(Grid.APP)) else openSettings(item.id)
        }
        invalidate()
    }

    private fun launch(name: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(name)
        if (intent == null) {
            Toast.makeText(context, "Приложение удалено", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        dismiss()
    }

    private fun freeMemory(): Long {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return info.availMem / (1024 * 1024)
    }

    private fun cleanMemory() {
        if (!Shell.granted()) return shell("true")
        val before = freeMemory()
        Shell.run(context, "am kill-all") {
            val gained = (freeMemory() - before).coerceAtLeast(0)
            Toast.makeText(context, "Освобождено $gained МБ, свободно ${freeMemory()} МБ", Toast.LENGTH_SHORT).show()
        }
    }

    private fun lockScreen() {
        if (!Shell.granted()) return shell("true")
        val app = context.applicationContext
        dismiss()
        Handler(Looper.getMainLooper()).postDelayed({ Shell.run(app, "input keyevent 223") }, 300)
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
            "timer" -> Intent(AlarmClock.ACTION_SHOW_TIMERS)
            "night" -> Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS)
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
        following = false
        animateNow()
    }

    // --- касания ---

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = (event.x - left0) / scale
        val y = (event.y - top0) / scale
        overlay?.let {
            it.touch(event, x, y)
            animateNow()
            return true
        }
        if (editing) return editTouch(event, x, y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // палец уже на панели: полоска ею больше не управляет
                following = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().apply { addMovement(event) }
                downX = event.x
                downY = event.y
                dragged = false
                held = false
                // у маленьких кружков зона нажатия чуть больше самих кружков
                val visible = items.filter { it.page == page } + pages +
                    if (page != 0) emptyList() else if (wide) tops.filter { it.id == "power" } else tops
                active = visible.firstOrNull { !it.box.isEmpty && it.box.contains(x, y) }
                    ?: visible.firstOrNull { !it.box.isEmpty && it.box.width() < 60 && RectF(it.box).apply { inset(-5f, -5f) }.contains(x, y) }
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
                        buzz()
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
                    overlay != null -> { overlay = null; animateNow() }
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

    private fun slider(item: Item) = item.form == Form.SLIDER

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
        val size = style.part(Style.SIZE)
        if (wide) {
            scale = min(w / 1500f, h / 760f) * size
            span = w / scale
            left0 = 0f
            top0 = h / 2f - 372f * scale
            if (layout.any { it.row < 4 && it.row + it.h > 4 }) {
                scale = min(w / 1500f, h / 920f) * size
                span = w / scale
                top0 = h / 2f - 450f * scale
            }
        } else {
            scale = min(w / 736f, h / 1308f) * size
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
        val pace = style.part(Style.SPEED)
        // чем больше упругость, тем слабее тормоз пружин
        val brake = 1.3f - style.part(Style.BOUNCE) * 0.85f
        left *= pace
        while (left > 0f) {
            val dt = min(left, 0.004f)
            if (following && !closing) {
                appear += (followTo - appear) * min(1f, dt * 45f)
                appearSpeed = 0f
            } else {
                val target = if (closing) 0f else 1f
                appearSpeed += (target - appear) * 320f * dt
                appearSpeed -= appearSpeed * 30f * brake * dt
                appear += appearSpeed * dt
            }
            positionSpeed += (page - position) * 220f * dt
            positionSpeed -= positionSpeed * 27f * brake * dt
            position += positionSpeed * dt
            pullSpeedX += ((pullToX - pullX) * 420f - pullSpeedX * 26f * brake) * dt
            pullSpeedY += ((pullToY - pullY) * 420f - pullSpeedY * 26f * brake) * dt
            pullX += pullSpeedX * dt
            pullY += pullSpeedY * dt
            stretchSpeed += ((stretchTo - stretch) * 500f - stretchSpeed * 22f) * dt
            stretch += stretchSpeed * dt
            for (item in items + pages + tops) {
                val press = if (item === active) 1f else 0f
                item.speed += (press - item.press) * 500f * dt
                item.speed -= item.speed * 28f * brake * dt
                item.press += item.speed * dt
            }
            overlay?.step(dt, brake)
            left -= dt
        }
        val goal = if (closing) 0f else if (following) followTo else 1f
        if (abs(goal - appear) > 0.002f) moving = true
        if (overlay?.moving() == true) moving = true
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
            screen.set(0f, 0f, image.width.toFloat(), image.height.toFloat())
            // размытие фона — это смесь чёткого снимка и размытого
            val blur = style.part(Style.BLUR)
            if (blur < 1f) {
                paint.alpha = (255 * shown).toInt()
                canvas.drawBitmap(image.sharp, null, screen, paint)
            }
            paint.alpha = (255 * shown * blur).toInt()
            canvas.drawBitmap(image.soft, null, screen, paint)
            paint.alpha = 255
        }
        // без снимка и размытия фон делаем плотнее, чтобы плитки читались
        val extra = if (image != null) 0f else if (blurred) 0f else 0.4f
        val strength = when (theme) {
            Style.GREY -> style.part(Style.DIM) * 1.2f
            Style.DARK -> style.part(Style.DIM) * 0.5f
            else -> style.part(Style.DIM)
        }
        val dim = (255 * (strength + extra).coerceAtMost(0.95f)).toInt()
        val tone = Style.backgrounds.getOrElse(PanelService.prefs(context).getInt("background", 0)) { Style.backgrounds[0] }
        val color = when (theme) {
            Style.GREY -> 0x6E6E70
            Style.DARK -> 0x101014
            else -> tone.second
        }
        canvas.drawColor(((dim * shown).toInt() shl 24) or color)
        val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(),
            (255 * (shown * 1.6f).coerceAtMost(1f)).toInt())
        if (!editing && style.flag(Style.STATUS)) status(canvas)
        canvas.translate(left0, top0)
        canvas.scale(scale, scale)
        world.setTranslate(left0, top0)
        world.preScale(scale, scale)
        val entrance = PanelService.prefs(context).getInt("entrance", 0)
        if (entrance == 2) {
            val zoom = 0.82f + 0.18f * appear
            canvas.scale(zoom, zoom, span / 2, if (wide) 400f else 600f)
            world.preScale(zoom, zoom, span / 2, if (wide) 400f else 600f)
        }
        // панель выезжает и тянется за пальцем как одно целое
        val travel = if (entrance == 2) 0f else (if (entrance == 1) 1f else -1f) * height / scale * 0.7f
        val slide = pullY + (1f - appear) * travel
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
                if (!editing) tops.forEach { if (it.id == "power" || !wide) topButton(canvas, it) }
            } else {
                cardsOf(number).forEach { glass(canvas, it, round(it, 60f), 0x3A) }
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
        canvas.restoreToCount(layer)
        overlay?.let {
            // окна поверх панели не выезжают вместе с плитками
            val save = canvas.save()
            canvas.translate(left0, top0)
            canvas.scale(scale, scale)
            it.draw(canvas, RectF(-left0 / scale, -top0 / scale, (width - left0) / scale, (height - top0) / scale))
            canvas.restoreToCount(save)
        }
    }

    var blurred = false

    /** Снимок того, что было под панелью. Без него остаётся простое полупрозрачное стекло. */
    var backdrop: Glass? = null
        set(value) {
            field = value
            lens = if (value != null && android.os.Build.VERSION.SDK_INT >= 33) {
                runCatching { Lens(value, style) }.getOrNull()
            } else null
        }
    private var lens: Lens? = null
    private val refraction = style.flag(Style.REFRACTION)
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
        if (theme == Style.DARK) {
            // тёмные плитки без кромки: цвет обоев просвечивает сквозь них
            paint.color = 0x80101014.toInt()
            canvas.drawRoundRect(rect, radius, radius, paint)
            return
        }
        val liquid = lens.takeIf { theme == Style.LIQUID && refraction }
        if (liquid != null && canvas.isHardwareAccelerated && android.os.Build.VERSION.SDK_INT >= 33 &&
            (backdrop!!.width > backdrop!!.height) == (width > height)
        ) {
            paint.color = -1
            paint.shader = liquid.shader(rect, radius, world, resources.displayMetrics.density / scale)
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.shader = null
            return
        }
        val milk = if (theme == Style.GREY) 0x36 else (alpha * style.number(Style.LIFT) / Style.LIFT.initial).coerceIn(10, 160)
        paint.color = (milk shl 24) or 0xFFFFFF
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

    private fun round(rect: RectF, full: Float = min(rect.width(), rect.height()) / 2) =
        full * style.part(Style.CORNER)

    /** Плитка целиком: подложка, кнопки и всё, что на ней нарисовано. */
    private fun tileDraw(canvas: Canvas, place: Place) {
        if (place.key == "net" || place.key == "music") {
            val rect = tileRect(place)
            glass(canvas, rect, round(rect, 60f), 0x3A)
        }
        if (place.key == "music") media(canvas, place, tileRect(place))
        parts(place.key).forEach { if (!it.box.isEmpty) draw(canvas, it) }
        if (style.flag(Style.LABELS) && place.w == 1 && place.h == 1) {
            val rect = tileRect(place)
            label(canvas, fit(name(place.key), 18f, 150f), rect.centerX(), rect.bottom + 22f, 18f, -1, 600,
                Paint.Align.CENTER)
        }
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
        layout.forEach { if (it.key != held?.key) editTile(canvas, it) }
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
        val radius = round(rect, min(60f, min(rect.width(), rect.height()) / 2)) + 6f
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f
        paint.color = 0x40FFFFFF
        box.set(rect)
        box.inset(-6f, -6f)
        canvas.drawRoundRect(box, radius, radius, paint)
        if (Grid.sizes(place.key).size > 1) {
            // дуга в углу: потяни, чтобы изменить размер
            val corner = round(rect, min(62f, min(rect.width(), rect.height()) / 2)).coerceAtLeast(30f)
            glassArc(canvas, rect.right - corner, rect.bottom - corner, corner + 2f)
        }
        // стеклянный кружок с минусом убирает элемент
        val badge = RectF(rect.left - 14f, rect.top - 14f, rect.left + 38f, rect.top + 38f)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0x40000000
        canvas.drawCircle(badge.centerX(), badge.centerY() + 2f, 28f, paint)
        glass(canvas, badge, 26f, 0x50)
        paint.color = -1
        canvas.drawRoundRect(rect.left + 0f, rect.top + 9.5f, rect.left + 24f, rect.top + 14.5f, 2.5f, 2.5f, paint)
    }

    private val arc = Path()
    private val arcShape = Path()
    private val arcBounds = RectF()

    /** Изогнутая стеклянная «капля» вдоль угла плитки. */
    private fun glassArc(canvas: Canvas, x: Float, y: Float, radius: Float) {
        arc.reset()
        arc.addArc(x - radius, y - radius, x + radius, y + radius, 16f, 58f)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 22f
        // из толстой линии получаем контур, чтобы залить его стеклом и обвести бликом
        arcShape.reset()
        paint.getFillPath(arc, arcShape)
        arcShape.computeBounds(arcBounds, true)
        paint.strokeWidth = 27f
        paint.color = 0x38000000
        canvas.drawPath(arc, paint)
        val save = canvas.save()
        canvas.clipPath(arcShape)
        val wider = RectF(arcBounds).apply { inset(-30f, -30f) }
        glass(canvas, wider, 30f, 0x50)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0x26FFFFFF
        canvas.drawPaint(paint)
        canvas.restoreToCount(save)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f
        paint.color = -1
        paint.shader = LinearGradient(arcBounds.left, arcBounds.top, arcBounds.right, arcBounds.bottom,
            intArrayOf(0xE0FFFFFF.toInt(), 0x30FFFFFF, 0x30FFFFFF, 0xC0FFFFFF.toInt()),
            floatArrayOf(0f, 0.38f, 0.62f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(arcShape, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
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
        if (item.id == "notify") {
            paint.style = Paint.Style.FILL
            label(canvas, "Уведомления", x, y + 10f, 28f, -1, 600, Paint.Align.CENTER)
        } else if (item.id == "edit") {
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
        "timer" to "Таймер", "night" to "Тёплый экран", "memory" to "Память", "lock" to "Блокировка",
    )

    private val appCache = HashMap<String, Pair<String, Bitmap?>>()

    /** Название и значок установленного приложения. */
    private fun app(name: String) = appCache.getOrPut(name) {
        runCatching {
            val manager = context.packageManager
            val info = manager.getApplicationInfo(name, 0)
            manager.getApplicationLabel(info).toString() to bitmap(manager.getApplicationIcon(info))
        }.getOrDefault("Нет" to null)
    }

    private fun bitmap(icon: Drawable): Bitmap {
        val picture = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 144, 144)
        icon.draw(Canvas(picture))
        return picture
    }

    private fun name(key: String) =
        if (key.startsWith(Grid.APP)) app(key.removePrefix(Grid.APP)).first else names[key].orEmpty()

    /** Значок элемента в списках и на плитках. */
    private fun symbol(canvas: Canvas, key: String, x: Float, y: Float, size: Float, color: Int) {
        if (key.startsWith(Grid.APP)) {
            val picture = app(key.removePrefix(Grid.APP)).second ?: return
            box.set(x - size * 0.62f, y - size * 0.62f, x + size * 0.62f, y + size * 0.62f)
            paint.shader = null
            paint.color = -1
            paint.isFilterBitmap = true
            canvas.drawBitmap(picture, null, box, paint)
            return
        }
        val icon = when (key) {
            "net" -> "wifi"
            "music" -> "note"
            "brightness" -> "sun"
            "volume" -> "speaker"
            "focus" -> "moon"
            "hotspot" -> "link"
            "vpn" -> "globe"
            else -> key
        }
        Icons.draw(canvas, icon, x, y, size, color)
    }

    private fun addElement(key: String) {
        val spot = Grid.free(layout, key)
        if (spot == null) Toast.makeText(context, "Нет свободного места", Toast.LENGTH_SHORT).show()
        else change(layout + spot)
    }

    private fun pickElement() {
        val hidden = Grid.keys.filter { key -> layout.none { it.key == key } }
        val choices = hidden.map { key ->
            Choice(name(key), { canvas, x, y -> symbol(canvas, key, x, y, 56f, -1) }) {
                overlay = null
                addElement(key)
            }
        } + Choice("Приложение", { canvas, x, y ->
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.color = -1
            for (i in 0..3) {
                val l = x - 24f + (i % 2) * 27f
                val t = y - 24f + (i / 2) * 27f
                canvas.drawRoundRect(l, t, l + 21f, t + 21f, 6f, 6f, paint)
            }
        }) { pickApp() }
        overlay = Picker(ink, "Добавить элемент", choices) { overlay = null }
    }

    private fun pickApp() {
        val manager = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val choices = manager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(manager).toString() }
            .distinctBy { it.first }
            .filter { (id, _) -> id != context.packageName && layout.none { it.key == Grid.APP + id } }
            .sortedBy { it.second.lowercase() }
            .map { (id, title) ->
                Choice(title, { canvas, x, y -> symbol(canvas, Grid.APP + id, x, y, 80f, -1) }) {
                    overlay = null
                    addElement(Grid.APP + id)
                }
            }
        overlay = Picker(ink, "Приложения", choices) { overlay = null }
    }

    private val ink by lazy { Ink(font) }
    private var networks = emptyList<Geometry.Network>()
    private var wifiName = ""

    private fun closeOverlay() {
        overlay = null
        animateNow()
    }

    private fun show(window: Overlay, from: RectF) {
        // окно растёт из того места, где была плитка
        window.anchor = from
        overlay = window
        animateNow()
    }

    /** Нажимает кнопку с этим именем, как будто по ней тапнули на панели. */
    private fun press(id: String) = tap(Item(id, RectF(), 0))

    private fun streamLevel(icon: String, stream: Int) = Level(icon, {
        audio.getStreamVolume(stream).toFloat() / audio.getStreamMaxVolume(stream)
    }, {
        runCatching { audio.setStreamVolume(stream, (it * audio.getStreamMaxVolume(stream) + 0.5f).toInt(), 0) }
        if (stream == AudioManager.STREAM_MUSIC) volume = it
        invalidate()
    })

    private fun settingsButton(id: String) = Button("Настройки", { false }) { openSettings(id) }

    /** Долгое нажатие раскрывает плитку; чему раскрываться нечем, открывает настройки. */
    private fun expand(id: String, from: RectF) {
        val window = when (id) {
            "brightness" -> Sliders(ink, "Яркость", listOf(Level("sun", { brightness }, {
                brightness = it
                if (SystemClock.uptimeMillis() - brightnessSent > 100) flushBrightness()
                invalidate()
            }, { flushBrightness() })), listOf(
                Button("Тёмная тема", { "contrast" in state }) { press("contrast") },
                Button("Тёплый экран", { "night" in state }) { press("night") },
                settingsButton("brightness"),
            ), ::closeOverlay)
            "volume" -> Sliders(ink, "Громкость", listOf(
                streamLevel("note", AudioManager.STREAM_MUSIC),
                streamLevel("speaker", AudioManager.STREAM_RING),
                streamLevel("timer", AudioManager.STREAM_ALARM),
            ), listOf(settingsButton("volume")), ::closeOverlay)
            "torch" -> torchWindow() ?: return
            "wifi" -> wifiWindow()
            "bluetooth" -> Rows(ink, "Bluetooth", ::bluetoothRows, ::closeOverlay)
            "net" -> Rows(ink, "Связь", ::connectionRows, ::closeOverlay)
            "focus" -> Rows(ink, "Фокусирование", ::focusRows, ::closeOverlay)
            "music", "play", "prev", "next", "output" -> Player(ink, { media }, { art },
                streamLevel("speaker", AudioManager.STREAM_MUSIC), {
                    mediaKey(when (it) {
                        -1 -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                        1 -> KeyEvent.KEYCODE_MEDIA_NEXT
                        else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    })
                }, { openSettings("output") }, ::closeOverlay)
            else -> return if (id.startsWith(Grid.APP)) appInfo(id.removePrefix(Grid.APP)) else openSettings(id)
        }
        show(window, from)
        // состояния для кнопок окна читаем сразу
        refresh()
    }

    private fun appInfo(name: String) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$name"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        dismiss()
    }

    /** Ползунок силы света есть с Android 13 и не на всех телефонах. */
    private fun torchWindow(): Overlay? {
        val id = torchId() ?: return null
        var levels = 1
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            levels = runCatching {
                camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)
            }.getOrNull() ?: 1
        }
        val toggle = Button("Включить или выключить", { "torch" in state }) { press("torch") }
        var value = if ("torch" in state) 1f else 0f
        val sliders = if (levels <= 1) emptyList() else listOf(Level("torch", { value }, {
            value = it
            if (android.os.Build.VERSION.SDK_INT >= 33) runCatching {
                if (it <= 0f) camera.setTorchMode(id, false)
                else camera.turnOnTorchWithStrengthLevel(id, (it * levels + 0.5f).toInt().coerceIn(1, levels))
            }
            invalidate()
        }))
        return Sliders(ink, "Фонарик", sliders, listOf(toggle), ::closeOverlay)
    }

    private fun wifiWindow(): Overlay {
        fun read() {
            Shell.run(context, "cmd wifi list-scan-results") {
                networks = Geometry.networks(it)
                invalidate()
            }
            Shell.run(context, "cmd wifi status") {
                wifiName = Regex("Wifi is connected to \"(.*)\"").find(it)?.groupValues?.get(1).orEmpty()
                invalidate()
            }
        }
        Shell.run(context, "cmd wifi start-scan")
        read()
        ui.postDelayed({ if (isAttachedToWindow) read() }, 3000)
        return Rows(ink, "Wi-Fi", ::wifiRows, ::closeOverlay)
    }

    /** Подключаться к сети отдаём системе: пароли и ключи ей виднее. */
    private fun wifiPanel() {
        val action = if (android.os.Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI
        else Settings.ACTION_WIFI_SETTINGS
        runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        dismiss()
    }

    private fun switchRow(id: String, title: String, icon: String = id) =
        Row(title, if (id in state) "Включено" else "Выключено", icon, id in state) { press(id) }

    private fun wifiRows(): List<Row> {
        val rows = mutableListOf(switchRow("wifi", "Wi-Fi"))
        if ("wifi" in state) {
            if (!Shell.granted()) rows.add(Row("Список сетей", "Нужен Shizuku", null, false) { wifiPanel() })
            networks.forEach {
                val note = when {
                    it.name == wifiName -> "Подключено"
                    it.locked -> "Защищённая"
                    else -> "Открытая"
                }
                rows.add(Row(it.name, note, "wifi", it.name == wifiName) { wifiPanel() })
            }
        }
        rows.add(Row("Настройки Wi-Fi", "", "gear", false) { openSettings("wifi") })
        return rows
    }

    private fun bluetoothRows(): List<Row> {
        val rows = mutableListOf(switchRow("bluetooth", "Bluetooth"))
        val paired = runCatching {
            context.getSystemService(BluetoothManager::class.java).adapter.bondedDevices
                .map { it.name ?: it.address }.sorted()
        }.getOrNull()
        if (paired == null) {
            rows.add(Row("Список устройств", "Открой приложение, чтобы выдать доступ", null, false) {
                openSettings("gear")
            })
        } else {
            paired.forEach { rows.add(Row(it, "Сопряжено", "bluetooth", false) { openSettings("bluetooth") }) }
        }
        rows.add(Row("Настройки Bluetooth", "", "gear", false) { openSettings("bluetooth") })
        return rows
    }

    private fun connectionRows() = listOf(
        switchRow("plane", "Авиарежим"),
        switchRow("wifi", "Wi-Fi"),
        switchRow("cell", "Мобильные данные"),
        switchRow("bluetooth", "Bluetooth"),
        switchRow("nfc", "NFC"),
        Row("Модем", "Открыть настройки", "link", false) { openSettings("hotspot") },
        Row("VPN", "Открыть настройки", "globe", "vpn" in state) { openSettings("vpn") },
    )

    private fun focusRows(): List<Row> {
        val mode = global("zen_mode")
        fun row(title: String, note: String, value: Int, command: String) =
            Row(title, note, "moon", mode == value) {
                shell("cmd notification set_dnd $command")
            }
        return listOf(
            row("Выключено", "Приходит всё", 0, "off"),
            row("Только важные", "Избранные звонки и приложения", 1, "priority"),
            row("Только будильники", "", 3, "alarms"),
            row("Полная тишина", "", 2, "none"),
            Row("Настройки", "", "gear", false) { openSettings("focus") },
        )
    }

    private fun editTouch(event: MotionEvent, x: Float, y: Float): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragged = false
                tapped = false
                dragging = null
                resizing = null
                dragX = 0f
                dragY = 0f
                val minus = layout.firstOrNull {
                    val rect = tileRect(it)
                    abs(x - rect.left - 12f) < 36f && abs(y - rect.top - 12f) < 36f
                }
                if (minus != null) {
                    buzz()
                    change(layout - minus)
                    return true
                }
                val corner = layout.firstOrNull {
                    val rect = tileRect(it)
                    Grid.sizes(it.key).size > 1 && abs(x - rect.right + 14f) < 34f && abs(y - rect.bottom + 14f) < 34f
                }
                if (corner != null) {
                    resizing = corner.key
                    beforeResize = layout
                    buzz()
                    return true
                }
                dragging = layout.firstOrNull { tileRect(it).contains(x, y) }
                if (dragging == null) tapped = true else buzz()
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) dragged = true
                val key = resizing
                if (key != null && dragged) {
                    val place = layout.firstOrNull { it.key == key } ?: return true
                    val rect = tileRect(place)
                    val w = ((x - rect.left - 124f) / STEP_X).roundToInt() + 1
                    val h = ((y - rect.top - 124f) / STEP_Y).roundToInt() + 1
                    val new = Grid.resize(beforeResize, key, w, h)
                    if (new != layout) {
                        buzz()
                        change(new)
                    }
                } else if (dragging != null && dragged) {
                    dragX = (event.x - downX) / scale
                    dragY = (event.y - downY) / scale
                }
            }
            MotionEvent.ACTION_UP -> {
                val held = dragging
                dragging = null
                resizing = null
                if (held != null && dragged) {
                    val col = ((anchorX(held.col) + dragX - 73f) / STEP_X).roundToInt()
                    val row = ((anchorY(held.row) + dragY - 104f) / STEP_Y).roundToInt()
                    change(Grid.move(layout, held.key, col, row))
                    buzz()
                } else if (tapped && !dragged) {
                    if (addBox.contains(x, y)) pickElement() else stopEdit()
                }
                tapped = false
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = null
                resizing = null
            }
        }
        animateNow()
        return true
    }

    /** Обложка и название внутри плитки плеера. */
    private fun media(canvas: Canvas, place: Place, rect: RectF) {
        val playing = media
        val big = place.w > 2
        val k = min(1f, rect.width() / (124f + (place.w - 1) * STEP_X))
        val art = if (big) RectF(rect.left + 26f, rect.top + 30f, rect.left + 246f, rect.bottom - 30f)
        else RectF(rect.left + 25f * k, rect.top + 27f * k, rect.left + 121f * k, rect.top + 122f * k)
        cover(canvas, art, 20f)
        val x = if (big) art.right + 28f else rect.left + 29f * k
        val width = if (big) rect.right - x - 30f else rect.width() - 43f
        val y = if (big) rect.top + 134f else rect.top + 159f * k
        if (playing == null) {
            label(canvas, "Not Playing", x, y + 15f * k, 26f * k, -1, 600)
        } else {
            label(canvas, fit(playing.title, 26f * k, width), x, y, 26f * k, -1, 650)
            label(canvas, fit(playing.artist, 25f * k, width), x, y + 31f * k, 25f * k, 0xA0FFFFFF.toInt())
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
        val on = item.id in state
        val size = item.iconSize * style.part(Style.ICON)
        val glyph = if (on) tint(item.id, small) else -1
        when (item.form) {
            Form.BARE -> {
                val icon = if (item.id == "play" && media?.playing == true) "pause" else item.icon
                Icons.draw(canvas, icon, rect.centerX(), rect.centerY(), size, -1)
            }
            Form.PILL -> {
                glass(canvas, rect, soft(round(rect)), 0x34)
                val cx = rect.left + 62f
                val cy = rect.centerY()
                paint.shader = null
                paint.style = Paint.Style.FILL
                paint.color = if (on) fillColor(item.id) else 0x30FFFFFF
                canvas.drawCircle(cx, cy, 40f, paint)
                if (item.id.startsWith(Grid.APP)) symbol(canvas, item.id, cx, cy, 52f, -1)
                else symbol(canvas, iconFor(item, on), cx, cy, 46f * style.part(Style.ICON), if (on) tint(item.id, false) else -1)
                label(canvas, fit(item.title.ifEmpty { name(item.id) }, 24f, rect.width() - 127f),
                    rect.left + 114f, cy + 8f, 24f, -1, 600)
            }
            Form.CARD -> {
                if (on) fill(canvas, rect, round(rect, 60f), fillColor(item.id))
                else glass(canvas, rect, round(rect, 60f), 0x3A)
                if (item.id.startsWith(Grid.APP)) symbol(canvas, item.id, rect.centerX(), rect.centerY() - 24f, 116f, -1)
                else symbol(canvas, iconFor(item, on), rect.centerX(), rect.centerY() - 24f, size, glyph)
                label(canvas, fit(name(item.id), 27f, rect.width() - 30f), rect.centerX(), rect.bottom - 34f, 27f,
                    glyph, 600, Paint.Align.CENTER)
            }
            Form.SLIDER -> level(canvas, item, soft(round(rect, min(62f, rect.width() / 2))))
            Form.CIRCLE -> {
                val radius = round(rect)
                if (on) fill(canvas, rect, radius, fillColor(item.id)) else glass(canvas, rect, radius, 0x3A)
                if (item.id.startsWith(Grid.APP)) symbol(canvas, item.id, rect.centerX(), rect.centerY(), rect.width() * 0.56f, -1)
                else symbol(canvas, iconFor(item, on), rect.centerX(), rect.centerY(), size, glyph)
            }
        }
        canvas.restoreToCount(save)
        world.set(before)
    }

    private fun fill(canvas: Canvas, rect: RectF, radius: Float, color: Int) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawRoundRect(rect, radius, radius, paint)
    }

    private fun iconFor(item: Item, on: Boolean) = when {
        item.id == "wifi" && !on -> "wifiOff"
        item.id == "hotspot" && !on -> "linkOff"
        item.id == "hotspot" -> "link"
        item.id == "vpn" -> "globe"
        else -> item.icon
    }

    private val accent = Style.accents.getOrElse(PanelService.prefs(context).getInt("accent", 0)) { Style.accents[0] }.second

    /** Цвет включённого кружка: авиарежим оранжевый, Wi-Fi синий, данные зелёные, остальное белое. */
    private fun fillColor(id: String) = if (accent != 0) accent else if (theme == Style.GREY) {
        0xF5FFFFFF.toInt()
    } else when (id) {
        "plane" -> 0xFFFFAA38.toInt()
        "wifi" -> if (theme == Style.DARK) 0xFAFFFFFF.toInt() else 0xFF0A84FF.toInt()
        "cell" -> 0xFF34C759.toInt()
        else -> 0xFAFFFFFF.toInt()
    }

    private fun tint(id: String, small: Boolean) = if (accent != 0) -1 else if (theme == Style.GREY) {
        0xFF4A4A4E.toInt()
    } else when (id) {
        "wifi" -> if (theme == Style.DARK) 0xFF55555A.toInt() else -1
        "plane", "cell" -> -1
        "rotation" -> 0xFFFF8A8F.toInt()
        "record" -> 0xFFFF3B30.toInt()
        "battery" -> 0xFFE6A800.toInt()
        "focus" -> 0xFF5E5CE6.toInt()
        "night" -> 0xFFFF8A00.toInt()
        "bluetooth" -> if (small || theme == Style.DARK) 0xFF55555A.toInt() else 0xFF0A84FF.toInt()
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
        paint.color = if (accent != 0) accent else 0xFAFFFFFF.toInt()
        val edge = rect.bottom - rect.height() * value
        canvas.drawRect(rect.left, edge, rect.right, rect.bottom, paint)
        canvas.restoreToCount(inner)
        val y = rect.bottom - 63f
        val icon = if (volumeSlider && value == 0f) "muted" else item.icon
        val color = when {
            edge >= y || accent != 0 -> -1
            theme == Style.GREY -> 0xFF6E6E72.toInt()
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
