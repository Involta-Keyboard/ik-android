# Stage 0 (IME PoC) — what only a real device can prove

ТЗ p.3 and p.17 make stage 0 a go/no-go on a real phone. The emulator run (arm64 AVD,
Android 16 / API 36, on a MacBook M5) proves the code paths, not the devices. Every
item below is open until it is ticked on the named hardware, with the build's
`versionName` and the observed result written next to it.

Devices: **Xiaomi 17 / HyperOS 3 (Android 16)** and at least one more Android device
(ideally a Pixel or Samsung, different vendor IME policies).

Already observed on a **Xiaomi 14 Ultra** (SM8650, HyperOS 3 / Android 16, 1080x2400
override, 3-button nav), debug build 0.1.0, 2026-12-02, speech from a debug WAV on the
phone: items 1, 2, 3, 4, 7 (rotation during recording and editing, draft kept, same field
re-bound), 10, 11, 12 (cutout and navigation bar in landscape, keyboard edge to edge),
landscape keyboard ≈42 % of the height with the dictation strip. The real microphone was
tried by the owner on the earlier build. Not yet on the Xiaomi 14 Ultra: the app matrix,
items 5, 6, 8, 9, 13 and all speech measurements below.

## Full screen and commit (IME-POC, p.3)

| # | Check | Xiaomi 17 | 2nd device |
|---|---|---|---|
| 1 | Portrait: «Диктовать» → the draft takes the whole screen (status bar may stay) | ☐ | ☐ |
| 2 | Tap in the draft places the cursor and opens the inner keyboard; typing edits only the draft | ☐ | ☐ |
| 3 | Swipe down on the inner keyboard (or its grip) hides only the keyboard | ☐ | ☐ |
| 4 | «Далее →» inserts the text into the source field exactly once and does **not** send | ☐ | ☐ |
| 5 | «← Отменить» leaves the field untouched | ☐ | ☐ |
| 6 | Back: hides the inner keyboard → stops recording → hides the IME; reopening the same field resumes the draft | ☐ | ☐ |
| 7 | Rotation during recording and during editing: no crash, draft kept, «Далее →» still commits (apps that recreate their activity) | ☐ | ☐ |
| 8 | Long text (2–5 min dictation, several screens): scroll, autoscroll only at the end | ☐ | ☐ |
| 9 | Focus change / notification tap into another chat while the draft is open → no insertion anywhere, recovery banner with «Копировать» | ☐ | ☐ |
| 10 | Field with `IME_FLAG_NO_FULLSCREEN` / `NO_EXTRACT_UI` → inline fallback uses the largest IME area | ☐ | ☐ |
| 11 | Password field: no «Диктовать» strip | ☐ | ☐ |
| 12 | HyperOS: IME full-screen window not clipped by HyperOS gesture bar / cutout; insets correct | ☐ | — |
| 13 | HyperOS: background-activity / autostart restrictions do not block the mic trampoline | ☐ | — |

## Compatibility matrix (p.3)

Each cell: steps 1, 2, 4, 9 of the table above.

| App / field | Xiaomi 17 | 2nd device |
|---|---|---|
| Telegram — chat input | ☐ | ☐ |
| Telegram — switch chat with the draft open (same EditText, new chat) | ☐ | ☐ |
| WhatsApp — chat input | ☐ | ☐ |
| Chrome — `<input type=text>` | ☐ | ☐ |
| Chrome — `<textarea>` | ☐ | ☐ |
| System fields (Settings search, Contacts, Messages) | ☐ | ☐ |

## Speech (VOICE-01, p.6; ASR-LAB, p.12; acceptance p.17)

