package com.opennote.app

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

/** Identity-based metadata cache. Values must never refer back to their keys. Not thread-safe. */
internal class WeakIdentityCache<K : Any, V> {
    private class Key<K : Any>(value: K, queue: ReferenceQueue<K>? = null) : WeakReference<K>(value, queue) {
        private val identityHash = System.identityHashCode(value)
        override fun hashCode() = identityHash
        override fun equals(other: Any?): Boolean = this === other ||
            other is Key<*> && get()?.let { it === other.get() } == true
    }

    private val queue = ReferenceQueue<K>()
    private val entries = HashMap<Key<K>, V>()

    private fun collect() {
        while (true) entries.remove(queue.poll() ?: break)
    }

    operator fun get(key: K): V? { collect(); return entries[Key(key)] }
    operator fun set(key: K, value: V) { collect(); entries[Key(key, queue)] = value }
    fun clear() { entries.clear(); collect() }
    fun retainValues(values: Set<V>) {
        collect()
        entries.entries.removeAll { it.key.get() == null || it.value !in values }
    }
}
