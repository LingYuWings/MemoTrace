package com.lingyuwings.memotrace.photo

import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Shared by parallel photo workers and archive restores. Only publish after the Room commit. */
internal class StagedThumbnails : Closeable {
    private val pending = ConcurrentHashMap<String, File>()

    fun track(file: File) {
        pending[file.name] = file
    }

    fun publish(fileName: String) {
        pending.remove(fileName)
    }

    override fun close() {
        pending.values.forEach { it.delete() }
        pending.clear()
    }
}
