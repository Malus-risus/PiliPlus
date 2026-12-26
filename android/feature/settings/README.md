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

`WebDavScreen(settings, onBack)` migrates `lib/pages/webdav/view.dart` and
`webdav.dart`: editing/saving the four connection fields, checking the connection,
creating missing directories, uploading and restoring settings. Requests use a
dedicated OkHttp client, 12-second timeouts, Basic authentication, cancellable calls,
PROPFIND collection checks, MKCOL, PUT and GET. Redirects are reported instead of
forwarding credentials. XML directory responses reject DTD/entity declarations.
Collection checks accept only the direct successful DAV property structure;
collection markers nested in custom metadata are ignored.
The backup target is `<server>/<directory>/PiliPlus/piliplus_settings_phone.json`
or `piliplus_settings_pad.json`, matching `DeviceUtils.platformName`; the screen
chooses a default from device size and lets the user select either backup.

WebDAV uploads keep the original `{setting, video}` JSON shape and unknown keys.
They contain no account backup. Connection fields, including the password, are
excluded by default; including them requires the screen's checkbox and transfer
confirmation. Restores preserve the latest local connection in the same DataStore
transaction unless the user explicitly includes the backup's connection fields.
Both boxes are validated before any restore edit. GET bodies are bounded at 4 MiB
while reading and accept a UTF-8 BOM. Existing remote files are overwritten with
PUT, with no preceding DELETE.
The shared local and remote backup reader rejects malformed UTF-8 without replacing
invalid bytes inside JSON strings.

Stored `webdavPassword` values migrate from the plaintext setting JSON to a
separate AES-GCM value protected by Android Keystore. Generic setting edits,
resets and original JSON imports use the same encrypted storage path. The logical
preferences and explicitly included backup JSON retain the original key.
Password failures are reported separately through `webDavCredentialError` and
the WebDAV UI; other preferences remain available, ordinary edits retain the
encrypted value, and transfers require successfully read credentials.
No server was contacted during implementation. Protocol/policy test sources use
only MockWebServer in GitHub Actions; Keystore, actual server compatibility and
device UI behavior still require CI/device verification.

Unit test sources in `core:data` cover JSON compatibility, bounded UTF-8 file
reading, legacy font restoration/reset and session cookie isolation.
They have not been run locally; the user requires all compilation and test
execution to happen through GitHub Actions. Theme, player, filters, account
switching, file pickers and Room/Keystore runtime behavior need CI/device evidence.
