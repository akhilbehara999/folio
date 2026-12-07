# Sound Circle

**One track. Every phone.** Sound Circle plays one local music track across Android phones on the same hotspot or Wi-Fi network. It uses no accounts, cloud service, or internet connection for playback.

## Install and try it

Download the signed `Sound-Circle-1.0.0.apk` from **Releases** on an Android 7.0+ device. Android may ask you to allow installation from the app that opened the APK.

1. Turn on the host phone's hotspot, or put all phones on the same Wi-Fi. Guests connect to that network in Android settings.
2. On the host, tap **Host a room → Create room**. Guests open **Join a room**, then scan the host's QR or enter the six-digit room code.
3. On the host, tap **Continue to player**. Select **Sample track**, or choose an audio file up to 30 MB. Tap **Play**. The host can pause, seek, and end the room.
4. Keep the app open on all phones for the first test. There is no support for capturing Spotify, YouTube, or other apps' audio.

## Architecture

- `MainActivity.java`: Android screens, Wi-Fi settings handoff, host and listener workflows.
- `Room.java`: UDP room discovery and a small, versioned TCP protocol. Only the selected track is available to peers who know the room code.
- `Player.java`: native Android playback. Guests buffer the track and estimate their clock offset from round-trip measurements. The host schedules starts slightly in the future, and listeners correct larger drift.
- `ScannerView.java`: local camera QR scanner using ZXing. Camera permission is optional; the room code is the fallback.

This is an early local-network release, not an exact hardware-level audio sync guarantee. Different speakers, Bluetooth, phone power management, and Wi-Fi isolation can affect timing. The first release uses app-private temporary files for audio; those files are cleaned up on leaving the room or relaunching the app. The protocol isn't encrypted; only use it on a trusted local network, and only share audio you're allowed to share. No automatic hotspot toggle, background playback service, iOS, or external streaming.

## Build from source

Use JDK 17, Python 3, `curl`, `zip`, and the Android SDK with Platform 35 and Build Tools 36.0.0. Run in Bash (Linux/WSL):

```bash
export ANDROID_HOME=/path/to/android-sdk
bash scripts/test.sh
bash scripts/build.sh
```

The APK is written to `build/Sound-Circle-1.0.0.apk`. The build script checks the ZXing binary hash before use and generates the included original sample tune locally. For your own build it generates a local signing key unless you set `SIGNING_KEYSTORE`, `SIGNING_PASSWORD_FILE`, and optionally `SIGNING_ALIAS`. Keep signing files out of Git. A local build signed with a different key won't install as an update over the published APK.

## Verification

The local protocol smoke test covers discovery, rejected codes, membership, byte-for-byte audio transfer, scheduled starts, pause, seek, and disconnect. The release APK is signed and verified. Playback alignment, hotspot compatibility, and camera scanning still need a two-phone Android test.
