package com.rockomnadzor.semax

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Экран настроек Semax поверх MAX. Всё собрано в коде: ресурсов модуля внутри MAX нет. */
class SettingsDialog(context: Context) : Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar) {
    private val d = context.resources.displayMetrics.density
    private val gray = 0xFF8E8E93.toInt()
    private val accent = 0xFF7C6CFF.toInt()

    private fun dp(v: Int) = (v * d).toInt()

    private fun label(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun LinearLayout.section(title: String, note: String, vararg rows: View) {
        addView(label(title.uppercase(), 13f, gray).apply { setPadding(dp(16), dp(22), 0, dp(8)) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1C1C1E.toInt()); cornerRadius = 16 * d }
            rows.forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) }
        })
        if (note.isNotEmpty()) addView(label(note, 13f, gray).apply { setPadding(dp(16), dp(8), dp(16), 0) })
    }

    private fun toggle(title: String, value: Boolean, set: (Boolean) -> Unit) = Switch(context).apply {
        text = title
        textSize = 17f
        setTextColor(-1)
        isChecked = value
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setOnCheckedChangeListener { _, checked -> set(checked) }
    }

    private fun slider(option: Prefs.Option) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(6))
        val value = Prefs.number(option)
        val title = label("${option.title}: $value${option.unit}", 16f, -1)
        addView(title)
        addView(SeekBar(context).apply {
            max = option.max - option.min
            progress = value - option.min
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(-1)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, user: Boolean) {
                    if (!user) return
                    Prefs.store.edit().putInt(option.key, option.min + progress).apply()
                    title.text = "${option.title}: ${option.min + progress}${option.unit}"
                }

                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(-1, dp(36)))
    }

    private fun row(title: String, color: Int, run: () -> Unit) = label(title, 17f, color).apply {
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setOnClickListener { run() }
    }

    private fun build() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        root.addView(row("‹  Назад", accent) { dismiss() })
        root.addView(label("Semax", 32f, -1).apply { setPadding(dp(16), 0, 0, 0) })
        root.section(
            "Приватность",
            "Собеседник не увидит, что ты прочитал сообщение. Состояние: ${Ghost.status}. " +
                "Отметок не отправлено: ${Prefs.blocked}. Если ответить в чат, собеседник и так поймёт.",
            toggle("Нечиталка", Prefs.ghost) { Prefs.ghost = it },
        )
        root.section(
            "Нижняя панель", "Размытие работает с Android 12, преломление — с Android 13.",
            toggle("Жидкое стекло", Prefs.glass) { Prefs.glass = it },
            *Prefs.options.map { slider(it) }.toTypedArray(),
            row("Цвет оттенка: ${Prefs.tints[Prefs.tint].first}  ›", -1) {
                AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setSingleChoiceItems(Prefs.tints.map { it.first }.toTypedArray(), Prefs.tint) { dialog, i ->
                        Prefs.tint = i
                        dialog.dismiss()
                        build()
                    }
                    .show()
            },
            row("Вернуть вид по умолчанию", 0xFFFF453A.toInt()) {
                val edit = Prefs.store.edit()
                Prefs.options.forEach { edit.remove(it.key) }
                edit.remove("color").remove("glass").apply()
                build()
            },
        )
        setContentView(ScrollView(context).apply {
            setBackgroundColor(0xFF000000.toInt())
            fitsSystemWindows = true
            addView(root)
        })
    }

    override fun show() {
        build()
        super.show()
    }
}
