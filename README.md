# ik-android — Involta Keyboard для Android

Голосовая Android-клавиатура: форк [Simple Keyboard](https://github.com/rkkr/simple-keyboard)
(Apache-2.0, см. `UPSTREAM.md` и `NOTICE`) плюс диктовка в полноэкранном черновике.
Распознавание идёт на устройстве: sherpa-onnx + GigaAM v4 (модель скачивается кнопкой
«Скачать» в приложении). Чек-лист проверки на реальных устройствах — `POC-CHECKLIST.md`.

## Сборка

JDK 17 (например, JBR из Android Studio) и Android SDK:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ANDROID_HOME=~/Library/Android/sdk
./gradlew assembleDebug testDebugUnitTest   # AAR sherpa-onnx скачивается в third_party/ и сверяется по sha256
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell ime enable ru.involta.keyboard/rkr.simplekeyboard.inputmethod.latin.LatinIME
adb shell ime set ru.involta.keyboard/rkr.simplekeyboard.inputmethod.latin.LatinIME
```

CI (`.github/workflows/build.yml`) на каждый push/PR в `main` собирает debug-APK, гоняет
юнит-тесты и выкладывает `app-debug.apk` и отчёты тестов артефактами.

Debug-сборка вместо микрофона может играть WAV (синтетический набор лежит в `ik-asr-engine`):

```bash
adb push ../ik-asr-engine/bench/datasets/smoke-tts/audio/003.wav /data/local/tmp/
adb shell run-as ru.involta.keyboard cp /data/local/tmp/003.wav files/debug_source.wav
adb logcat -s IKAsr IKSession   # замеры: partial/final decode ms, RTF, first_text
```

## Связанные репозитории

- `ik-asr-engine` — серверный ASR-движок, бенчмарк, наборы данных и исследования
  (`docs/research/`), на которых основан выбор основы IME и моделей.
- `ik-stand` — веб-стенд сравнения ASR-моделей.

## Лицензия

Apache-2.0 (`LICENSE` — текст апстрима без изменений). Атрибуция Simple Keyboard, AOSP
LatinIME, sherpa-onnx, ONNX Runtime, GigaAM и OpenCorpora — в `NOTICE` и
`app/src/main/assets/licenses/`.
