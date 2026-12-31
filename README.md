<p align="center">
  <img src="docs/folio.svg" width="960" alt="folio — Read, write, listen and watch on Android">
</p>

<p align="center">
  <strong>folio v1</strong> &nbsp; · &nbsp; Android 8.0+ &nbsp; · &nbsp; Native Java &nbsp; · &nbsp; No account required
</p>
<p align="center">
  <a href="https://github.com/akhilbehara999/folio/blob/v1-build19/releases/v1-build19/folio%20v1.apk?raw=true"><strong>Download folio v1.apk</strong></a> &nbsp; · &nbsp;
  <a href="https://github.com/akhilbehara999/folio/releases/tag/v1-build19">Release notes</a> &nbsp; · &nbsp;
  <a href="docs/guide.md">User guide</a> &nbsp; · &nbsp;
  <a href="releases/v1-build19/SHA256SUMS.txt">Checksums</a>
</p>

**folio** brings documents, notes, music and video together on Android. Open a file from your device or cloud provider, pick up a presentation where you stopped, or listen to a queue of tracks while you read.

<p align="center">
  <img src="docs/build17/files.png" width="23%" alt="Files in a two-column grid">
  <img src="docs/build19/music-folders.png" width="23%" alt="Music folder cards with track counts">
  <img src="docs/build19/folders.png" width="23%" alt="Video folders on Android 15">
  <img src="docs/build19/notes.png" width="23%" alt="Notes with pinned checklists and task progress">
</p>

## Install

| Your device | Signed APK |
| --- | --- |
| First install or an existing release build | [folio v1.apk](https://github.com/akhilbehara999/folio/blob/v1-build19/releases/v1-build19/folio%20v1.apk?raw=true) |
| Earlier test build or a previous update APK | [folio v1-update.apk](https://github.com/akhilbehara999/folio/blob/v1-build19/releases/v1-build19/folio%20v1-update.apk?raw=true) |

Open the downloaded APK and choose **Install** or **Update**. Both builds contain the same features. The second uses the earlier test certificate to preserve its upgrade path. Android identifies v1 as build 19, which updates build 18.

> **Keep your current installation.** If Android reports a signature conflict, try the other APK. Clearing storage or uninstalling can permanently erase notes, private files and vault keys.

## Music and video

<img align="right" width="170" src="docs/music.png" alt="Music controls in the folio Android test screen">

Choose **＋ New folder** in Music or Videos. Open a folder or the full library, then tap **⋮ → Move to folder** on a file. Music and video destinations are separate. Android 10 and newer move the original on its current storage volume to `Music/folio/<name>` or `Movies/folio/<name>`. Android may ask for write access. The directory appears on disk with its first file. On Android 8 and 9, assignments exist only inside folio and are cleared with app data.

From **Files**, open **Music** or **Videos**. Grant access to see the audio or video indexed on your device. Both libraries open to your device folders. Tap a folder to see its tracks or videos and start a queue that stays in that folder. Use **Back** to return to your folders or **All music** and **All videos** for the complete lists. Search and sorting apply to the current view. The folder icon opens the system picker for cloud files or a custom queue. You can also use **Home → Browse files** or Android’s **Open with** menu.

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

- **Notes** — Browse pinned and recent notes, check task progress and open private copies with the lock. Write with headings, lists, tasks, quotes, code and dividers. Move blocks, pin a note, search its text or export Markdown.
- **Private copies** — Use a four-digit PIN and a separate recovery answer. Create encrypted notes or choose **Copy to private** or **Move to private** for existing notes.
- **Image resizer** — Enter dimensions, keep the aspect ratio or scale by a percentage.
- **Image converter** — Convert still images to JPG, PNG or PDF and export PDF pages as images.
- **File compressor** — Save smaller copies of supported images, PDFs, Office files, EPUB, CBZ and JSON. PDF compression flattens text and forms into images.
- **Batch processing** — Apply one operation to several inputs, select an output folder and review the result for each file.

[File tools and limits](docs/guide.md#file-tools) · [Notes](docs/guide.md#notes) · [Private storage and recovery](docs/guide.md#private-copies)

## Settings and privacy

Use the gear in the top bar to change the theme, keep the screen awake while reading, manage video resume and automatic queue playback, or review the in-app privacy policy. [Akhil Behara’s portfolio](https://akhil-portfolio-rho.vercel.app/) opens in your browser.

folio requests media access when you open Music or Videos. Android 13 and newer separate audio and video permissions. Earlier versions use the shared storage read permission. Android 14 and newer also support selected video access. You can decline and open individual files instead. folio requests no internet permission. Cloud providers, scanning and optional language features may use their own services. Regular notes and recent items are stored locally. Media playback can show titles and artwork on Android’s lock screen.

Private copies use encrypted storage backed by Android Keystore. Each private file is limited to 12 MiB. Keep independent backups and choose a recovery answer others cannot guess. Exported copies are readable outside the vault.

## Build and test

Use JDK 17, Android SDK Platform 35 and the included Gradle wrapper. Open the project in Android Studio or run the following commands from the repository root.

```sh
./gradlew testDebugUnitTest lintRelease
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Release signing keys are kept outside this repository. The test suite uses Robolectric and simulated Android media playback. Device testing is still needed for hardware codecs, audio routing, file providers and Android Keystore.

[Verification guide](docs/guide.md#verification) · [Office viewer dependencies](app/src/main/assets/office/vendor/README.md) · [Manrope font license](app/src/main/assets/Manrope-OFL.txt)
