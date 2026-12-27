package app.absentmotion.engine

object RenderStats {
    @Volatile var recording = false
    private val times = ArrayList<Double>()
    private val shown = LinkedHashMap<Int, Long>()

    @Synchronized fun add(ms: Double, timeMs: Int) {
        if (!recording) return
        times += ms
        shown.putIfAbsent(timeMs, System.nanoTime())
    }

    @Synchronized fun gaps(): List<Double> = shown.values.zipWithNext { a, b -> (b - a) / 1e6 }

    @Synchronized fun take(): Pair<List<Double>, Int> = (times.toList() to shown.size).also { times.clear(); shown.clear() }
}
