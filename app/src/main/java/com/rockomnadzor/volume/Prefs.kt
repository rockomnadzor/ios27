package com.rockomnadzor.volume

import android.content.Context

class Prefs(context: Context) {
    val store = context.getSharedPreferences("island", Context.MODE_PRIVATE)

    fun flag(key: String) = store.getBoolean(key, true)
    fun number(key: String, fallback: Int) = store.getInt(key, fallback)

    fun set(key: String, value: Boolean) = store.edit().putBoolean(key, value).apply()
    fun set(key: String, value: Int) = store.edit().putInt(key, value).apply()

    // ключи удаляются по одному: так остров узнаёт о сбросе на любой версии Android
    fun reset() = store.edit().apply { store.all.keys.forEach { remove(it) } }.apply()
}
