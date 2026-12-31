package com.example.piliplus.core.data

import android.content.Context

/** Flutter's watchProgress box is keyed by CID and is independent of account history. */
object OfflinePlaybackProgress {
    private const val LEGACY_HANDLED = "legacy-watchprogress-handled"
    @Volatile var generation: Long = 0
        private set
    private var oldestValidGeneration = 0L
    private val pending = mutableMapOf<Long, MutableSet<String>>()

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)

    @Synchronized
    fun read(context: Context, cid: Long): Long? {
        if (cid <= 0) return null
        val key = cid.toString()
        if (pending.values.any { key !in it }) return null
        val store = preferences(context)
        return if (store.contains(key)) store.getLong(key, 0L) else null
    }

    @Synchronized
    fun save(context: Context, cid: Long, positionMs: Long, sampledGeneration: Long) {
        if (cid <= 0 || sampledGeneration !in oldestValidGeneration..generation ||
            pending.keys.any { it > sampledGeneration }) return
        val key = cid.toString()
        preferences(context).edit().putLong(key, positionMs).apply()
        pending.values.forEach { it.add(key) }
    }

    @Synchronized
    fun delete(context: Context, cid: Long) {
        if (cid > 0) preferences(context).edit().remove(cid.toString()).apply()
    }

    @Synchronized
    internal fun beginClear(): Long {
        // The Room snapshot lock may be held long after the user confirms a reset.
        generation++
        pending[generation] = mutableSetOf()
        return generation
    }

    @Synchronized
    internal fun clear(context: Context, ticket: Long) {
        val saved = checkNotNull(pending.remove(ticket))
        val store = preferences(context)
        val editor = store.edit()
        for (key in store.all.keys) if (key !in saved) editor.remove(key)
        val persisted = editor.putBoolean(LEGACY_HANDLED, true).commit()
        // commit updates the in-memory state even when the disk write fails.
        oldestValidGeneration = maxOf(oldestValidGeneration, ticket)
        check(persisted)
    }

    @Synchronized
    internal fun hasLegacyImport(context: Context): Boolean = preferences(context).getBoolean(LEGACY_HANDLED, false)

    @Synchronized
    internal fun rememberLegacyImport(context: Context) {
        check(preferences(context).edit().putBoolean(LEGACY_HANDLED, true).commit())
    }

    @Synchronized
    internal fun importLegacy(context: Context, data: LegacyHiveImportResult) {
        val store = preferences(context)
        if (store.getBoolean(LEGACY_HANDLED, false)) return
        val editor = store.edit()
        data.importProgress(store::contains) { key, position -> editor.putLong(key, position) }
        check(editor.putBoolean(LEGACY_HANDLED, true).commit())
    }
}
