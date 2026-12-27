package com.rockomnadzor.control

/** Расчёты для полоски и разбор ответов системы. Без Android, чтобы проверять тестами. */
object Geometry {
    const val LEFT = 0
    const val RIGHT = 1
    const val TOP = 2
    const val BOTTOM = 3

    /** К какому краю экрана точка ближе. */
    fun edge(x: Float, y: Float, width: Float, height: Float): Int {
        val distances = floatArrayOf(x, width - x, y, height - y)
        var best = 0
        for (i in 1..3) if (distances[i] < distances[best]) best = i
        return best
    }

    /** Отступ окна длиной [length] вдоль края так, чтобы его центр был на доле [position]. */
    fun offset(position: Float, screen: Int, length: Int) =
        (position * screen - length / 2f).toInt().coerceIn(0, maxOf(0, screen - length))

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
