package com.opennote.app

import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Local notes, remote copies and sync baselines share identical media without retaining deleted data. */
internal object EmbeddedMediaPool {
    private val values = WeakHashMap<String, WeakReference<String>>()
    @Synchronized fun share(value: String): String {
        if (value.isEmpty()) return value
        return values[value]?.get() ?: value.also { values[it] = WeakReference(it) }
    }
}
