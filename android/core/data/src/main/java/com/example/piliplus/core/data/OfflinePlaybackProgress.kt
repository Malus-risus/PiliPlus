package com.example.piliplus.core.data

import android.content.Context

/** Flutter's watchProgress box is keyed by CID and is independent of account history. */
object OfflinePlaybackProgress {
    private const val LEGACY_HANDLED = "legacy-watchprogress-handled"
    @Volatile var generation: Long = 0
        private set

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)

    @Synchronized
    fun read(context: Context, cid: Long): Long? {
        if (cid <= 0) return null
        val store = preferences(context)
        val key = cid.toString()
        return if (store.contains(key)) store.getLong(key, 0L) else null
    }

    @Synchronized
    fun save(context: Context, cid: Long, positionMs: Long, sampledGeneration: Long) {
        if (cid > 0 && sampledGeneration == generation) {
            preferences(context).edit().putLong(cid.toString(), positionMs).apply()
        }
    }

    @Synchronized
    fun delete(context: Context, cid: Long) {
        if (cid > 0) preferences(context).edit().remove(cid.toString()).apply()
    }

    @Synchronized
    internal fun clear(context: Context) {
        val persisted = preferences(context).edit().clear().putBoolean(LEGACY_HANDLED, true).commit()
        // commit updates the in-memory state even when the disk write fails.
        generation++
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
