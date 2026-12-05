# AudioGrabber for Android

Records the audio your phone is playing (reels, videos, anything in a browser) and turns the speech into a timestamped transcript. Recording and transcription both happen on the phone; nothing is uploaded.

This is the phone companion to the Windows AudioGrabber. It shares the idea and the look, not the code.

## Install it on your phone

1. On the phone, open this repository's **Releases** page and pick **Latest build**.
2. Download **AudioGrabber.apk** and open it. Android asks once to allow installs from your browser.
3. Open AudioGrabber.

Every push to `main` rebuilds the APK and replaces that release, so the link never changes.

## Use it

1. Tap the orange button. Allow the audio permission (first time only), then accept Android's capture prompt (every time; Android insists).
2. Switch to your video and play it.
3. Stop from the notification, the app, or the **Record audio** quick-settings tile.

The recording is saved to **Music › AudioGrabber** as an `.m4a`. A transcript starts automatically; the first one downloads the speech model, so do that on Wi-Fi.

Tap a recording to read the transcript, tap a timestamp to play from there, and use the menu to copy, share, rename, re-transcribe or delete.

## What Android does not allow

| Limit | What you see |
|---|---|
| Phone and video calls | Never captured. Android excludes call audio. |
| Apps that opt out of capture | A silent recording. The app warns you after a few seconds of silence. |
| Protected (DRM) streaming | Silent, same as above. |
| The capture prompt | Shown before every recording. It cannot be remembered. |
| Locking the phone | On recent Android versions this ends the capture; the recording is saved up to that point. |

## Settings

| Setting | Choices |
|---|---|
| Transcript quality | Fast (about 105 MB), Balanced (default, about 160 MB), Accurate (about 375 MB). Each downloads its own speech model once. |
| Language spoken | English by default. Auto-detect is available but can guess wrong on short clips. |
| Transcribe automatically | On by default. Turn it off to transcribe only when you tap **Transcribe**. |

## Build it yourself

```
./gradlew testReleaseUnitTest assembleRelease
```

Needs JDK 17 and the Android SDK. The build downloads the speech engine (sherpa-onnx) by itself. The APK lands in `app/build/outputs/apk/release/`.

To let new builds install over the old one, run `scripts/setup_signing.sh` once. It creates a signing key and stores it as GitHub secrets; without it each build uses a throwaway key and you must uninstall before updating.

## More

- [docs/INTERN_GUIDE.md](docs/INTERN_GUIDE.md) explains how the code works and why.
- Speech models and languages are listed in [`app/src/main/assets/models.json`](app/src/main/assets/models.json); change them there, not in code.
