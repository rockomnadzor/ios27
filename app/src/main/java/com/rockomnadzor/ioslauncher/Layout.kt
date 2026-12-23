package com.rockomnadzor.ioslauncher

/** Значок на экране: приложение или папка. Приложение задаётся строкой "пакет/активность". */
sealed class Item {
    abstract val key: String

    data class App(val id: String) : Item() {
        override val key get() = id
    }

    class Folder(val number: Int, var name: String, val apps: MutableList<String>) : Item() {
        override val key get() = "folder:$number"
    }
}

/** Расположение значков: страницы и док. Чистая логика без Android. */
class Layout(
    val pages: MutableList<MutableList<Item>> = mutableListOf(mutableListOf()),
    val dock: MutableList<Item> = mutableListOf(),
) {
    private fun lists() = pages + listOf(dock)

    fun allIds(): List<String> = lists().flatten().flatMap {
        when (it) {
            is Item.App -> listOf(it.id)
            is Item.Folder -> it.apps
        }
    }

    /** Убирает удалённые приложения и добавляет новые в конец. */
    fun sync(installed: List<String>, capacity: (Int) -> Int) {
        val present = installed.toSet()
        for (list in lists()) {
            list.removeAll { it is Item.App && it.id !in present }
            list.filterIsInstance<Item.Folder>().forEach { f -> f.apps.retainAll(present) }
            list.removeAll { it is Item.Folder && it.apps.isEmpty() }
        }
        val known = allIds().toSet()
        for (id in installed) if (id !in known) {
            var page = pages.lastIndex
            if (pages[page].size >= capacity(page)) {
                pages.add(mutableListOf())
                page++
            }
            pages[page].add(Item.App(id))
        }
        normalize(capacity)
    }

    /** Переносит лишнее на следующие страницы и убирает пустые. */
    fun normalize(capacity: (Int) -> Int) {
        var i = 0
        while (i < pages.size) {
            while (pages[i].size > capacity(i)) {
                if (i == pages.lastIndex) pages.add(mutableListOf())
                pages[i + 1].add(0, pages[i].removeAt(pages[i].lastIndex))
            }
            i++
        }
        pages.removeAll { it.isEmpty() }
        if (pages.isEmpty()) pages.add(mutableListOf())
    }

    fun remove(item: Item) {
        lists().forEach { it.remove(item) }
    }

    /** Кладёт приложение на другой значок: получается папка или пополняется существующая. */
    fun merge(dragged: Item.App, target: Item): Item.Folder? {
        if (dragged == target) return null
        val list = lists().firstOrNull { target in it } ?: return null
        remove(dragged)
        if (target is Item.Folder) {
            target.apps.add(dragged.id)
            return target
        }
        val number = (lists().flatten().filterIsInstance<Item.Folder>().maxOfOrNull { it.number } ?: 0) + 1
        val folder = Item.Folder(number, "Папка", mutableListOf((target as Item.App).id, dragged.id))
        list[list.indexOf(target)] = folder
        return folder
    }

    /** Достаёт приложение из папки на ту же страницу; папка из одного приложения распадается. */
    fun takeOut(folder: Item.Folder, id: String, capacity: (Int) -> Int) {
        val list = lists().firstOrNull { folder in it } ?: return
        if (!folder.apps.remove(id)) return
        if (folder.apps.size == 1) list[list.indexOf(folder)] = Item.App(folder.apps[0])
        else if (folder.apps.isEmpty()) list.remove(folder)
        if (list === dock) pages.last().add(Item.App(id)) else list.add(Item.App(id))
        normalize(capacity)
    }

    /** Одна строка на значок: страница (или D), тип и данные через табуляцию. */
    fun serialize(): String {
        val out = StringBuilder()
        fun write(place: String, item: Item) {
            out.append(place).append('\t')
            when (item) {
                is Item.App -> out.append("A\t").append(item.id)
                is Item.Folder -> out.append("F\t").append(item.number).append('\t')
                    .append(item.name.replace('\t', ' ').replace('\n', ' ')).append('\t')
                    .append(item.apps.joinToString(","))
            }
            out.append('\n')
        }
        pages.forEachIndexed { i, page -> page.forEach { write(i.toString(), it) } }
        dock.forEach { write("D", it) }
        return out.toString()
    }

    companion object {
        fun parse(text: String): Layout {
            val layout = Layout()
            for (line in text.lineSequence()) {
                val p = line.split('\t')
                if (p.size < 3) continue
                val item = if (p[1] == "A") Item.App(p[2]) else {
                    Item.Folder(p[2].toInt(), p[3], p[4].split(',').filter { it.isNotEmpty() }.toMutableList())
                }
                if (p[0] == "D") layout.dock.add(item) else {
                    val page = p[0].toInt()
                    while (layout.pages.size <= page) layout.pages.add(mutableListOf())
                    layout.pages[page].add(item)
                }
            }
            return layout
        }
    }
}
