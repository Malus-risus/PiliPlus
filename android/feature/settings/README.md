# Settings migration status

`SettingsScreen` provides searchable categories, editing, reset, and original
Flutter `setting` + `video` JSON import/export. Its catalog is generated from the
pinned source by `../../core/data/tools/Generate-LegacySettings.ps1`: 249 setting
keys plus 5 video keys. Symbols and persisted keys remain distinct, including
`sliderDuration` -> `sliderOffset` and the existing intro-panel key spellings.

The catalog and its persisted values are **not** proof that every feature honors
every setting. Behavioral verification must inspect the consuming feature and
exercise that behavior on Android. Several browsing/filter preferences remain
unconnected while the browsing repository is unavailable. Old mpv-specific
settings need explicit Media3 behavior decisions and corresponding runtime checks.

The DataStore import validates both boxes before one edit transaction. Unknown
upstream fields survive an export/import round trip. Local history, search terms,
playback progress, reply drafts and cache entries use Room and account scopes.

File imports enforce a 4 MiB byte limit while reading and accept a UTF-8 BOM.
Legacy `appFontWeight` is migrated to `appFontWeightV2` and removed so that a later
font reset restores the default. Existing current-version font values take
precedence. Other unknown upstream settings remain in the backup.

`SettingsRepository.ready` becomes true after the initial stored values are read
or an initial storage/parse failure is reported. Failure stays visible through
`storageError`, and the default preferences let the app open settings to import a
valid backup. Coroutine cancellation is propagated and does not announce readiness.
Temporary IO failures keep the data subscription alive through retries, allowing
later stored values and imported preferences to reach the UI.

Unit test sources in `core:data` cover JSON compatibility, bounded UTF-8 file
reading, legacy font restoration/reset and session cookie isolation.
They have not been run locally; the user requires all compilation and test
execution to happen through GitHub Actions. Theme, player, filters, account
switching, file pickers and Room/Keystore runtime behavior need CI/device evidence.
