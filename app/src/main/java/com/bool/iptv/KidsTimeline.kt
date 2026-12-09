package com.bool.iptv

/** Server-authoritative schedule in UTC seconds. All offsets are content time, not advertising time. */
internal data class KidsItem(val v: String, val d: Int, val b: String = "", val compilation: Boolean = false)
internal class KidsCycle(val index: Long, val start: Long, val items: List<KidsItem>) {
    private val prefix = LongArray(items.size + 1).also { a -> items.forEachIndexed { i, v -> a[i+1] = a[i] + v.d } }
    val end get() = start + prefix.last()
    fun startOf(i: Int) = start + prefix[i]
    fun at(t: Long): Int {
        if (t < start || t >= end) return -1
        val target = t - start
        var lo = 0; var hi = items.size
        while (lo + 1 < hi) { val mid = (lo + hi) ushr 1; if (prefix[mid] <= target) lo = mid else hi = mid }
        return lo
    }
}
internal data class KidsSlot(val cycle: KidsCycle, val index: Int, val offset: Int) {
    val item get() = cycle.items[index]
    val start get() = cycle.startOf(index)
    val end get() = start + item.d
}
internal class KidsTimeline(cycles: List<KidsCycle>) {
    val cycles = cycles.sortedBy { it.start }
    fun at(t: Long): KidsSlot? {
        val c = cycles.binarySearchBy(t) { it.start }.let { i -> if (i >= 0) i else -i-2 }.let { cycles.getOrNull(it) } ?: return null
        val i = c.at(t); if (i < 0) return null
        return KidsSlot(c, i, (t-c.startOf(i)).toInt())
    }
    fun after(slot: KidsSlot): KidsSlot? {
        val i = slot.index + 1
        if (i < slot.cycle.items.size) return KidsSlot(slot.cycle, i, 0)
        val c = cycles.firstOrNull { it.start == slot.cycle.end } ?: return null
        return KidsSlot(c, 0, 0)
    }
}
