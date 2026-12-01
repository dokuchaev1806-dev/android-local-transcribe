# Local Transcribe — project guide

Pure-native **Android** app for fully on-device speech-to-text. Records audio, transcribes locally
with a bundled **Parakeet-TDT v3** model via **sherpa-onnx**, shows a live waveform + transcript,
and lets you play back / export recordings. **Phone-only** (any Android Auto code was removed on
purpose — it can't be sideloaded onto the target device; don't re-add it).

## Network: analysis only
`INTERNET` exists for exactly one call: sending a recording's **transcript text** to DeepSeek
(`core/analysis/DeepSeekClient`, `https://api.deepseek.com/v1/chat/completions`) to get summary,
important points, events, tasks and topics. Audio never leaves the device, and recording plus
transcription stay fully on-device.

- The key lives in `ApiKeyStore`: AES/GCM with a key from the Android Keystore; the model name is
  stored in the clear.
- No analytics, crash reporting, telemetry or any other endpoint. Don't add any.
- `AnalysisQueue` walks recordings oldest-first, writes `recordings/<id>/analysis.json`, and is
  resumable: a kill, a failed request or the user leaving the screen just means the next run
  continues where this one stopped. Auth/quota failures stop the queue until the key changes;
  network errors retry.
- Deliberate split: in the background the app only records and transcribes. Analysis, memory and
  Notion run **only while the app's own UI is on screen** (`AppVisibility`, set from
  MainActivity.onStart/onStop), so a day of listening doesn't also spend battery or tokens.
- The whole transcript goes to DeepSeek (`MAX_TRANSCRIPT_CHARS = 48k`), and "Ask" sends the full
  text of up to eight matching recordings within a 40k-character budget.


## Stack / versions (source of truth: `app/build.gradle.kts`, `gradle/wrapper`)
- Kotlin 2.0.21, Jetpack **Compose** (BOM 2024.10.01), AGP **8.7.3**, Gradle **8.11.1**.
- `compileSdk`/`targetSdk` **35**, `minSdk` **26**. App bytecode target **Java 17**.
- **Build JDK: 21** in CI (AGP 8.7 supports it); locally JDK 17 or 21 both work (`gw21`/Corretto).
- ASR: **sherpa-onnx 1.13.3** prebuilt AAR in `app/libs/` (package `com.k2fsa.sherpa.onnx`).
- Model: `csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8` (`modelType = "nemo_transducer"`,
  encoder/decoder/joiner `.int8.onnx` + `tokens.txt`) + Silero VAD (`silero_vad.onnx`, windowSize 512).

## Large assets are NOT in git
The ~640 MB model and the 54 MB AAR are gitignored. Fetch them once before building:
```bash
./scripts/fetch-assets.sh      # idempotent; skips files already present
```
They live in `app/libs/*.aar` and `app/src/main/assets/models/{parakeet,vad}/`.

## Build
```bash
./gradlew :app:assembleDebug       # debug
./gradlew :app:assembleRelease     # per-ABI: arm64-v8a (recommended), x86_64, universal
```
Release is R8-minified with ABI splits; signed with the debug keystore for personal sideloading.
Output: `app/build/outputs/apk/`.

