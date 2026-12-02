# Changelog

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
