package app.myspoti.extensions

object QueueLookahead {
    fun <T> next(upcoming: List<T>): List<T> = upcoming.take(5)

    /**
     * Keyed by track ID (not list index): returns only the upcoming track IDs (up to [maxCount])
     * that are not yet present in [alreadyPlannedIds], plus the updated active planned ID set.
     */
    fun planNextById(
        upcomingTrackIds: List<String>,
        alreadyPlannedIds: Set<String>,
        maxCount: Int = 2,
    ): Pair<List<String>, Set<String>> {
        val window = LinkedHashSet<String>(maxCount)
        for (raw in upcomingTrackIds) {
            val id = raw.trim()
            if (id.isNotEmpty() && window.add(id) && window.size >= maxCount) break
        }
        val toPlan = window.filter { it !in alreadyPlannedIds }
        return toPlan to window
    }
}
