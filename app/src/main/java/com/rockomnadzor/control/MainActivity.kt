package com.rockomnadzor.control

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.res.ColorStateList
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

/** Настройка: разрешения и вид. */
class MainActivity : Activity() {
    private lateinit var font: Typeface
    private val gray = 0xFF8E8E93.toInt()
    private val blue = 0xFF0A84FF.toInt()

    private val binder = Shizuku.OnBinderReceivedListener { runOnUiThread { ready() } }
    private val answer = Shizuku.OnRequestPermissionResultListener { _, result ->
        runOnUiThread { if (result == PackageManager.PERMISSION_GRANTED) ready() else build() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        font = Typeface.createFromAsset(assets, "fonts/inter.ttf")
        Shizuku.addBinderReceivedListenerSticky(binder)
        Shizuku.addRequestPermissionResultListener(answer)
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binder)
        Shizuku.removeRequestPermissionResultListener(answer)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        build()
        if (Settings.canDrawOverlays(this)) PanelService.start(this)
    }

    private fun ready() {
        if (!Shell.granted()) return build()
        Shell.grantAll(this) {
            if (Settings.canDrawOverlays(this)) PanelService.start(this)
            build()
        }
        build()
    }

    private fun connect() {
        when {
            !Shell.running() -> {
                val app = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (app != null) startActivity(app) else open("https://shizuku.rikka.app/download/")
            }
            !Shell.granted() -> Shizuku.requestPermission(1)
            else -> ready()
        }
    }

