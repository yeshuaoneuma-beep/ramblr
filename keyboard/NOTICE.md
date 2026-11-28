# Third-Party Notice for `:keyboard`

This module contains vendored code, resources, dictionaries, and native JNI sources derived from **HeliBoard**:

- **Upstream repository**: https://github.com/HeliBorg/HeliBoard
- **Upstream tag**: `v4.2`
- **Upstream commit**: `0c60dffb03a4e2e7a37cb82210f5299f93c03979`
- **Upstream licenses**:
  - `LICENSE` (GNU General Public License v3.0 — `GPL-3.0-only`)
  - `LICENSE-Apache-2.0` (Apache License 2.0)
  - `LICENSE-CC-BY-SA-4.0` (Creative Commons Attribution-ShareAlike 4.0)

## Phase K1 Adaptations

- Converted from standalone Android application module to isolated `:keyboard` Android library module (`namespace = "helium314.keyboard.latin"`, `compileSdk = 36`, `minSdk = 30`, `arm64-v8a` only, NDK `27.2.12479018` with flexible 16 KB page sizes and `--build-id=none`).
- Stripped upstream Compose settings UI (`helium314.keyboard.settings/`), Compose/Navigation dependencies, `EmojiSearchActivity`, `SystemBroadcastReceiver`, `DictionaryPackInstallBroadcastReceiver`, `SpellCheckerSettingsActivity`, gesture-typing/glide `.so` loading, gesture-data gathering, `READ_CONTACTS` dictionary usage, and non-English `.dict` assets (keeping `main_en-US.dict` and `main_en-GB.dict` only).
- Replaced `helium314.keyboard.latin.App` initialization with idempotent `KeyboardRuntimeInit.ensureInitialized(applicationContext)`.
- Scoped `ClipboardContentProvider` authority to `${applicationId}.keyboard.clipboard`.
- Added narrow one-way `RhemaKeyboardBridge` / `RhemaKeyboardBridgeRegistry` and `com.yeshua.rhemacadence.keyboard.RhemaLatinIME`.
