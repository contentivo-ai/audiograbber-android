# AudioGrabber for Android: intern guide

This guide is for a new engineer who has not built an Android app before. It explains what each part of the code does and why it is built that way. Read it top to bottom once; after that, use the file map to find things.

## What the app does

1. You tap record. Android asks whether AudioGrabber may capture the screen and its audio.
2. A background service records whatever media audio the phone plays and writes it to `Music/AudioGrabber` as an `.m4a` file.
3. When you stop, the same service reads the file back, finds the stretches of speech, and turns each into text with a Whisper speech model that runs on the phone.
4. The app shows the transcript with timestamps. Tapping one plays the audio from there.

Nothing is sent anywhere. The only network use is downloading the speech model the first time.

## Words you need

| Term | Meaning |
|---|---|
| Activity | One screen. `MainActivity` is the app; `ConsentActivity` is an invisible one. |
| Service | Code that runs without a screen. |
| Foreground service | A service allowed to keep running in the background. It must show a notification and declare its type of work. |
| MediaProjection | Android's permission to capture the screen and playback audio. The user grants it per recording on a system prompt. |
| Playback capture | Recording what other apps play, instead of the microphone. Available from Android 10. |
| PCM | Raw, uncompressed audio: a long list of numbers. |
| AAC / `.m4a` | Compressed audio and the file type that holds it. |
| MediaStore | Android's index of shared media files. Apps add files through it rather than writing to folders directly. |
| VAD | Voice-activity detector: a small model that marks where speech starts and stops. |
| Whisper | The speech-to-text model. It reads at most about 30 seconds at a time. |
| sherpa-onnx | The open-source library that runs the VAD and Whisper on the phone. |
| Compose | Android's toolkit for building screens in Kotlin. |
| StateFlow | A value that screens can watch; when it changes, they redraw. |

## File map

All code is under `app/src/main/java/ai/contentivo/audiograbber/`.

| File | Job |
|---|---|
| `App.kt` | Starts with the process. Creates the shared objects and holds `GrabberState`, the live status the service writes and the screens read. |
| `Format.kt` | File naming and text formatting. Pure Kotlin, fully tested. |
| `audio/Pcm.kt` | Loudness maths and `MonoResampler` (48 kHz stereo to 16 kHz mono). Pure Kotlin, fully tested. |
| `audio/PlaybackCapture.kt` | Builds the recorder that hears other apps; creates, renames and deletes files in MediaStore. |
| `audio/M4aWriter.kt` | Compresses PCM to AAC and writes the `.m4a` as audio arrives. |
| `audio/PcmDecoder.kt` | Reads a saved `.m4a` back as 16 kHz mono audio for the speech model. |
| `data/Recording.kt` | What the app remembers about a recording, and `RecordingStore`, which keeps one JSON file per recording. |
| `data/Models.kt` | The model catalogue (from `models.json`), the model downloader, and the user's settings. |
| `transcribe/Transcriber.kt` | VAD plus Whisper: audio in, timestamped text out. |
| `service/GrabberService.kt` | The background worker. Recording and transcription both run here. |
| `service/RecordTile.kt` | The quick-settings tile. |
| `ui/ConsentActivity.kt` | Asks for permissions, then starts a recording. |
| `ui/MainActivity.kt`, `HomeScreen.kt`, `TranscriptScreen.kt`, `SettingsDialog.kt` | The screens. |

Other files worth knowing:

| File | Job |
|---|---|
| `app/src/main/assets/models.json` | Which speech models and languages are offered, and where the models download from. |
| `app/src/main/AndroidManifest.xml` | Declares the screens, the service, and the permissions. |
| `app/build.gradle.kts` | Build settings, including the task that downloads sherpa-onnx. |
| `app/src/test/.../CoreLogicTest.kt` | Tests for everything that needs no phone. |
| `.github/workflows/build.yml` | Builds and publishes the APK on every push. |

## How a recording happens

1. **Record button or tile** opens `ConsentActivity`. Both use it, so there is one way a recording can start.
2. **`ConsentActivity`** asks for the audio permission (and notifications) if missing, then launches Android's capture prompt. On Android 14 and later it asks for the whole device, so audio from every app is included.
3. On approval it sends the result to **`GrabberService`** with `startForegroundService`.
4. **`GrabberService.startRecording`** first becomes a foreground service of type `mediaProjection`, and only then redeems the permission. Android requires that order and throws an error otherwise.
5. It builds an `AudioRecord` through **`PlaybackCapture.create`**. The capture is limited to audio tagged as media, game or untagged. Android never lets a normal app capture call audio.
6. It creates a pending file through **`MediaFiles.createPending`**. "Pending" hides the file from other apps until it is complete.
7. A dedicated thread runs **`capture`**: read 100 ms of PCM, measure its loudness, hand it to **`M4aWriter`**, repeat. It also counts silence so the screen can warn that the playing app may block capture.
8. Stopping sets a flag. The loop ends, `M4aWriter.finish` closes the file, and **`onRecordingFinished`** either publishes the file and saves a `Recording`, or deletes it (failed, or under 3 seconds).

Why a thread and not a coroutine: `AudioRecord.read` blocks, and audio must be read steadily or it is lost. A plain thread that does nothing else is the simplest reliable choice.

