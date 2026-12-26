package com.rockomnadzor.island

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** Окно острова. Только наложение службы спец. возможностей ложится поверх строки состояния. */
class IslandService : AccessibilityService() {
    private lateinit var windows: WindowManager
    private var view: IslandView? = null
    private val prefs by lazy { Prefs(this) }
    private var torchReady = false

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            torchReady = true
            if (Hub.torch == enabled) return
            Hub.torch = enabled
            Hub.update()
        }
    }

    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> if (prefs.flag("charge")) {
                    val level = getSystemService(BatteryManager::class.java)
                        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    Hub.alert?.invoke(Hub.Alert(Hub.Kind.CHARGE, "Зарядка", value = level))
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> if (!isInitialStickyBroadcast && prefs.flag("ringer")) {
                    val mode = getSystemService(AudioManager::class.java).ringerMode
                    val name = when (mode) {
                        AudioManager.RINGER_MODE_SILENT -> "Без звука"
                        AudioManager.RINGER_MODE_VIBRATE -> "Вибро"
                        else -> "Звонок"
                    }
                    Hub.alert?.invoke(Hub.Alert(Hub.Kind.RINGER, name, value = mode))
                }
            }
        }
    }

    private val settings = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> view?.refresh() }

    override fun onServiceConnected() {
        windows = getSystemService(WindowManager::class.java)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(events, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(events, filter)
        getSystemService(CameraManager::class.java).registerTorchCallback(torch, Handler(Looper.getMainLooper()))
        prefs.store.registerOnSharedPreferenceChangeListener(settings)
        show()
    }

    private fun show() {
        if (view != null) return
        val params = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        params.gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) params.fitInsetsTypes = 0
        val island = IslandView(this, prefs, windows, params)
        windows.addView(island, params)
        view = island
        Hub.changed = { island.refresh() }
        Hub.alert = { island.alert(it) }
        island.refresh()
    }

    private fun hide() {
        Hub.changed = null
        Hub.alert = null
        view?.let { windows.removeView(it) }
        view = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // размеры экрана поменялись: пересчитываем место камеры
        view?.rotated(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        hide()
        runCatching { unregisterReceiver(events) }
        getSystemService(CameraManager::class.java).unregisterTorchCallback(torch)
        prefs.store.unregisterOnSharedPreferenceChangeListener(settings)
        return super.onUnbind(intent)
    }
}
