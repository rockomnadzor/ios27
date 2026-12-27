package com.rockomnadzor.control

import android.app.Activity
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
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

/** Настройка: Shizuku, разрешения и ручка у края. */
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

    private fun build() {
        val prefs = PanelService.prefs(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        root.addView(label("Пункт управления", 30f, -1))

        val state = when {
            Shell.granted() -> "Shizuku подключён ✓"
            Shell.running() -> "Дать доступ через Shizuku"
            else -> "Открыть Shizuku"
        }
        root.section(
            "Shizuku",
            "Нужен, чтобы переключать Wi-Fi, Bluetooth, данные, авиарежим и яркость прямо из панели. " +
                "Сначала запусти сам Shizuku (по беспроводной отладке или root), потом вернись сюда.",
            row(state, if (Shell.granted()) 0xFF34C759.toInt() else blue) { connect() },
        )

        val overlay = Settings.canDrawOverlays(this)
        root.section(
            "Панель", "",
            row(if (overlay) "Поверх приложений разрешено ✓" else "Разрешить показ поверх приложений",
                if (overlay) 0xFF34C759.toInt() else blue) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            row("Открыть пункт управления", blue) {
                if (Settings.canDrawOverlays(this)) PanelService.start(this, PanelService.OPEN)
                else Toast.makeText(this, "Сначала разреши показ поверх приложений", Toast.LENGTH_SHORT).show()
            },
            row("Добавить кнопку в шторку", blue) { addTile() },
            row("Показывать, что играет (доступ)", blue) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
        )

        root.section(
            "Как открывать",
            "Нажми на полоску у края или потяни её к центру экрана. Чтобы передвинуть полоску вдоль края, задержи на ней палец и тяни. " +
                "Ещё надёжнее кнопка в системной шторке. " +
                "Кнопка + или долгое нажатие по пустому месту включает редактирование: элементы можно двигать, убирать и добавлять. " +
                "Долгое нажатие на плитку открывает её настройки. Значки справа или свайп листают страницы, свайп вверх от нижнего края или нажатие мимо закрывают панель.",
            toggle("Ручка у края", prefs.getBoolean("handle", true)) {
                prefs.edit().putBoolean("handle", it).apply()
                if (Settings.canDrawOverlays(this)) PanelService.start(this)
            },
            *listOf("слева", "справа", "сверху", "снизу").mapIndexed { side, name ->
                val chosen = PanelService.side(this) == side
                row("Полоска $name" + if (chosen) "  ✓" else "", if (chosen) blue else -1) {
                    prefs.edit().putInt("side", side).apply()
                    if (Settings.canDrawOverlays(this)) PanelService.start(this)
                    build()
                }
            }.toTypedArray(),
        )

        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            fitsSystemWindows = true
            addView(ScrollView(context).apply { addView(root) })
        })
        window.decorView.setBackgroundColor(0xFF000000.toInt())
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED &&
            !Shell.granted() && !asked
        ) {
            asked = true
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
        }
    }

    private var asked = false
}
