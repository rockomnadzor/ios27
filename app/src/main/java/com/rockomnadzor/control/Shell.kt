package com.rockomnadzor.control

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/** Команды от имени shell через пользовательский сервис Shizuku. */
object Shell {
    private var remote: IShell? = null
    private var binding = false
    private val queue = ArrayList<Pair<String, (String) -> Unit>>()
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun running() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun granted() = running() &&
        runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    private fun args(context: Context) = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShellService::class.java.name),
    ).daemon(false).processNameSuffix("shell").debuggable(true).version(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = IShell.Stub.asInterface(service)
            binding = false
            Log.i("iosctl", "shell connected")
            val waiting = queue.toList()
            queue.clear()
            waiting.forEach { send(it.first, it.second) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            binding = false
        }
    }

    /** false, если Shizuku не запущен или не дал доступ. Вызывать из главного потока. */
    fun run(context: Context, command: String, done: (String) -> Unit = {}): Boolean {
        if (!granted()) return false
        if (remote?.asBinder()?.pingBinder() == true) {
            send(command, done)
        } else {
            queue.add(command to done)
            if (!binding) {
                binding = true
                runCatching { Shizuku.bindUserService(args(context.applicationContext), connection) }
                    .onFailure { binding = false }
                main.postDelayed({ binding = false }, 5000)
            }
        }
        return true
    }

    private fun send(command: String, done: (String) -> Unit) {
        val shell = remote ?: return
        worker.execute {
            val result = runCatching { shell.exec(command) }.getOrElse { it.toString() }
            Log.i("iosctl", "$ $command -> ${result.take(200)}")
            main.post { done(result) }
        }
    }

    /** Разрешения, которые Shizuku может выдать за пользователя. */
    fun grantAll(context: Context, done: () -> Unit) {
        val id = context.packageName
        run(
            context,
            "appops set $id SYSTEM_ALERT_WINDOW allow; " +
                "cmd notification allow_listener $id/$id.MediaListener; " +
                "pm grant $id android.permission.POST_NOTIFICATIONS; " +
                "pm grant $id android.permission.BLUETOOTH_CONNECT; " +
                "cmd deviceidle whitelist +$id",
        ) { done() }
    }
}
