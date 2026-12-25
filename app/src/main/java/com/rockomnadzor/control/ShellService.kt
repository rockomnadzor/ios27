package com.rockomnadzor.control

import kotlin.system.exitProcess

/** Выполняется в процессе Shizuku с правами shell. */
class ShellService : IShell.Stub() {
    override fun exec(command: String): String = runCatching {
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        output.trim()
    }.getOrElse { it.toString() }

    override fun destroy() = exitProcess(0)
}
