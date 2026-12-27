package com.rockomnadzor.volume

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** Ловит кнопки громкости и показывает свой ползунок вместо системной панели. */
class VolumeService : AccessibilityService() {
    private val ui = Handler(Looper.getMainLooper())
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val prefs by lazy { Prefs(this) }
    private var view: VolumeView? = null
    private val busyCameras = HashSet<String>()
    private val taken = HashSet<Int>()

    private val cameras = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) { busyCameras.remove(cameraId) }
        override fun onCameraUnavailable(cameraId: String) { busyCameras.add(cameraId) }
    }

    private var direction = AudioManager.ADJUST_RAISE
    private val repeat = object : Runnable {
        override fun run() {
            step()
            ui.postDelayed(this, 90)
        }
    }

    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            view?.sync()
        }
    }

    override fun onServiceConnected() {
        instance = this
        getSystemService(CameraManager::class.java).registerAvailabilityCallback(cameras, ui)
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changes, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(changes, filter)
    }

    /** Когда кнопки лучше отдать системе: спящий экран, камера, входящий вызов, будильник. */
    private fun leaveToSystem(): Boolean {
        if (!getSystemService(PowerManager::class.java).isInteractive) return true
        if (prefs.flag("camera") && busyCameras.isNotEmpty()) return true
        if (audio.mode == AudioManager.MODE_RINGTONE) return true
        return audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }
    }

    fun stream() = when (audio.mode) {
        AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> AudioManager.STREAM_VOICE_CALL
        else -> AudioManager.STREAM_MUSIC
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_UP) {
            ui.removeCallbacks(repeat)
            // отпускание забираем только вместе с нажатием, которое забрали сами
            return taken.remove(code)
        }
        if (code !in taken && leaveToSystem()) return false
        taken.add(code)
        if (event.repeatCount == 0) {
            direction = if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            ui.removeCallbacks(repeat)
            step()
            ui.postDelayed(repeat, 400)
        }
        return true
    }

    private fun step() {
        runCatching { audio.adjustStreamVolume(stream(), direction, 0) }
        show()
    }

    fun show() {
        view?.let {
            it.wake()
            return
        }
        val params = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val panel = VolumeView(this, prefs, audio, params) { hide() }
        panel.compact()
        windows.addView(panel, params)
        view = panel
        panel.wake()
    }

    fun update() {
        view?.let { if (it.parent != null) windows.updateViewLayout(it, it.params) }
    }

    private fun hide() {
        view?.let { windows.removeView(it) }
        view = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // после поворота проще убрать ползунок: при следующем нажатии он встанет по новым размерам
        hide()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        ui.removeCallbacksAndMessages(null)
        hide()
        runCatching { unregisterReceiver(changes) }
        getSystemService(CameraManager::class.java).unregisterAvailabilityCallback(cameras)
        return super.onUnbind(intent)
    }

    companion object {
        /** Нужен экрану настроек для кнопки проверки. */
        var instance: VolumeService? = null
    }
}
