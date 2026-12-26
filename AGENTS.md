# kharcha-native

Android expense tracker port - Kotlin + Jetpack Compose UI over a lifted capture engine.
Offline by design: the merged manifest must never contain INTERNET.

## Facts

- Modules: `app/` (Compose UI), `engine/` (capture + Rust core), `data/` (repository/settings), `logic/` (pure Kotlin).
- Gate: `gradlew.bat :logic:test :data:testDebugUnitTest :app:testDebugUnitTest`
- Visual proof (no device): `gradlew.bat :app:recordRoborazziDebug` then view the PNGs, `:app:verifyRoborazziDebug` to compare.
- Design direction: `DESIGN.md` (tokens, dials, stop list) - component map: `docs/visual-direction.md`.
- No new dependency without checking the merged manifest and APK weight.

## antislop

UI work here is anti-slop by default. Before building or editing UI, apply the antislop
core plus the matching skill from the global skill library:
- UI/visual: `antislop` + `antislop-ui`
- People/a11y: `antislop-human`
- Mobile layout: `antislop-layoutmobile`
- Code comments: `antislop-code`

Usage mode: DURING the work (prevent slop while writing), not an after-the-fact audit.
Mechanical enforcement lives in `NoSlopCheckTest` (app test sources).
