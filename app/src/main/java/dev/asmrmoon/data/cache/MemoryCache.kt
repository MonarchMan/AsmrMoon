package dev.asmrmoon.data.cache

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class Timed<T>(val value: T, val saved: Long = System.currentTimeMillis()) {
    fun fresh(ttl: Long, now: Long = System.currentTimeMillis()) = now - saved in 0 until ttl
}

/** 按最近访问顺序淘汰的有界缓存，读写和清理可跨协程并发。 */
internal class MemoryCache<K, V>(
    private val limit: Int,
    private val budget: Int = limit,
    private val weight: (V) -> Int = { 1 },
) {
    private var used = 0L
    private val data = LinkedHashMap<K, Timed<V>>(16, .75f, true)
    @Synchronized fun get(key: K) = data[key]
    @Synchronized fun put(key: K, value: Timed<V>) {
        data.remove(key)?.let { used -= weight(it.value).coerceAtLeast(1) }
        val cost = weight(value.value).coerceAtLeast(1)
        // 超大快照交给当前页面展示，避免挤掉所有可复用的小目录。
        if (cost > budget) return
        data[key] = value
        used += cost
        val entries = data.entries.iterator()
        while (data.size > limit || used > budget) {
            used -= weight(entries.next().value.value).coerceAtLeast(1)
            entries.remove()
        }
    }
    private val gates by lazy { Array(limit.coerceIn(1, 16)) { Mutex() } }
    @Volatile private var generation = 0L

    /** 同键的并发读取复用首个成功响应。失败可重试，清理前发出的响应不能回填。 */
    suspend fun load(key: K, ttl: Long, force: Boolean, fetch: suspend () -> V): V {
        val epoch = generation
        if (!force) get(key)?.takeIf { it.fresh(ttl) }?.let { return it.value }
        val gate = gates[Math.floorMod(key.hashCode(), gates.size)]
        return gate.withLock {
            if (!force) get(key)?.takeIf { it.fresh(ttl) }?.let { return@withLock it.value }
            val value = fetch()
            synchronized(this) { if (generation == epoch) put(key, Timed(value)) }
            value
        }
    }

    @Synchronized fun clear() { generation++; data.clear(); used = 0 }
}
