package com.example.network

/**
 * Bounded, thread-safe O(1) LRU + expiration TTL cache backed by [LinkedHashMap] (`accessOrder = true`).
 *
 * Eliminates expensive O(N log N) full-map `sortedBy` eviction sweeps on DNS and DoH hot paths
 * by automatically evicting the least-recently-used entry in O(1) whenever capacity is reached.
 */
class BoundedTtlCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val expiresAtMillis: (V) -> Long
) {
    private val lock = Any()
    private val map = object : LinkedHashMap<K, V>(
        minOf(maxEntries.coerceAtLeast(16), 64),
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
            return size > maxEntries
        }
    }

    fun size(): Int = synchronized(lock) { map.size }

    fun get(key: K): V? = synchronized(lock) { map[key] }

    fun put(key: K, value: V) {
        synchronized(lock) {
            map[key] = value
        }
    }

    fun remove(key: K): V? = synchronized(lock) { map.remove(key) }

    fun removeIfSame(key: K, expected: V): Boolean = synchronized(lock) {
        val current = map[key]
        if (current === expected || current == expected) {
            map.remove(key)
            true
        } else {
            false
        }
    }

    fun clear(): Int = synchronized(lock) {
        val prev = map.size
        map.clear()
        prev
    }

    fun evictExpired(nowMillis: Long): Int = synchronized(lock) {
        if (map.isEmpty()) return 0
        var removed = 0
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (expiresAtMillis(entry.value) <= nowMillis) {
                iter.remove()
                removed++
            }
        }
        removed
    }

    /**
     * Evicts expired entries first, then trims oldest LRU entries (iteration order is LRU -> MRU)
     * in O(excess) without sorting.
     */
    fun trimTo(targetMax: Int, nowMillis: Long): Int = synchronized(lock) {
        if (map.isEmpty()) return 0
        val before = map.size
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            if (expiresAtMillis(iter.next().value) <= nowMillis) {
                iter.remove()
            }
        }
        val safeTarget = targetMax.coerceAtLeast(0)
        if (map.size > safeTarget) {
            val dropIter = map.entries.iterator()
            while (map.size > safeTarget && dropIter.hasNext()) {
                dropIter.next()
                dropIter.remove()
            }
        }
        (before - map.size).coerceAtLeast(0)
    }
}
