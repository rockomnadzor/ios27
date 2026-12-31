package com.rockomnadzor.semax

import android.content.Context
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Method

/**
 * Нечиталка. MAX ставит отметку о прочтении отдельной отложенной задачей и перед отправкой
 * спрашивает у неё, что делать: READY, SKIP или REMOVE. Отвечаем REMOVE — отметка не уходит.
 *
 * Имена классов в MAX меняются с каждой версией, поэтому ищем их по строкам внутри кода.
 */
object Ghost {
    /** Что показать в настройках. */
    var status = "ещё не запускалась"
        private set

    fun install(context: Context, apk: String, loader: ClassLoader) {
        status = runCatching {
            val (method, remove) = cached(context, loader) ?: search(context, apk, loader)
            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!Prefs.ghost) return
                    Prefs.blocked += 1
                    param.result = remove
                }
            })
            "работает"
        }.getOrElse {
            XposedBridge.log("Semax: нечиталка: $it")
            "не нашла нужное место в этой версии MAX"
        }
    }

    private fun version(context: Context) =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    private fun removeValue(name: String, loader: ClassLoader): Any? {
        val type = loader.loadClass(name)
        val values = type.enumConstants?.map { it as Enum<*> } ?: return null
        if (values.map { it.name } != listOf("READY", "SKIP", "REMOVE")) return null
        return values[2]
    }

    private fun cached(context: Context, loader: ClassLoader): Pair<Method, Any>? = runCatching {
        val saved = Prefs.store.getString("hook", null)?.split('|') ?: return null
        if (saved[0] != version(context).toString()) return null
        val method = loader.loadClass(saved[1]).declaredMethods.single { it.name == saved[2] && it.parameterTypes.size == 1 }
        method to removeValue(saved[3], loader)!!
    }.getOrNull()

    private fun search(context: Context, apk: String, loader: ClassLoader): Pair<Method, Any> {
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk).use { bridge ->
            val tasks = bridge.findClass(FindClass.create().matcher(
                ClassMatcher.create().usingStrings("SET_AS_UNREAD", "READ_MESSAGE", "messageId")))
            val method = tasks.flatMap { task ->
                bridge.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(task.name)
                    .usingStrings("beforeExecute: no chat by chatServerId=%d in cache")))
            }.single().getMethodInstance(loader)
            val states = bridge.findClass(FindClass.create().matcher(
                ClassMatcher.create().usingStrings("READY", "SKIP", "REMOVE")))
            val (name, remove) = states.firstNotNullOf { found ->
                runCatching { removeValue(found.name, loader)?.let { found.name to it } }.getOrNull()
            }
            Prefs.store.edit()
                .putString("hook", "${version(context)}|${method.declaringClass.name}|${method.name}|$name")
                .apply()
            return method to remove
        }
    }
}
