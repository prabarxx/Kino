package app.kino.data.local

/**
 * Caché en memoria acotada con expiración por entrada (TTL) y política LRU.
 * Protege contra enlaces HLS/MP4 expirados y evita crecimiento ilimitado de RAM.
 */
class TtlCache<K : Any, V : Any>(
    private val ttlMillis: Long,
    private val maxSize: Int,
) {
    private data class Entry<V>(
        val value: V,
        val expiresAt: Long,
    )

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean {
            return size > maxSize
        }
    }

    @Synchronized
    operator fun get(key: K): V? {
        val entry = map[key] ?: return null
        if (System.currentTimeMillis() > entry.expiresAt) {
            map.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    operator fun set(key: K, value: V) {
        map[key] = Entry(value, System.currentTimeMillis() + ttlMillis)
    }

    @Synchronized
    fun remove(key: K) {
        map.remove(key)
    }

    @Synchronized
    fun removeIf(predicate: (V) -> Boolean) {
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val current = iterator.next()
            if (System.currentTimeMillis() > current.value.expiresAt || predicate(current.value.value)) {
                iterator.remove()
            }
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}
