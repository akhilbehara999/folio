<p align="center">
  <img src="./sound-circle-banner.svg" alt="Sound Circle · One track. Every phone." width="880">
</p>

# Sound Circle

**Play the same local track on nearby Android phones.** One phone hosts the room, friends join with a QR code or six-digit room code, and the host or a designated listener controls playback for everyone. No account or internet connection is needed once the phones are on the same hotspot or Wi-Fi.

**[↓ Download Android APK](https://github.com/akhilbehara999/sound-circle-downloads/releases/download/v1.1.0/Sound-Circle-1.1.0.apk)** · **[View v1.1.0 release](https://github.com/akhilbehara999/sound-circle-downloads/releases/tag/v1.1.0)** · [All releases](https://github.com/akhilbehara999/sound-circle-downloads/releases)

**Android 7.0+** · **Signed APK** · **v1.1.0 preview**

## Quick start

1. **Connect.** Install the APK on both phones and connect them to the same Wi-Fi or the host phone’s hotspot.
2. **Host and join.** On the first phone, tap **Host a room → Create room**. On the second, tap **Join a room** and scan the host’s QR code or enter its six-digit code.
3. **Play.** On the host phone, tap **Continue to player**, use **Queue & song requests → Play Night Drive sample** or choose a local audio file up to 30 MB, then tap **Play**.

Android may ask you to allow installs from the browser or file manager that opened the APK. Camera permission is only needed for scanning; the room code works without it.

## What’s included

| Feature | How it works |
| --- | --- |
| Local listening rooms | The host starts a room over a shared hotspot or Wi-Fi. |
| QR and code invites | Guests connect to the network in Android settings, then join in the app. |
| Group playback | The host plays, pauses, and seeks. Guests buffer the same file and follow the host’s playback timing. |
| Rooms & playback | Play with the screen off, check per-phone readiness, pause, seek, and hand off controls without moving the hotspot. |
| Queue & playlists | Preload the next song, review guest requests, and save local tracks in named playlists. |
| Speaker setup | Mute or adjust volume on one phone, run a scheduled click test, and try experimental left/right output balance. |
| Room access | Lock the room to new guests while existing listeners can reconnect. |

> **Preview limits:** Update every phone to 1.1.0 before joining the same room. The network protocol tests passed, but screen-off playback, camera scanning, speaker timing, and channel balance still need physical-phone testing. The app doesn’t capture Spotify or YouTube audio, and it doesn’t encrypt traffic on the local network. Use a trusted hotspot or Wi-Fi.

## How it works

Sound Circle is a native Android app written in Java. It uses UDP to discover rooms, TCP to transfer the current and queued audio and playback state, Android’s MediaPlayer for audio, and ZXing for QR codes. The host schedules playback ahead of time; guests estimate the difference between their clock and the host’s clock to follow that schedule.

| Code | Responsibility |
| --- | --- |
| [Android app](app/src/main/java/app/soundcircle/android) | Screens, QR scanning, room hosting, and playback |
| [Build scripts](scripts) | Generate the sample track, build the APK, and sign it |
| [Protocol tests](tests) | Discovery, access, readiness, preloading, requests, speaker cues, and playback delegation |

## Build from source

Use Linux or WSL with JDK 17, Python 3, curl, zip, and the Android SDK (Platform 35 and Build Tools 36.0.0).

```bash
export ANDROID_HOME=/path/to/android-sdk
bash scripts/test.sh
bash scripts/build.sh
```

The APK is created at `build/Sound-Circle-1.1.0.apk`. The script generates a local signing key by default. If you supply `SIGNING_KEYSTORE`, `SIGNING_PASSWORD_FILE`, and optionally `SIGNING_ALIAS`, keep those files out of Git. An APK signed with a different key cannot update the published APK in place.

[Third-party notices](docs/THIRD_PARTY_NOTICES.txt)
