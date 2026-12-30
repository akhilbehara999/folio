<p align="center">
  <img src="docs/folio.svg" width="960" alt="folio — Read, review and present on Android">
</p>

<h1 align="center">folio</h1>

<p align="center">
  A document reader for Android 8 and newer.<br>
  Open PDFs, present slides and explore spreadsheets on your phone.
</p>
<p align="center">
  <a href="https://github.com/akhilbehara999/folio/blob/main/releases/1.3.0/folio-1.3.0.apk?raw=true"><strong>Download the APK</strong></a> &nbsp; · &nbsp;
  <a href="https://github.com/akhilbehara999/folio/releases/tag/v1.3.0">Release notes</a> &nbsp; · &nbsp;
  <a href="docs/guide.md">Reader guide</a>
</p>

## Install 1.3.0

| Your device | Download |
| --- | --- |
| First install or upgrading from a release APK | [folio-1.3.0.apk](https://github.com/akhilbehara999/folio/blob/main/releases/1.3.0/folio-1.3.0.apk?raw=true) |
| Already using the 0.6 test build or an update APK | [folio-1.3.0-update.apk](https://github.com/akhilbehara999/folio/blob/main/releases/1.3.0/folio-1.3.0-update.apk?raw=true) |

Open the downloaded file and choose **Install** or **Update**. Both APKs have the same features. The update APK uses the earlier test certificate for compatibility.

> If Android reports a signature conflict, try the other APK. Uninstalling can permanently erase encrypted private copies. Export them first.

## New in 1.3.0

<p align="center">
  <img src="docs/unlock.png" width="260" alt="Unlock private copies with a password">
  &nbsp;&nbsp;
  <img src="docs/private-copies.png" width="260" alt="Private library with search, file filters and controls">
</p>

<p align="center"><sub>Android test screens with sample files</sub></p>

**Saved → Private copies** now opens a file library. Unlock it, tap **Add** to import one or more files, and tap a file to view it privately. Search inside the vault, filter by type or star, and sort by name, size or recency.

- Long-press a file or tap **⋮** to open, star, rename, export, inspect or delete it.
- The lock in the top bar closes the vault immediately. The menu beside it opens password and storage settings.
- Private previews stay out of the regular file history, tabs and search. Exporting creates an unencrypted file at your chosen location.

[Vault guide and recovery](docs/guide.md#private-copies)

## File tools

Open **Files** for three tools that work on your device. Preview the result and save a separate copy. Find encrypted copies under **Saved → Private copies**.

| Tool | What you can do |
| --- | --- |
| **Image resizer** | Enter pixel dimensions, lock the aspect ratio or choose a percentage. |
| **File compressor** | Reduce images, PDFs and supported documents in their original formats. Compare sizes before saving. |
| **Image converter** | Convert between JPG, JPEG, PNG and PDF. Export one PDF page or a folder of numbered images. |

PDF compression turns pages into images, so the copy loses searchable text, links and forms. Some files are already too compact to shrink further. Check the [supported formats and limits](docs/guide.md#file-tools) before processing important files.

## Start reading

Tap **Browse files** or select **folio** from Android’s **Open with** menu. Pinch to zoom, tap **Fit** to reset the view, and use the four-square tools button for controls specific to the open file.

| File type | What you can do |
| --- | --- |
| **PDF** | Scroll vertically, jump to a page, bookmark passages and draw notes. |
| **PowerPoint** · PPTX | Swipe through slides, browse thumbnails, read presenter notes and start timed playback. |
| **Word** · DOCX | View formatted pages, tables and images, or switch to a mobile reading layout. |
| **Spreadsheets** · XLSX, CSV, TSV | Fit columns to the screen, freeze headers, filter rows and copy ranges. |
| **Books and text** · EPUB, TXT, Markdown | Adjust text size, use night mode and resume reading. |
| **Images and archives** | Zoom into photos or inspect the contents of ZIP and supported RAR files. |

### Present with the laser pointer

Open a PPTX file and choose **⋮ → Presentation controls → Laser pointer**. Drag across the slide to point. Lift your finger to resume navigation or press **Back** to exit pointer mode.

Version 1.0.1 fixes a crash when a touch ends or Android cancels it. The launcher also uses an adaptive icon for round, square and themed Android launchers.

## Privacy and compatibility

The reader works without an account and requests no internet permission. Android’s file picker gives access to the documents you choose. Cloud providers, scanning and text recognition may require their own network access or component downloads.

Complex Office layouts can differ from the original. PDF text search and read-aloud require Android 15 or newer. See the [format limits and device requirements](docs/guide.md#device-requirements) for private storage, scanning and optional on-device AI.

## Build from source

Install JDK 17 and Android SDK Platform 35. Open the project in Android Studio or run these commands from the repository root.

```sh
./gradlew testDebugUnitTest lintRelease assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Release signing keys are kept outside the repository.

[Testing guide](docs/guide.md#verification) · [Office viewer dependencies](app/src/main/assets/office/vendor/README.md) · [Manrope font license](app/src/main/assets/Manrope-OFL.txt)