## Architecture
```
core/
  RecordingController   singleton: orchestrates capture -> engine -> WAV -> persistence; exposes
                        StateFlows (isRecording, isPreparing, isFinalizing, isRollingOver,
                        elapsedMs, level, waveform, committed, pending, dayMode, todayTotalMs,
                        lastCompletedId). Auto-stop on max-duration/low-storage. Day mode
                        ("весь день") saves the running session every 30 minutes and at local
                        midnight, then starts the next chunk immediately, so one day is a chain of
                        ordinary recordings; the mode is remembered in SharedPreferences so a
                        START_STICKY restart resumes capture.
  asr/TranscriptionEngine   Parakeet OfflineRecognizer + Silero Vad; decoupled inference coroutine
                            (audio thread only feeds a Channel). Emits committed + live partial text.
  asr/ModelInstaller    extracts bundled model assets to filesDir on first run (mmap-friendly).
  audio/                AudioSource iface; PhoneAudioSource (AudioRecord, VOICE_RECOGNITION pinned to
                        built-in mic); WavWriter (streaming PCM16 WAV).
  analysis/             ApiKeyStore (Keystore-encrypted key), DeepSeekClient (the only network call),
                        AnalysisStore (recordings/<id>/analysis.json), AnalysisQueue (sequential,
                        resumable worker started from the Application and after each saved recording).
  memory/               MemoryStore: durable facts merged by a normalized key (mentions counted,
                        300 newest kept), fed back into the analysis prompt as "what is known".
  tasks/                TaskStore (deduplicated ledger with done-flags; matches spoken "уже
                        отправил" to known tasks) and TaskReminders (inexact AlarmManager alarms).
  notion/               NotionKeyStore (Keystore-encrypted token + parent page), NotionClient
                        (pages, blocks, to-do checkboxes), NotionSync (incremental per-day pages and
                        one memory page; remembers page/block ids so nothing is duplicated).
  search/               SearchIndex: dependency-free term-count search over transcripts and notes,
                        used by the Ask screen to pick fragments for the model.
  export/               ShareHelper (share sheet) and ExportWriter, which publishes memory.md,
                        задачи.md, one markdown file per day, append-only transcripts and index.json
                        under Download/Запись via MediaStore (Q+), so the assistant can read the
                        phone's own storage directly.
  session/              RecordingRepository (filesDir/recordings/<id>/{audio.wav,transcript.txt,
                        meta.json}) + RecordingMeta (kotlinx.serialization). Prunes WAVs older
                        than 7 days (meta.audioDeleted, transcript kept) at most once per 12 h.
  export/ShareHelper    FileProvider share intents (audio / text / both).
phone/
  MainActivity          Compose NavHost; handles configChanges so rotation never recreates it.
  Screens.kt            RecordingList (grouped by day, with each day's total) / ActiveRecording
                        (waveform + live transcript) / Detail (playback + scrubber + share/delete;
                        hides the player once the audio was pruned).
  TasksScreen.kt        task ledger with checkboxes, grouped by due date.
  AskScreen.kt          question over recordings: local search picks fragments, DeepSeek answers
                        with citations, sources open the recording.
  SettingsScreen.kt     DeepSeek key and Notion connection (both stored encrypted).
  RecordingService      foreground service (mic) hosting capture; notification with Stop action +
                         live status; partial wakelock renewed in 10-minute slices. START_STICKY
                         while in day mode, with the day-mode flag in SharedPreferences so a
                         process kill resumes capture instead of silently ending the day.
  ui/                   Theme, Waveform canvas, time formatting.
```

## Testing
- Instrumented `TranscriptionEngineTest` transcribes the bundled `test_wavs/en.wav` on device:
  ```bash
  ./gradlew :app:connectedDebugAndroidTest      # needs a running emulator/device
  ```
- On Apple Silicon use an **arm64-v8a** system image (native, and the AAR ships arm64 libs):
  `sdkmanager "system-images;android-35;google_apis;arm64-v8a"` → create AVD → boot headless.
- Sanity-check the offline guarantee on any release APK:
  `apkanalyzer manifest permissions <apk>` → must NOT list `android.permission.INTERNET`.

## Releasing
Use the **`/release`** skill (`.claude/skills/release/`). Short version: bump `versionCode` +
`versionName` in `app/build.gradle.kts`, commit/push `main`, then `git tag vX.Y.Z && git push origin
vX.Y.Z`. CI (`.github/workflows/release.yml`) fetches assets (cached), builds, signs with the
`DEBUG_KEYSTORE_BASE64` secret, and publishes the GitHub release with arm64 + universal APKs.

## Code style
No inline comments. Concise `/** … */` doc comments only where intent is non-obvious.

## Environment notes
- Android SDK: `/opt/homebrew/share/android-commandlinetools` (`local.properties` `sdk.dir`).
- macOS has no `timeout`; use per-tool flags. Emulator boots headless with
  `-no-window -no-audio -no-boot-anim -gpu swiftshader_indirect`.
