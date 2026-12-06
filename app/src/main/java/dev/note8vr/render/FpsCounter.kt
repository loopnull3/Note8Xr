package dev.note8vr.render

/** Frames-per-second over a sliding one second window. Thread-safe reads. */
class FpsCounter {
    @Volatile var fps = 0f
        private set
    private var windowStartNs = 0L
    private var frames = 0

    fun tick(nowNs: Long = System.nanoTime()) {
        if (windowStartNs == 0L) windowStartNs = nowNs
        frames++
        val elapsed = nowNs - windowStartNs
        if (elapsed >= 1_000_000_000L) {
            fps = frames * 1e9f / elapsed
            frames = 0
            windowStartNs = nowNs
        }
    }
}
