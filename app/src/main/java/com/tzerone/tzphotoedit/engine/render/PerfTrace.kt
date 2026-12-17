package com.tzerone.tzphotoedit.engine.render

import android.os.Trace

/**
 * Lightweight Android Systrace / Perfetto instrumentation helper for render, GPU filter,
 * decode, and tool-switch passes. Zero allocation on the hot path.
 */
internal object PerfTrace {
    inline fun <T> section(name: String, block: () -> T): T {
        Trace.beginSection(name)
        return try {
            block()
        } finally {
            Trace.endSection()
        }
    }
}
