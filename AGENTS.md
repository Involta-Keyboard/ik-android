# AGENTS.md — ik-android

Rules for engineers and coding agents working in this repository. Build and run commands
are in `README.md`. The product spec and owner decisions are private documents: ask the
owner.

## Code layout

- Upstream Simple Keyboard stays in the Java namespace `rkr.simplekeyboard.inputmethod`
  (generated `R`/`BuildConfig` live there, so upstream files keep merging cleanly). The
  Gradle `namespace` stays `rkr.simplekeyboard.inputmethod`; the `applicationId` is
  `ru.involta.keyboard`.
- All new code is Kotlin in `ru.involta.keyboard.*`. Our resources carry the `ik`
  prefix (`strings-ik.xml`, `dimens-ik.xml`, `ids-ik.xml`, `R.string.ik_*`).
- Every modified upstream file carries a "Modifications Copyright … Involta Keyboard" (or
  "Modified by Involta Keyboard") line and a row in
  `UPSTREAM.md`. Updating from upstream: follow `UPSTREAM.md`.
- The IME component is `ru.involta.keyboard/rkr.simplekeyboard.inputmethod.latin.LatinIME`.

## Rules

- Dependencies outside Maven are pinned by version and sha256 (sherpa-onnx AAR in
  `app/build.gradle`, downloaded into the git-ignored `third_party/`). A new pin comes
  from the upstream release, never typed from memory. Bundled data (e.g.
  `assets/asr/gigaam-v4-e2e-bpe.vocab`) is not edited by hand.
- Third-party licences: anything shipped or downloaded by the app gets a line in `NOTICE`
  and, if bundled, its licence text in `app/src/main/assets/licenses/`.
- Prod inference is on-device; phone numbers (RTF, first text, decode ms from
  `adb logcat -s IKAsr IKSession`) are labelled with the device and build `versionName`.
- Synthetic (TTS) audio proves plumbing only; never quote it as model quality.
- `POC-CHECKLIST.md` items are ticked only on the named hardware, with the build and the
  observed result.
- English source and comments; Russian UI strings stay Russian (the product language).

## Devices

- HyperOS (Xiaomi): `adb install` asks for confirmation on the phone — install once, not
  in a loop; `input swipe` does not reach windows there, drive gestures with
  `input motionevent DOWN/MOVE/UP`. Never `pm clear` the app: it deletes the downloaded
  model.
- Android 16: `InputMethodService.setExtractView` requires an `ExtractEditText` with
  `android.R.id.inputExtractEditText`; ours is `GONE` and never focused (see `UPSTREAM.md`).
