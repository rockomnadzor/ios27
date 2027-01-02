package com.rockomnadzor.semaxvpn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("vpn", Context.MODE_PRIVATE)

    fun servers(): MutableList<Server> {
        val list = JSONArray(prefs.getString("servers", "[]"))
        return MutableList(list.length()) {
            val item = list.getJSONObject(it)
            Server(item.getString("id"), item.getString("name"), item.getJSONObject("proxy"), item.optString("source"))
        }
    }

    fun save(servers: List<Server>) {
        val list = JSONArray()
        servers.forEach {
            list.put(JSONObject().put("id", it.id).put("name", it.name).put("proxy", it.proxy).put("source", it.source))
        }
        prefs.edit().putString("servers", list.toString()).apply()
    }

    /** Добавляет разобранное; серверы той же подписки [source] заменяются. */
    fun add(found: List<Links.Parsed>, source: String = "") {
        val list = servers()
        val old = list.filter { source.isNotEmpty() && it.source == source }
        list.removeAll(old.toSet())
        for (item in found) {
            // тот же сервер после обновления сохраняет id, чтобы выбор не слетал
            val id = old.firstOrNull { it.proxy.toString() == item.proxy.toString() }?.id
                ?: UUID.randomUUID().toString()
            list.add(Server(id, item.name, item.proxy, source))
        }
        save(list)
        if (list.none { it.id == selected }) selected = list.firstOrNull()?.id ?: ""
    }

    var selected: String
        get() = prefs.getString("selected", "")!!
        set(value) = prefs.edit().putString("selected", value).apply()
    var directRu: Boolean
        get() = prefs.getBoolean("direct_ru", false)
        set(value) = prefs.edit().putBoolean("direct_ru", value).apply()
    var subscriptions: Set<String>
        get() = prefs.getStringSet("subscriptions", emptySet())!!
        set(value) = prefs.edit().putStringSet("subscriptions", value).apply()
}