| # | Check | Xiaomi 17 |
|---|---|---|
| 14 | Real microphone, RU and EN, mixed RU/EN phrase | ☐ |
| 15 | Airplane mode: model already downloaded → dictation works end to end | ☐ |
| 16 | First text ≤ 1 s (P50/P95 over 20 tries), cold and warm model | ☐ |
| 17 | Finalisation after «Стоп» ≤ 1 s for 10 s / 60 s / 3 min of speech | ☐ |
| 18 | RTF, peak RAM (`dumpsys meminfo`), temperature and battery over 2–5 min of speech | ☐ |
| 19 | Pauses do not stop recording; mic indicator shows only while recording | ☐ |
| 20 | Keyboard hidden / app sent to background during recording → recording stops, text kept | ☐ |
| 21 | Model download over mobile data and Wi-Fi; interrupted download resumes cleanly; sha256 check rejects a corrupted file | ☐ |
| 22 | `numThreads` choice on SM8850 (2/4/6) — pick by measured RTF and heat | ☐ |

## Not claimed by the emulator run

- Any latency or RTF number for a phone (emulator figures are labelled emulator-on-M5).
- Vendor behaviour: HyperOS window insets, OEM clipboard toasts, OEM IME restrictions.
- Real microphone quality, noise, Bluetooth headsets.

# Stage 2 (UX prototype) — gesture contract (ТЗ p.7, p.8, p.10)

Build: debug 0.1.0 with `editor/` (gesture classifier, drum, span map, undo) and
`ui/DraftGestures.kt`. Knobs: `editor/GestureConfig.kt` — slop 10 dp, dominance 1.3×,
delete 50 dp, drum step 42 dp (+4 dp hysteresis), 5 visible rows, ≤5 candidates.
Q12 switch: launcher screen → «Редактор (прототип, Q12)»; default drum = p.10 rows,
look = 03A (serif, matte panel, bottom bar).

**Device status: NOT yet run on the Xiaomi 14 Ultra** (the phone was not connected when
the build was made). Unit-tested on the JVM: the classifier on synthetic motion (tap, slop
edge, 1.3× dominance edge, up → drum, down → delete with threshold and neutral zone,
direction fixed once decided, horizontal/diagonal → selection, vertical outside a word →
scroll, range gestures, second finger, system zone), the drum track (step, hysteresis,
clamp, no wrap), drum rows for both Q12 styles, word/sentence ops, span ↔ audio mapping,
the undo stack.

| # | Check (Xiaomi 14 Ultra, portrait and landscape) | Result |
|---|---|---|
| S1 | Tap on text: cursor at the touch point, inner keyboard opens | ☐ |
| S2 | Touch word + up: drum on the next frame; logcat `IKSession drum visible` ≤ 100 ms after activation | ☐ |
| S3 | Drum: a row per 42 dp, light haptic per row, no reorder, no wrap; the container shifts at the screen edge | ☐ |
| S4 | Release on a candidate replaces at once; release on the current row changes nothing | ☐ |
| S5 | «Ввести вручную»: range selected + keyboard; Enter confirms (no line break); Back restores the original word | ☐ |
| S6 | Touch word + down: red «Удалить» preview, armed past 50 dp, back above = nothing deleted; inside the drum down only scrolls back | ☐ |
| S7 | Horizontal / diagonal drag: whole words, snap to the period at the sentence end, auto-scroll at the edge, keyboard on release, typing replaces the range | ☐ |
| S8 | Up / down on a selected range: range drum / range delete with preview | ☐ |
| S9 | Undo chip after every applied gesture restores text and cursor exactly; typing removes the chip | ☐ |
| S10 | Swipe down on the keyboard hides only the keyboard | ☐ |
| S11 | Vertical drag from a margin or between lines scrolls; two-finger drag scrolls anywhere | ☐ |
| S12 | Gestures starting in the system gesture zones (gesture navigation on) are not word gestures | ☐ |
| S13 | Inline draft (`IME_FLAG_NO_FULLSCREEN`): down on a word previews delete instead of hiding the keyboard | ☐ |
| S14 | Q12 switch: both drum styles and both looks render (screenshots portrait + landscape) | ☐ |
