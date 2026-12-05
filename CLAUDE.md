# AudioGrabber for Android

Native Android app (Kotlin, Jetpack Compose) that records the audio the phone is playing and transcribes it on-device. Read `docs/INTERN_GUIDE.md` before changing anything; it explains every part and the Android rules behind them.

## Commands

- Test and build: `./gradlew testReleaseUnitTest assembleRelease` (JDK 17 + Android SDK)
- Check model download addresses: `python3 scripts/check_model_urls.py app/src/main/assets/models.json`
- CI: `.github/workflows/build.yml` runs both on every push and publishes `AudioGrabber.apk` to the `build-latest` release.

## Rules for changes

- Scope is media audio only (reels, videos). Do not add microphone or call recording.
- Audio and transcripts stay on the phone. The only network use is the one-time speech-model download.
- Nothing that varies goes in code: models, download addresses and languages live in `app/src/main/assets/models.json`.
- One way in: every recording starts through `ConsentActivity`; all background work runs in `GrabberService`.
- Logic that needs no phone (maths, naming, text, storage) must stay free of Android classes and be covered in `CoreLogicTest`.
- Keep `docs/INTERN_GUIDE.md` and `README.md` in step with behaviour changes.
- The speech engine version and its hash are pinned in `gradle.properties`. When upgrading, update both.
- Device behaviour cannot be tested in CI. Say so when reporting; list what must be checked on a phone.
