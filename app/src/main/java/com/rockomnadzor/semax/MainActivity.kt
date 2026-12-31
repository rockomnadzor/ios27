package com.rockomnadzor.semax

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

/** Только подсказка по установке: все настройки живут внутри MAX. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val text = TextView(this).apply {
            textSize = 16f
            setPadding(pad, pad * 2, pad, pad)
            text = "Semax — модуль для MAX.\n\n" +
                "Сам по себе он ничего не делает: его нужно встроить в MAX через LSPatch / NPatch " +
                "или включить в LSPosed (если есть root) для приложения MAX.\n\n" +
                "После этого настройки появятся в MAX: Настройки → кнопка «Semax»."
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(text)
        })
    }
}
