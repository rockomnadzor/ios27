package com.rockomnadzor.semax

import android.app.Application
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/** Точка входа: LSPosed или LSPatch загружают этот класс внутри процесса MAX. */
class Hook : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "ru.oneme.app") return
        XposedHelpers.findAndHookMethod(Application::class.java, "attach", Context::class.java,
            object : XC_MethodHook() {
                private var done = false
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (done) return
                    done = true
                    val context = param.args[0] as Context
                    val loader = context.classLoader
                    Prefs.init(context)
                    Ghost.install(context, lpparam.appInfo.sourceDir, loader)
                    attempt("панель") { bottomBar(loader) }
                    attempt("настройки") { settingsButton(loader) }
                }
            })
    }

    private fun attempt(what: String, run: () -> Unit) {
        runCatching(run).onFailure { XposedBridge.log("Semax: $what: $it") }
    }

    private fun bottomBar(loader: ClassLoader) {
        XposedHelpers.findAndHookMethod("one.me.main.MainScreen", loader, "onCreateView",
            ViewGroup::class.java, Bundle::class.java, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = attempt("панель") {
                    val root = param.result as ViewGroup
                    val context = root.context
                    val id = context.resources.getIdentifier("oneme_main_bottom_bar", "id", "ru.oneme.app")
                    val bar = root.findViewById<View>(id) ?: error("нет нижней панели")
                    val parent = bar.parent as ViewGroup
                    parent.addView(GlassBar(bar), parent.indexOfChild(bar), FrameLayout.LayoutParams(-1, -1))
                }
            })
    }

    /** Плавающая кнопка «Semax» на экране настроек MAX. */
    private fun settingsButton(loader: ClassLoader) {
        XposedHelpers.findAndHookMethod("one.me.settings.SettingsListScreen", loader, "onViewCreated",
            View::class.java, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) = attempt("кнопка") {
                    val root = param.args[0] as ViewGroup
                    val context = root.context
                    val d = context.resources.displayMetrics.density
                    fun dp(v: Int) = (v * d).toInt()
                    val button = TextView(context).apply {
                        text = "Настройки Semax"
                        textSize = 15f
                        setTextColor(-1)
                        setPadding(dp(20), dp(12), dp(20), dp(12))
                        background = GradientDrawable().apply { setColor(0xF07C6CFF.toInt()); cornerRadius = 24 * d }
                        elevation = 10 * d
                        setOnClickListener { view -> attempt("экран") { SettingsDialog(view.context).show() } }
                    }
                    val layer = FrameLayout(context)
                    layer.elevation = 10 * d
                    layer.addView(button, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                        setMargins(0, 0, dp(16), dp(124))
                    })
                    root.addView(layer, ViewGroup.LayoutParams(-1, -1))
                }
            })
    }
}
