package com.example.myapplication3.util

/**
 * Rows waiting to be published to a table, so a burst of items becomes one list update. Keeps the
 * newest [capacity] items. Main thread only.
 */
class RowQueue<T>(private val capacity: Int) {
    private val items = kotlin.collections.ArrayDeque<T>()

    val size: Int get() = items.size

    fun add(item: T) {
        items.addLast(item)
        if (items.size > capacity) items.removeFirst()
    }

    /**
     * The queued items newest first, as an independent list, and empties the queue. (A reversed
     * *view* would be emptied by the clear: java.util.ArrayDeque.reversed() on API 35+ is one.)
     */
    fun drainNewestFirst(): List<T> {
        if (items.isEmpty()) return emptyList()
        val out = ArrayList<T>(items.size)
        for (i in items.indices.reversed()) out.add(items[i])
        items.clear()
        return out
    }

    fun clear() = items.clear()
}
