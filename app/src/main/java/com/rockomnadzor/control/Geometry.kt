package com.rockomnadzor.control

/** Разбор ответов системы. Без Android, чтобы проверять тестами. */
object Geometry {
    class Network(val name: String, val level: Int, val locked: Boolean)

    /** Разбирает `cmd wifi list-scan-results`; повторы и безымянные сети убраны, сильные впереди. */
    fun networks(output: String): List<Network> {
        val line = Regex("^\\s*[0-9a-fA-F:]{17}\\s+\\d+\\s+(-?\\d+)\\S*\\s+>?[\\d.]+\\s+(.*?)\\s+(\\[.*)$")
        return output.lineSequence().mapNotNull { text ->
            val (rssi, name, flags) = line.find(text)?.destructured ?: return@mapNotNull null
            if (name.isBlank()) return@mapNotNull null
            Network(name, rssi.toInt(), flags.contains("WPA") || flags.contains("WEP") || flags.contains("SAE"))
        }.sortedByDescending { it.level }.distinctBy { it.name }.toList()
    }
}