## How a transcript happens

1. **`enqueue`** registers the job and makes the service a `dataSync` foreground service. Jobs run one at a time behind a lock, because the speech model already uses up to four cores.
2. **`ModelStore.ensure`** downloads any missing model files to private storage. Each file downloads to a `.part` name and is renamed only when complete, so a dropped connection never leaves a half file that looks valid.
3. **`PcmDecoder.decode`** reads the `.m4a` and passes 16 kHz mono audio to the transcriber in small blocks. A whole hour of audio is never held in memory.
4. **`Transcriber.accept`** feeds the VAD in 512-sample steps. Each time the VAD completes a stretch of speech, Whisper transcribes it and the result becomes a `Segment` with a start time. This is how the app gets timestamps and stays within Whisper's 30-second limit; stretches are capped at 20 seconds.
5. **`onTranscribed`** saves the segments into the `Recording`. If the job failed, the reason is saved and shown with a retry button.

Recordings store only three transcript states: none, done, failed. "Running" is kept in `GrabberState.jobs`, in memory. If Android kills the app mid-transcript, nothing is left stuck in a "running" state on disk.

## Design decisions and their trade-offs

| Decision | Why | Cost |
|---|---|---|
| Record at 48 kHz stereo AAC, 128 kbps | Matches what phones play; small files; plays everywhere. | The speech model needs 16 kHz mono, so the file is decoded and resampled before transcription. |
| Transcribe from the saved file | One code path serves both auto-transcribe and "Transcribe again". | Decoding costs a little time per transcript. |
| Simple averaging resampler | Dividing 48 kHz by three is exact, and averaging is a good enough filter for speech. | Not studio quality. It is never used for the saved audio, only for the model's input. |
| VAD before Whisper | Timestamps, bounded memory, music and silence skipped. | Speech under loud music can be missed. |
| English as the default language | Auto-detect guesses wrong on short clips and accented English. | Other languages need a change in Settings or "Transcribe again". |
| Models downloaded on first use | Keeps the APK small and lets the user pick a quality level. | The first transcript needs internet and takes longer. |
| JSON files, not a database | A few hundred small records at most; nothing to migrate. | The whole list is loaded at start. |
| One service for both jobs | A recording can hand over to its transcript without Android refusing a second background start. | The service has to track which work types are active (`enterForeground`, `settle`). |
| sherpa-onnx pinned by version and hash | The build cannot silently pick up a changed library. | Upgrading means updating two lines in `gradle.properties`. |

## Android rules that shape the code

- **The capture prompt appears every time.** Android issues a single-use permission. There is no setting to remember it.
- **`RECORD_AUDIO` is required** even though the microphone is never opened. Android ties playback capture to that permission.
- **Apps can refuse capture.** A refusing app produces silence, not an error. That is why the app watches for silence and says so.
- **Locking the phone can end the capture** on recent Android versions. The service treats that as "stop and save".
- **Foreground service types are checked.** Starting the wrong type, or redeeming the capture permission before the service is in the foreground, crashes the app. Keep the order in `startRecording`.
- **Files in `Music/` go through MediaStore.** The app can read, rename and delete the files it created without any storage permission. After a reinstall it no longer owns the old files; they stay in the Music folder but leave the app's list.

## Changing things safely

| You want to | Do this |
|---|---|
| Add a language or model, or move a download address | Edit `models.json`. The build checks every address. |
| Change wording on screen | Edit the Compose file for that screen. |
| Change audio quality | Edit `CaptureFormat` in `PlaybackCapture.kt`. Keep 48 kHz unless you also review the resampler. |
| Upgrade the speech engine | Change `sherpaOnnxVersion`, clear `sherpaOnnxSha256`, build once, copy the hash the build prints into `gradle.properties`. |
| Add logic that needs no phone | Put it in a file without Android imports and add a test to `CoreLogicTest`. |

## Testing

- **Automatic:** `./gradlew testReleaseUnitTest` covers the audio maths, naming, formatting, JSON storage and the model catalogue. CI also checks that every model download address still works and that the app compiles.
- **On a phone, by hand:** capture and transcription cannot be tested in CI. After any change to `service/`, `audio/` or `transcribe/`, check on a real phone:
  1. Record a reel for 20 seconds; the meter moves; the file appears in Music › AudioGrabber and plays.
  2. The transcript arrives and timestamps play from the right place.
  3. Record with nothing playing; the silence warning appears.
  4. Start and stop from the quick-settings tile and from the notification.
  5. A recording under 3 seconds is not kept.
  6. Turn on flight mode with no model downloaded; transcription fails with a clear message and **Try again** works once back online.

## Build and release

`.github/workflows/build.yml` runs on every push: check model addresses, run tests, build the APK, and on `main` publish it as the **Latest build** release. The phone always downloads from that one release.

Updates only install over the existing app when both are signed with the same key. `scripts/setup_signing.sh` creates that key once and stores it as two GitHub secrets (`AG_KEYSTORE_B64`, `AG_KEYSTORE_PASSWORD`). The key is never committed. Without the secrets the build still works but uses a throwaway key, so each update needs an uninstall first, which also removes the app's transcripts (the audio files stay).
