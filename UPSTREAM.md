# Upstream: Simple Keyboard

| | |
|---|---|
| Repository | https://github.com/rkkr/simple-keyboard (Apache-2.0) |
| Commit | `a053c4ca3b61182fc407096ff207d579e5471944` (2026-10-22, "version bump", versionName 6.8, versionCode 149) |
| Imported | 2026-12-01, by copying `app/`, `gradle/`, `build.gradle`, `settings.gradle`, `gradle.properties`, `gradlew*`, `LICENSE` |
| Not imported | `.git`, `metadata/` (store listing), `images/`, `icons/`, `README.md`, `PRIVACY.md` |

Why this base: `docs/research/02-ime-bases.md` in the `ik-asr-engine` repository and the
owner's decisions Q11/Q15 (private docs, ask the owner) — Apache-2.0 allows a closed commercial fork; FUTO's Source
First licence does not. FUTO's keyboard was not copied from.

Upstream has no `NOTICE` file; ours (`NOTICE`) carries the attribution. `LICENSE` is the
upstream Apache-2.0 text, unchanged.

## What we changed

Identity: `applicationId ru.involta.keyboard`, app name «Involta Keyboard»,
`versionName 0.1.0`. The Java namespace stays `rkr.simplekeyboard.inputmethod` (generated
`R`/`BuildConfig` live there) so upstream files keep merging cleanly; all new code is in
`ru.involta.keyboard.*` (Kotlin).

Modified upstream files (each carries a "Modifications Copyright … Involta Keyboard" line):

| File | Change |
|---|---|
| `build.gradle`, `settings.gradle`, `gradle.properties`, `gradle/wrapper/*`, `gradlew*` | Gradle 9.7.0 wrapper with sha256; built-in Kotlin on; JVM heap 4 GB |
| `app/build.gradle` | applicationId, targetSdk 36, arm64-v8a only, sherpa-onnx AAR pinned by sha256, JUnit |
| `app/proguard-rules.pro` | keep sherpa-onnx JNI classes |
| `AndroidManifest.xml` | `RECORD_AUDIO`, `INTERNET` (model download only), `allowBackup=false`; launcher is our `MainActivity`; licences and mic-trampoline activities |
| `res/xml/method.xml` | IME settings entry → `MainActivity` |
| `latin/LatinIME.java` | dictation hooks: own extract view, draft input connection, fullscreen only for the draft, insets, Back, lifecycle |
| `latin/InputView.java` | swipe-down detection (hide keyboard, ТЗ p.5/p.8) |
| `res/layout/input_view.xml`, `res/layout-v28/input_view.xml` | column = inline draft host + dictation strip + keyboard |
| `latin/settings/Settings.java`, `res/xml/prefs_screen_preferences.xml`, `res/xml/app_restrictions.xml` | digits row is permanent (KEYBOARD-01), its switch removed |
| `latin/utils/SubtypeLocaleUtils.java` | Russian (ЙЦУКЕН) and English enabled by default |
| `res/values/strings-appname.xml` | app name |
| `res/values-land/config.xml` | landscape keyboard 30–32 % of the screen height (was 45–46 %) |
| `latin/LatinIME.java` (also) | edge-to-edge IME window (cutout mode ALWAYS, no fit-insets), touch region spans the whole row, system bar icon appearance over the draft |
| `res/layout-v28/input_view.xml` (also) | `fitsSystemWindows` removed: insets are applied by `DictationController` (keyboard frame padded, background under bars/cutout) |

Upstream behaviour removed on purpose: the landscape extract editor (full screen is used
only for the dictation draft).

Edge to edge: the IME window spans the whole display; the keyboard frame paints its colour
under the cutout and system bars and pads the keys by the insets. `getMaxWidth()` already
excludes navigation bar and cutout, so key geometry matches the padded frame.

Android 16 note: `InputMethodService.setExtractView` now requires an `ExtractEditText`
with `android.R.id.inputExtractEditText`. Our extract view carries one that is `GONE`,
disabled and never focused; the visible editor is our own draft (`DictationController`).

Kept as is: typing, layouts, the clipboard/paste key, themes, no suggestion strip, no
swipe typing (upstream never had them).

## Updating from upstream

Clone upstream at the new commit into a scratch directory, diff it against the commit
above, and re-apply the table. Update the commit line here.
