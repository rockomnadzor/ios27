package com.rockomnadzor.volume

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val prefs by lazy { Prefs(this) }
    private val font by lazy { Typeface.createFromAsset(assets, "fonts/inter.ttf") }
    private lateinit var root: LinearLayout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        CrashLog.install(this)
        build()
    }

    private fun granted(setting: String, service: Class<*>): Boolean {
        val list = Settings.Secure.getString(contentResolver, setting).orEmpty()
        return list.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(this, service) }
    }

    private fun build() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        root.addView(text("Громкость", 30f, -1, 700).apply { setPadding(dp(4), dp(8), 0, 0) })

        val access = granted(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, VolumeService::class.java)
        section("Разрешения")
        card(row("Заменить системную громкость", if (access) "Включено" else "Нажми и включи «Громкость iOS»", access) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        if (!access) {
            card(row("Пишет «Настройка ограничена»?",
                "Открой сведения о приложении, меню ⋮ → «Разрешить ограниченные настройки»", null) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            })
        }

        val power = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        card(row("Не давать системе выключать службу",
            if (power) "Экономия заряда для приложения отключена" else "Нажми и разреши работу в фоне", power) {
            if (!power) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        })
        CrashLog.last(this)?.let { crash ->
            card(row("Был сбой, нажми чтобы скопировать", crash.lineSequence().take(2).joinToString(" "), null) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("crash", crash))
                Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
            })
        }

        section("Ползунок")
        card(
            toggle("left", "Слева, как на айфоне", true),
            toggle("glass", "Настоящее стекло", true),
            toggle("refraction", "Преломление стекла", true),
            toggle("camera", "Не трогать кнопки, когда открыта камера", true),
            slider("y", "Положение сверху вниз", 0, 60, 18),
            slider("length", "Длина", 120, 280, 150),
        )
        card(
            row("Показать ползунок", "Нужно включённое разрешение", null) { VolumeService.instance?.show() },
        )

        section("Сброс")
        card(row("Вернуть настройки по умолчанию", "Сторона, стекло, положение, длина и камера", null) { askReset() })
        root.addView(text("Потяни ползунок, чтобы изменить громкость. Долгое нажатие открывает медиа, звонок и будильник. " +
            "Для стекла делается снимок экрана под ползунком, он никуда не сохраняется и не отправляется.",
            13f, GRAY, 500).apply { setPadding(dp(16), dp(16), dp(16), 0) })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            fitsSystemWindows = true
            addView(root)
        })
    }

    private fun askReset() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Сбросить настройки?")
            .setMessage("Переключатели и ползунки вернутся к значениям по умолчанию. Разрешение останется.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сбросить") { _, _ ->
                prefs.reset()
                build()
            }
            .show()
    }

    private fun text(s: String, size: Float, color: Int, weight: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = font
        fontVariationSettings = "'wght' $weight"
    }

    private fun section(title: String) {
        root.addView(text(title.uppercase(), 13f, GRAY, 500).apply { setPadding(dp(16), dp(20), 0, dp(8)) })
    }

    private fun card(vararg rows: View) {
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1C1C1E.toInt()); cornerRadius = dp(18).toFloat() }
            rows.forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun row(title: String, detail: String, done: Boolean?, click: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(text(title, 17f, -1, 500))
        val color = when (done) { true -> 0xFF30D158.toInt(); false -> 0xFF0A84FF.toInt(); null -> GRAY }
        addView(text(detail, 13f, color, 500))
        setOnClickListener { click() }
    }

    private fun toggle(key: String, title: String, fallback: Boolean) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(2), 0, dp(2))
        addView(text(title, 17f, -1, 500), LinearLayout.LayoutParams(0, -2, 1f))
        addView(GlassSwitch(context, prefs.store.getBoolean(key, fallback), true) { prefs.set(key, it) })
    }

    private fun slider(key: String, title: String, from: Int, to: Int, fallback: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(10))
        addView(text(title, 15f, -1, 500))
        addView(SeekBar(context).apply {
            max = to - from
            progress = prefs.number(key, fallback) - from
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                    if (user) prefs.set(key, value + from)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private companion object {
        const val GRAY = 0xFF8E8E93.toInt()
    }
}
