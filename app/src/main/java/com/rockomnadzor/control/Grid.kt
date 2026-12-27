package com.rockomnadzor.control

/** Где лежит элемент на первой странице. */
data class Place(val key: String, val col: Int, val row: Int)

/** Сетка 4×7: расстановка, перемещение и добавление элементов. Без Android, чтобы проверять тестами. */
object Grid {
    const val COLS = 4
    const val ROWS = 7

    private val big = mapOf(
        "net" to (2 to 2), "music" to (2 to 2), "focus" to (2 to 1), "brightness" to (1 to 2), "volume" to (1 to 2),
    )
    val keys = listOf(
        "net", "music", "brightness", "volume", "focus", "plane", "wifi", "cell", "bluetooth", "hotspot", "vpn",
        "torch", "record", "contrast", "song", "rotation", "calc", "nfc", "mirror", "shot", "qr", "battery", "gear",
    )

    fun width(key: String) = big[key]?.first ?: 1
    fun height(key: String) = big[key]?.second ?: 1

    val default = listOf(
        Place("net", 0, 0), Place("music", 2, 0), Place("cell", 0, 2), Place("bluetooth", 1, 2),
        Place("brightness", 2, 2), Place("volume", 3, 2), Place("focus", 0, 3),
        Place("torch", 0, 4), Place("record", 1, 4), Place("contrast", 2, 4), Place("song", 3, 4),
        Place("rotation", 0, 5), Place("hotspot", 1, 5), Place("calc", 2, 5), Place("vpn", 3, 5),
    )

    private fun overlap(a: Place, b: Place) =
        a.col < b.col + width(b.key) && b.col < a.col + width(a.key) &&
            a.row < b.row + height(b.key) && b.row < a.row + height(a.key)

    fun fits(places: List<Place>, item: Place) =
        item.col >= 0 && item.row >= 0 && item.col + width(item.key) <= COLS && item.row + height(item.key) <= ROWS &&
            places.none { it.key != item.key && overlap(it, item) }

    /** Первое свободное место сверху вниз или null, если не помещается. */
    fun free(places: List<Place>, key: String): Place? {
        for (row in 0 until ROWS) for (col in 0 until COLS) {
            val item = Place(key, col, row)
            if (fits(places, item)) return item
        }
        return null
    }

    /**
     * Переносит элемент в клетку. Те, кто там лежал, переезжают на его старое место или в ближайшее свободное.
     * Если им некуда деться, всё остаётся как было.
     */
    fun move(places: List<Place>, key: String, col: Int, row: Int): List<Place> {
        val old = places.firstOrNull { it.key == key } ?: return places
        val target = Place(key, col.coerceIn(0, COLS - width(key)), row.coerceIn(0, ROWS - height(key)))
        val displaced = places.filter { it.key != key && overlap(it, target) }
        val result = places.filter { it.key != key && it !in displaced }.toMutableList()
        result.add(target)
        for (item in displaced) {
            val back = Place(item.key, old.col, old.row)
            val spot = if (fits(result, back)) back else free(result, item.key) ?: return places
            result.add(spot)
        }
        return result
    }

    fun format(places: List<Place>) = places.joinToString(";") { "${it.key}:${it.col},${it.row}" }

    /** null — расстановку ещё не меняли. Непонятные и налезающие записи пропускаются. */
    fun parse(text: String?): List<Place> {
        if (text == null) return default
        val result = ArrayList<Place>()
        for (part in text.split(';')) {
            val match = Regex("(\\w+):(\\d),(\\d)").matchEntire(part) ?: continue
            val (key, col, row) = match.destructured
            val item = Place(key, col.toInt(), row.toInt())
            if (key in keys && result.none { it.key == key } && fits(result, item)) result.add(item)
        }
        return result
    }
}
