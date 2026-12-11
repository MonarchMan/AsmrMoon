package dev.asmrmoon.data.cache

internal data class Timed<T>(val value: T, val saved: Long = System.currentTimeMillis()) {
    fun fresh(ttl: Long, now: Long = System.currentTimeMillis()) = now - saved in 0 until ttl
}

internal class MemoryCache<K, V>(private val limit: Int) {
    private val data = LinkedHashMap<K, Timed<V>>(16, .75f, true)
    @Synchronized fun get(key: K) = data[key]
    @Synchronized fun put(key: K, value: Timed<V>) {
        data[key] = value
        if (data.size > limit) data.remove(data.keys.first())
    }
    @Synchronized fun clear() = data.clear()
}
