package com.rockomnadzor.semaxvpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import core.Core
import java.util.concurrent.Executors

/** VPN-служба: поднимает интерфейс и отдаёт его ядру. */
class Tunnel : VpnService() {
    enum class State { OFF, STARTING, ON }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stop("")
            return START_NOT_STICKY
        }
        startForeground(1, notification())
        set(State.STARTING, "")
        work.execute { start() }
        return START_STICKY
    }

    private fun start() {
        try {
            val store = Store(this)
            val server = store.servers().firstOrNull { it.id == store.selected } ?: error("Сервер не выбран")
            Core.stop()
            val builder = Builder().setSession(server.name).setMtu(1500)
                .addAddress("198.18.0.1", 30).addDnsServer("198.18.0.2").addRoute("0.0.0.0", 0)
                .addAddress("fdfe:dcba:9876::1", 126).addRoute("::", 0)
            if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
            // ядро живёт в этом процессе: исключаем себя, чтобы его соединения не зациклились
            builder.addDisallowedApplication(packageName)
            // удалённые с телефона приложения пропускаем
            store.bypass.forEach { runCatching { builder.addDisallowedApplication(it) } }
            val tun = builder.establish() ?: error("Нет разрешения на VPN")
            val fd = tun.detachFd()
            Core.start(filesDir.absolutePath, Links.config(server.proxy, fd, store.directRu, store.dns), fd.toLong())
            since = SystemClock.elapsedRealtime()
            set(State.ON, "")
        } catch (e: Throwable) {
            stop(e.message ?: e.toString())
        }
    }

    private fun stop(problem: String) {
        work.execute {
            runCatching { Core.stop() }
            main.post {
                set(State.OFF, problem)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onRevoke() = stop("")

    override fun onDestroy() {
        if (state != State.OFF) {
            work.execute { runCatching { Core.stop() } }
            set(State.OFF, "")
        }
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("vpn", "Соединение", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val off = PendingIntent.getService(this, 1, Intent(this, Tunnel::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "vpn").setSmallIcon(R.drawable.notify).setContentTitle("Semax VPN")
            .setContentText("Соединение включено").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Отключить", off).build())
            .build()
    }

    companion object {
        private const val STOP = "stop"
        private val work = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())

        @Volatile var state = State.OFF
            private set
        @Volatile var error = ""
            private set
        @Volatile var since = 0L
            private set
        var changed: (() -> Unit)? = null

        private fun set(value: State, problem: String) {
            state = value
            error = problem
            main.post { changed?.invoke() }
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, Tunnel::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, Tunnel::class.java).setAction(STOP))
        }
    }
}
