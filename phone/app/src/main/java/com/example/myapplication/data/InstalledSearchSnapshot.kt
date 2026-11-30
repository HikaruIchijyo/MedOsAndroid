package com.example.myapplication.data

data class InstalledSearchSnapshot(
    val sources: Set<SearchSource>,
    val generation: Long,
    val loadedAtMillis: Long,
)

class InstalledSearchSnapshotCache(
    private val maxAgeMillis: Long = 5_000L,
    private val clock: () -> Long = { java.lang.System.currentTimeMillis() },
) {
    private var snapshot: InstalledSearchSnapshot? = null
    private var generation = 0L

    @Synchronized
    fun getOrLoad(loader: () -> Set<SearchSource>): InstalledSearchSnapshot {
        val now = clock()
        snapshot?.let { cached ->
            if (now - cached.loadedAtMillis <= maxAgeMillis) return cached
        }
        generation += 1L
        return InstalledSearchSnapshot(
            sources = loader().toCollection(linkedSetOf()).toSet(),
            generation = generation,
            loadedAtMillis = now,
        ).also { snapshot = it }
    }

    @Synchronized
    fun clear() {
        snapshot = null
        generation += 1L
    }
}

class SearchCandidateAvailabilityCache(
    private val maxEntries: Int = 2_048,
) {
    private var generation: Long? = null
    private val entries = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > maxEntries.coerceAtLeast(1)
    }

    @Synchronized
    fun getOrLoad(
        generation: Long,
        key: String,
        loader: () -> Boolean,
    ): Boolean {
        if (this.generation != generation) {
            entries.clear()
            this.generation = generation
        }
        entries[key]?.let { return it }
        return loader().also { entries[key] = it }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        generation = null
    }
}
