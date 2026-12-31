<p align="center">
  <img src="docs/folio.svg" width="960" alt="folio — Read, write, listen and watch on Android">
</p>

<p align="center">
  <strong>folio v1</strong> &nbsp; · &nbsp; Android 8.0+ &nbsp; · &nbsp; Native Java &nbsp; · &nbsp; No account required
</p>
<p align="center">
  <a href="https://github.com/akhilbehara999/folio/blob/v1/releases/v1/folio%20v1.apk?raw=true"><strong>Download folio v1.apk</strong></a> &nbsp; · &nbsp;
  <a href="https://github.com/akhilbehara999/folio/releases/tag/v1">Release notes</a> &nbsp; · &nbsp;
  <a href="docs/guide.md">User guide</a> &nbsp; · &nbsp;
  <a href="releases/v1/SHA256SUMS.txt">Checksums</a>
</p>

**folio** brings documents, notes, music and video together on Android. Open a file from your device or cloud provider, pick up a presentation where you stopped, or listen to a queue of tracks while you read.

## Install

| Your device | Signed APK |
| --- | --- |
| First install or an existing release build | [folio v1.apk](https://github.com/akhilbehara999/folio/blob/v1/releases/v1/folio%20v1.apk?raw=true) |
| Earlier test build or a previous update APK | [folio v1-update.apk](https://github.com/akhilbehara999/folio/blob/v1/releases/v1/folio%20v1-update.apk?raw=true) |

Open the downloaded APK and choose **Install** or **Update**. Both builds contain the same features. The second uses the earlier test certificate to preserve its upgrade path. Android identifies v1 as build 16, which updates build 15 (1.4.0).

> **Keep your current installation.** If Android reports a signature conflict, try the other APK. Clearing storage or uninstalling can permanently erase notes, private files and vault keys.

## Music and video

<img align="right" width="170" src="docs/music.png" alt="Music controls in the folio Android test screen">

From **Files**, open **Music** or **Videos**. Choose one file or select several to build a queue. You can also use **Home → Browse files** or Android’s **Open with** menu.

| Music | Video |
| --- | --- |
| Embedded artwork and an adaptive color background | Full-screen playback with controls that fade away |
| Play, pause, scrub, shuffle and repeat one | Tap to reveal controls and double-tap either side to skip ten seconds |
| Adjust speed, volume and queue position | Switch between fit and fill, rotate and adjust speed |
| Background audio and Android media controls | Pause when leaving the player and resume saved positions |

The **⋮** menu beside a recent track or video includes **Play**, **Rename**, **Share**, **File details** and **Remove from history**. Rename changes the actual document and requires a writable provider. Removing a history entry leaves the source intact.

Common audio formats include MP3, AAC, M4A, WAV, FLAC, Ogg and Opus. Common video containers include MP4, WebM, MKV and 3GP. Playback depends on the streams inside the file and the codecs available on your Android device. See the [playback guide](docs/guide.md#music-and-video) for limits.

<br clear="right">

## Documents and reading

| Open | What you can do |
| --- | --- |
| **PDF** | Scroll vertically, zoom, bookmark pages and draw annotations. |
| **Word** · DOCX | View formatted pages, tables and images or switch to a mobile reading layout. |
| **PowerPoint** · PPTX | Browse slides, read presenter notes, start timed playback and point with the laser tool. |
| **Sheets** · XLSX, CSV, TSV | Fit columns to the screen, freeze headers, filter rows and copy ranges. |
| **Books and text** · EPUB, TXT, Markdown | Adjust text size, use night reading and resume a chapter. |
| **Images and archives** | Zoom into photos, browse CBZ or list the contents of ZIP and supported RAR archives. |

Complex Office documents can render differently from the original. PDF search and read-aloud require Android 15 or newer. [Full preview matrix](docs/guide.md#supported-previews)

## Notes and file tools

- **Notes** — Write with headings, lists, tasks, quotes, code and dividers. Move blocks, pin a note, search its text or export Markdown.
- **Private copies** — Use a four-digit PIN and a separate recovery answer. Create encrypted notes or choose **Copy to private** or **Move to private** for existing notes.
- **Image resizer** — Enter dimensions, keep the aspect ratio or scale by a percentage.
- **Image converter** — Convert still images to JPG, PNG or PDF and export PDF pages as images.
- **File compressor** — Save smaller copies of supported images, PDFs, Office files, EPUB, CBZ and JSON. PDF compression flattens text and forms into images.
- **Batch processing** — Apply one operation to several inputs, select an output folder and review the result for each file.

[File tools and limits](docs/guide.md#file-tools) · [Notes](docs/guide.md#notes) · [Private storage and recovery](docs/guide.md#private-copies)

## Privacy

folio uses Android’s system picker to access files you select. It requests no internet permission or broad storage access. Cloud providers, scanning and optional language features may use their own services. Regular notes and recent items are stored locally. Media playback can show titles and artwork on Android’s lock screen.

Private copies use encrypted storage backed by Android Keystore. Each private file is limited to 12 MiB. Keep independent backups and choose a recovery answer others cannot guess. Exported copies are readable outside the vault.

## Build and test

Use JDK 17, Android SDK Platform 35 and the included Gradle wrapper. Open the project in Android Studio or run the following commands from the repository root.

```sh
./gradlew testDebugUnitTest lintRelease
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Release signing keys are kept outside this repository. The test suite uses Robolectric and simulated Android media playback. Device testing is still needed for hardware codecs, audio routing, file providers and Android Keystore.

[Verification guide](docs/guide.md#verification) · [Office viewer dependencies](app/src/main/assets/office/vendor/README.md) · [Manrope font license](app/src/main/assets/Manrope-OFL.txt)
