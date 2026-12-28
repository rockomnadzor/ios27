package com.rockomnadzor.volume

import android.content.Context

/** Запоминает последний сбой, чтобы было видно, сама ли программа падает или её выключает система. */
object CrashLog {
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val prefs = context.applicationContext.getSharedPreferences("crash", Context.MODE_PRIVATE)
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val time = java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.US).format(java.util.Date())
            prefs.edit().putString("last", "$time\n${error.stackTraceToString().take(3000)}").commit()
            next?.uncaughtException(thread, error)
        }
    }

    fun last(context: Context): String? = context.getSharedPreferences("crash", Context.MODE_PRIVATE).getString("last", null)
}
