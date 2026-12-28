# Changelog

## Unreleased

- UI: redesigned main screen (filters for locked, hidden and frozen apps, per-app bottom sheet, overflow menu), tidier settings, pattern setup and lock screen.
- Build: fixed the release build failing with "Unresolved reference 'LoadingIndicator'" and "it is internal in 'Typography'". Material 3 1.4.0 keeps the Expressive APIs internal, so the project moves to Compose BOM 2026.11.01 (Material 3 1.5.0), AGP 9.5.3 (built-in Kotlin), Gradle 9.6.0, Kotlin 2.3.21 and compileSdk 37.1.
- CI: the release workflow now uploads the signed APK as a workflow artifact.

## 0.4.1

- Fixed apps crashing right after launch with `Bundle missing key ...` (e.g. Duolingo): launch interception no longer reads or writes Intent extras in system_server, so app-defined Parcelables survive; the unlock resume token now travels as an Intent category.
- Every screen rebuilt with real Material 3 Expressive: `MaterialExpressiveTheme` with expressive motion, flexible collapsing top bars, shape-morphing buttons and toggle buttons, cookie-shaped badges, `LoadingIndicator`, segmented list groups and emphasized typography.
- Pattern pad nodes animate with the expressive spatial spring.
- Removed explanatory in-app notes from the setup and settings screens.

## 0.4.0

- Interface rewritten in Jetpack Compose with Material 3 Expressive (dynamic color, expressive motion, loading indicators).
- App list is loaded once; rule changes no longer rebuild the list or re-run root commands, and configuration is shared through a single store.
- User apps only by default; new "Show system apps" switch.
- New option "Lock immediately when leaving an app".
- Pattern unlock is submitted as soon as the pattern is drawn.
- Build: Compose compiler plugin, Compose BOM 2025.09.00 and Material 3 1.4.0 (1.5.x requires AGP 9 and compileSdk 37).

## 0.3.1

- Manager screens now require authentication (5-minute session); new toggle "Require authentication to open VeilGuard".
- Locked apps already in Recents are intercepted via `ActivityTaskSupervisor.startActivityFromRecents`.
- Fixed launcher/share/Settings hiding on Android 15+ (`queryIntentActivitiesInternal` gained `callingPid`).
- Blocked launches return a valid start result instead of an undefined fatal code that made callers throw.
- System context is resolved lazily so UID-based filters work before the first locked launch.
- Uninstall protection reports failure to the delete observer instead of throwing.
- PIN lockout now escalates (30 s up to 30 min); lock screen sets FLAG_SECURE.
- Screen-off freeze delay uses an alarm (uptime timers stall in deep sleep) and restores leftovers on service start.
- Freeze refuses the current home app and input method; extended critical package list.
- Edge-to-edge insets for Android 15+; cached labels/icons and no full re-render per toggle.
- Build: `kotlinOptions` replaced by `compilerOptions` (error since Kotlin 2.2); release workflow moved to Node 24 action majors; fuller `.gitignore`.

## 0.3.0

- Added `ActivityStarter.executeRequest` as a second app-lock enforcement boundary for resolved task launches and Recents restoration paths.
- Added per-app notification disguise profiles with replacement title/body and display-name subtext.
- Added Settings single-package query, ShortcutService, per-UID NetworkStats, and BatteryUsageStats consumer filtering for hidden packages.
- Added optional VeilGuard shield notification icon, action removal, lock-screen secrecy, and best-effort heads-up reduction.
- Added a dedicated notification-profile editor and per-user configuration storage.
- Added `pm unsuspend` handling to freeze and restore flows so previously suspended apps can be recovered.
- Bumped the root configuration schema to 6 while retaining defaults for older configurations.

## 0.2.0

- Added pattern unlock using salted PBKDF2; PIN remains available as fallback.
- Added optional Android BiometricPrompt authentication.
- Added a two-entry designated fingerprint-ID allowlist with best-effort AIDL/HIDL callback capture and PIN fallback.
- Added a PIN-gated `veilguard://recover` entry for devices where secret-code routing is unavailable.
- Added per-app notification content masking and sound/vibration suppression hooks.
- Added Settings/permission-manager package, AppOps and UsageStats visibility filters.
- Added share-target and Recents filtering for hidden apps.
- Added delayed screen-off freeze automation with wake restoration tracking.
- Added edge-corner drawer overlays for hidden and frozen app lists.
- Added authenticated launcher-icon recovery using the `6688` secret code.
- Added Android Device Admin plus PackageManager-based uninstall protection with a two-minute authenticated allow window.
- Added local diagnostics and system-process heartbeat.
- Added a critical Android package denylist for immediate freeze.
- Preserved pre-existing disabled package states when freezing and restoring apps.
- Removed paid-feature/license concepts from the app; no network permission or remote activation.
- Kept module identity separate from the source app (`dev.lunyx.veilguard`).

## 0.1.0

- Initial manager UI, per-user lock/hide/freeze rules, PIN hashing, root config storage, launch interception and launcher filtering.
