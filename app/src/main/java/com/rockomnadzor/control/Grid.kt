package com.rockomnadzor.control

/** Где лежит элемент на первой странице и сколько клеток он занимает. */
data class Place(val key: String, val col: Int, val row: Int, val w: Int = Grid.width(key), val h: Int = Grid.height(key))

/** Сетка 4×7: расстановка, перемещение, размер и добавление элементов. Без Android, чтобы проверять тестами. */
object Grid {
    const val COLS = 4
    const val ROWS = 7
    const val APP = "app@"

    val keys = listOf(
        "net", "music", "brightness", "volume", "focus", "plane", "wifi", "cell", "bluetooth", "hotspot", "vpn",
        "torch", "record", "contrast", "song", "rotation", "calc", "nfc", "mirror", "shot", "qr", "battery", "gear",
        "timer", "night", "memory", "lock",
    )

    /** Какие размеры бывают; первый — обычный. */
    fun sizes(key: String): List<Pair<Int, Int>> = when (key) {
        "net", "music" -> listOf(2 to 2, 4 to 2)
        "brightness", "volume" -> listOf(1 to 2, 1 to 3, 2 to 2, 2 to 3)
        "focus" -> listOf(2 to 1, 1 to 1, 2 to 2)
        else -> listOf(1 to 1, 2 to 1, 2 to 2)
    }

    fun width(key: String) = sizes(key)[0].first
    fun height(key: String) = sizes(key)[0].second

    fun known(key: String) = key in keys || (key.startsWith(APP) && key.length > APP.length)

    val default = listOf(
        Place("net", 0, 0), Place("music", 2, 0), Place("cell", 0, 2), Place("bluetooth", 1, 2),
        Place("brightness", 2, 2), Place("volume", 3, 2), Place("focus", 0, 3),
        Place("torch", 0, 4), Place("record", 1, 4), Place("contrast", 2, 4), Place("song", 3, 4),
        Place("rotation", 0, 5), Place("hotspot", 1, 5), Place("calc", 2, 5), Place("vpn", 3, 5),
    )

    private fun overlap(a: Place, b: Place) =
        a.col < b.col + b.w && b.col < a.col + a.w && a.row < b.row + b.h && b.row < a.row + a.h

    private fun inside(item: Place) =
        item.col >= 0 && item.row >= 0 && item.col + item.w <= COLS && item.row + item.h <= ROWS

    fun fits(places: List<Place>, item: Place) =
        inside(item) && places.none { it.key != item.key && overlap(it, item) }

    /** Первое свободное место сверху вниз или null, если не помещается. */
    fun free(places: List<Place>, key: String, w: Int = width(key), h: Int = height(key)): Place? {
        for (row in 0 until ROWS) for (col in 0 until COLS) {
            val item = Place(key, col, row, w, h)
            if (fits(places, item)) return item
        }
        return null
    }

    /**
     * Ставит [target] вместо элемента с тем же ключом. Те, кто мешает, переезжают на его старое место
     * или в ближайшее свободное. Если им некуда деться, всё остаётся как было.
     */
    private fun put(places: List<Place>, old: Place, target: Place): List<Place> {
        val displaced = places.filter { it.key != old.key && overlap(it, target) }
        val result = places.filter { it.key != old.key && it !in displaced }.toMutableList()
        result.add(target)
        for (item in displaced) {
            val back = item.copy(col = old.col, row = old.row)
            val spot = if (fits(result, back)) back else free(result, item.key, item.w, item.h) ?: return places
            result.add(spot)
        }
        return result
    }

    fun move(places: List<Place>, key: String, col: Int, row: Int): List<Place> {
        val old = places.firstOrNull { it.key == key } ?: return places
        return put(places, old, old.copy(col = col.coerceIn(0, COLS - old.w), row = row.coerceIn(0, ROWS - old.h)))
    }

    /** Меняет размер на ближайший из разрешённых к запрошенному. */
    fun resize(places: List<Place>, key: String, w: Int, h: Int): List<Place> {
        val old = places.firstOrNull { it.key == key } ?: return places
        val (nw, nh) = sizes(key).minByOrNull { Math.abs(it.first - w) + Math.abs(it.second - h) }!!
        if (nw == old.w && nh == old.h) return places
        val target = Place(key, minOf(old.col, COLS - nw), minOf(old.row, ROWS - nh), nw, nh)
        return put(places, old, target)
    }

    fun format(places: List<Place>) = places.joinToString(";") { "${it.key}:${it.col},${it.row},${it.w},${it.h}" }

    /** null — расстановку ещё не меняли. Непонятные и налезающие записи пропускаются. */
    fun parse(text: String?): List<Place> {
        if (text == null) return default
        val result = ArrayList<Place>()
        val pattern = Regex("([\\w.@]+):(\\d),(\\d)(?:,(\\d),(\\d))?")
        for (part in text.split(';')) {
            val values = pattern.matchEntire(part)?.groupValues ?: continue
            val key = values[1]
            if (!known(key) || result.any { it.key == key }) continue
            val size = (values[4].toIntOrNull() ?: width(key)) to (values[5].toIntOrNull() ?: height(key))
            val (w, h) = if (size in sizes(key)) size else sizes(key)[0]
            val item = Place(key, values[2].toInt(), values[3].toInt(), w, h)
            if (fits(result, item)) result.add(item)
        }
        return result
    }
}
