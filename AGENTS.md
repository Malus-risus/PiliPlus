# PiliPlus Compose migration

The Android application is being migrated to native Jetpack Compose.

- Run all compilation, Gradle tests, lint, APK builds and emulator tests in GitHub Actions. Do not compile locally.
- Preserve the complete feature scope of the source Flutter application. An implemented route alone does not prove functional parity.
- Replace only the framework: preserve the original UI layouts, navigation, interactions, defaults and UX. Simplified screens and placeholders are unfinished migration work.
- The user explicitly permits Android API 26 as the minimum supported version.
- Use the source revision recorded in `docs/compose-migration/` as the migration baseline.
- Keep network requests, account state and persistence out of composables. Use repositories, screen ViewModels, immutable UI state and lifecycle-aware state collection.
- Never commit credentials, cookies, keystores or local Android SDK paths.
- Report unimplemented or unverified functionality explicitly.