    /** Кнопка в быстрых настройках открывает панель при любом способе навигации. */
    private fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, PanelTile::class.java), "Пункт управления",
                Icon.createWithResource(this, R.drawable.tile), mainExecutor,
            ) { result ->
                if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                    Toast.makeText(this, "Кнопка уже в шторке", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            Toast.makeText(this, "Открой шторку, нажми на карандаш и перетащи «Пункт управления»",
                Toast.LENGTH_LONG).show()
        }
    }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        typeface = font
        setTextColor(color)
    }

    private fun row(title: String, color: Int, run: () -> Unit) = label(title, 17f, color).apply {
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setOnClickListener { run() }
    }

    private fun toggle(title: String, value: Boolean, set: (Boolean) -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(2), 0, dp(2))
        val control = GlassSwitch(context, value, true, set).apply { contentDescription = title }
        addView(label(title, 17f, -1), LinearLayout.LayoutParams(0, -2, 1f))
        addView(control)
        setOnClickListener { control.toggle() }
    }

    private fun LinearLayout.section(title: String, note: String, vararg rows: View) {
        addView(label(title.uppercase(), 13f, gray).apply { setPadding(dp(16), dp(20), 0, dp(8)) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1C1C1E.toInt()); cornerRadius = dp(14).toFloat() }
            rows.forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
        })
        if (note.isNotEmpty()) addView(label(note, 13f, gray).apply { setPadding(dp(16), dp(8), dp(16), 0) })
    }

    private var scroll: ScrollView? = null

    private fun restart() {
        if (Settings.canDrawOverlays(this)) PanelService.start(this)
    }

    private fun slider(option: Style.Option) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(6))
        val prefs = PanelService.prefs(context)
        val value = prefs.getInt(option.key, option.initial).coerceIn(option.min, option.max)
        val title = label("${option.title}: $value${option.unit}", 16f, -1)
        addView(title)
        addView(SeekBar(context).apply {
            max = option.max - option.min
            progress = value - option.min
            progressTintList = ColorStateList.valueOf(blue)
            thumbTintList = ColorStateList.valueOf(-1)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, user: Boolean) {
                    if (!user) return
                    prefs.edit().putInt(option.key, option.min + progress).apply()
                    title.text = "${option.title}: ${option.min + progress}${option.unit}"
                }

                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) = restart()
            })
        }, LinearLayout.LayoutParams(-1, dp(36)))
    }

    /** Строка выбора: по нажатию перебирает варианты по кругу. */
    private fun choice(title: String, key: String, options: List<Pair<String, Int>>): View {
        val prefs = PanelService.prefs(this)
        val index = prefs.getInt(key, 0).coerceIn(0, options.lastIndex)
        return row("$title: ${options[index].first}  ›", -1) {
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.first }.toTypedArray(), index) { dialog, chosen ->
                    prefs.edit().putInt(key, chosen).apply()
                    dialog.dismiss()
                    restart()
                    build()
                }
                .show()
        }
    }

    private fun build() {
        val prefs = PanelService.prefs(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        root.addView(label("Пункт управления", 30f, -1))

        val overlay = Settings.canDrawOverlays(this)
        val shade = shadeOn()
        val listener = getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, MediaListener::class.java))
        val notify = checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
        val bluetooth = checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED
        val awake = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

        root.section(
            "Разрешения",
            "Галочка — уже выдано. С Shizuku почти всё выдаётся само, а ещё он нужен для переключателей и яркости " +
                "(сначала запусти сам Shizuku). Если система пишет «Настройка ограничена», открой сведения о " +
                "приложении, меню ⋮ → «Разрешить ограниченные настройки».",
            permission("Shizuku", Shell.granted()) { connect() },
            permission("Поверх приложений", overlay) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            permission("Свайп сверху (спец. возможности)", shade) { enableShade(shade) },
            permission("Доступ к уведомлениям и музыке", listener) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            permission("Показ своего уведомления", notify) {
                requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
            },
            permission("Bluetooth-устройства", bluetooth) {
                requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), 3)
            },
            permission("Работа в фоне без ограничений", awake) { stayAwake(awake) },
            row("Сведения о приложении", blue) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            },
        )

        root.section(
            "Открытие",
            "Свайп сверху слева — уведомления, сверху справа — пункт управления. Уведомление смахивается вбок, " +
                "список закрывается свайпом вверх. В панели кнопка + включает редактирование, долгое нажатие " +
                "раскрывает плитку.",
            row("Открыть пункт управления", blue) { show(PanelService.OPEN) },
            row("Открыть уведомления", blue) { show(PanelService.NOTICES) },
            row("Добавить кнопку в шторку", blue) { addTile() },
        )
        root.section(
            "Тема", "Серая и тёмная не преломляют фон; ползунки стекла на них не действуют.",
            *Style.themes.mapIndexed { index, name ->
                val chosen = prefs.getInt("theme", Style.LIQUID) == index
                row(name + if (chosen) "  ✓" else "", if (chosen) blue else -1) {
                    prefs.edit().putInt("theme", index).apply()
                    build()
                }
            }.toTypedArray(),
        )

        root.section(
            "Готовые стили", "Набор меняет стекло и фон, остальное остаётся как есть.",
            *Style.presets.map { (name, values) ->
                row(name, blue) {
                    val edit = prefs.edit()
                    Style.glass.forEach { edit.putInt(it.key, values[it] ?: it.initial) }
                    edit.apply()
                    build()
                }
            }.toTypedArray(),
        )
        root.section("Стекло и фон", "Без преломления плитки остаются простым полупрозрачным стеклом.",
            toggle(Style.REFRACTION.title, prefs.getBoolean(Style.REFRACTION.key, true)) {
                prefs.edit().putBoolean(Style.REFRACTION.key, it).apply()
            },
            *Style.glass.map { slider(it) }.toTypedArray(),
            choice("Оттенок фона", "background", Style.backgrounds))
        root.section("Плитки", "",
            choice("Цвет включённых", "accent", Style.accents),
            *Style.shape.map { slider(it) }.toTypedArray())
        root.section("Анимация", "",
            *(Style.motion.map { slider(it) } +
                choice("Панель выезжает", "entrance", Style.entrances.map { it to 0 })).toTypedArray())
        root.section("Ещё", "", *Style.flags.map { flag ->
            toggle(flag.title, prefs.getBoolean(flag.key, flag.initial)) {
                prefs.edit().putBoolean(flag.key, it).apply()
                restart()
            }
        }.toTypedArray())
        root.section("Сброс", "",
            row("Вернуть вид по умолчанию", 0xFFFF453A.toInt()) {
                val edit = prefs.edit()
                (Style.glass + Style.shape + Style.motion).forEach { edit.remove(it.key) }
                (Style.flags + Style.REFRACTION).forEach { edit.remove(it.key) }
                listOf("theme", "accent", "background", "entrance").forEach { edit.remove(it) }
                edit.apply()
                restart()
                build()
            },
            row("Вернуть расстановку плиток", 0xFFFF453A.toInt()) {
                prefs.edit().remove("layout").apply()
                Toast.makeText(this, "Расстановка сброшена", Toast.LENGTH_SHORT).show()
            },
        )

        // после перестройки остаёмся на том же месте
        val height = scroll?.scrollY ?: 0
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            fitsSystemWindows = true
            addView(ScrollView(context).apply {
                scroll = this
                addView(root)
                post { scrollTo(0, height) }
            })
        })
        window.decorView.setBackgroundColor(0xFF000000.toInt())
    }

    private fun permission(title: String, granted: Boolean, run: () -> Unit) =
        row(if (granted) "$title  ✓" else "$title  ›", if (granted) 0xFF34C759.toInt() else blue, run)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // после двух отказов система окно не показывает — тогда ведём в сведения о приложении
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_DENIED &&
            !shouldShowRequestPermissionRationale(permissions[0])
        ) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        build()
    }

    private fun show(action: String) {
        if (Settings.canDrawOverlays(this)) PanelService.start(this, action)
        else Toast.makeText(this, "Сначала разреши показ поверх приложений", Toast.LENGTH_SHORT).show()
    }

    private fun services() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').filter { it.isNotEmpty() }

    private fun shadeOn() = services().any {
        ComponentName.unflattenFromString(it) == ComponentName(this, ShadeService::class.java)
    }

    /** С Shizuku службу включаем сами, без него — ведём в настройки. */
    private fun enableShade(on: Boolean) {
        val settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        if (on || !Shell.granted()) return startActivity(settings)
        val list = (services() + ComponentName(this, ShadeService::class.java).flattenToString()).joinToString(":")
        Shell.run(this, "settings put secure enabled_accessibility_services '$list'; " +
            "settings put secure accessibility_enabled 1") {
            window.decorView.postDelayed({ if (shadeOn()) build() else startActivity(settings) }, 700)
        }
    }

    @SuppressLint("BatteryLife")
    private fun stayAwake(on: Boolean) {
        val intent = if (on) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        runCatching { startActivity(intent) }
    }
}
