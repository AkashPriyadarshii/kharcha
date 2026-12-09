# CI/CD Pipeline — Plan and Decisions

**Status:** IMPLEMENTED in working tree 2026-12-09 (uncommitted on `chore/ci-pipeline`, awaiting push/PR approval)
**Date:** 2026-12-09
**Decisions:** full pipeline incl. release lane; lint blocking from day one (user choice — CI will be red until the 28 pre-existing lint findings in `STATE.md` are fixed).

## Workflows

| File | Trigger | Gates/steps |
|---|---|---|
| `.github/workflows/ci.yml` | PR + push to `main` | `npm ci` → typecheck → tests → notices `--check` → `npx expo lint` (blocking). Node 22, npm cache, `contents: read`, cancel-in-progress |
| `.github/workflows/android.yml` | PR touching native paths; manual; nightly 18:00 UTC | JDK 17, Android SDK 37 + NDK 27.1.12297006, Gradle cache. PR: `:kharcha-engine:compileDebugKotlin` + `:app:processDebugMainManifest`. Manual/nightly: `:app:assembleDebug -PreactNativeArchitectures=arm64-v8a` + APK artifact (14d) |
| `.github/workflows/release.yml` | Tag `vX.Y.Z` push or manual from tag ref | Fails fast until keystore secret exists. Decodes base64 keystore, builds `:app:assembleRelease` arm64 with `KHARCHA_KEYSTORE_*` env (matches `android/app/build.gradle` signing contract), attaches APK to GitHub Release via `gh` |

## Cost and constraints

- GitHub Actions standard Linux runners are free for public repositories. No EAS (would upload source to Expo cloud; free tier only 15 Android builds/mo + 60 CI min, slow queue) and no OTA/store submission — sideloaded APK only, per locked decisions.
- Release lane stays red/fail-fast until the owner adds secrets `KHARCHA_KEYSTORE_BASE64`, `KHARCHA_KEYSTORE_PASSWORD`, `KHARCHA_KEY_ALIAS`, `KHARCHA_KEY_PASSWORD` (keystore creation is the existing open `STATE.md` item). Never commit the keystore or `keystore.properties`.
- Lint blocking means the CI PR itself will show a red lint check until the 28 findings are fixed — accepted explicitly.

Speed layer: CI checks run as a parallel matrix (typecheck/tests/lint concurrently); Android SDK packages (platform 37.0, build-tools 37.0.0, NDK 27.1.12297006) are cached via `actions/cache` so cold runs don't re-download ~800MB of NDK. API 37 installs as `android-37.0`; workflows symlink `android-37 -> android-37.0` because AGP looks up the bare hash string. `android/` is gitignored, so Android/release jobs run `npx expo prebuild` on the clean checkout first.

## Verification

- YAML parses locally (`python yaml.safe_load` on all 3 files).
- Real proof is the first PR run: ci + android jobs green except lint; release job only on tag/manual.
