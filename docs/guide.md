# folio

folio is a native Android file viewer for Android 8.0 and newer. Tap **Browse files** or choose a format from the home screen. You can also choose **folio** from another app’s **Open with** menu when Android offers it. Recent files stay available when the file provider grants ongoing access.

## Music and video

Open **Files → Music** or **Files → Videos**. Allow the requested permission to see the device library. Android 13+ asks separately for audio and video, while Android 8–12 uses shared storage read access. On Android 14+ you can grant access to specific videos only. Use **Manage selected videos** to change the selection. Files in private app storage, cloud-only files and files excluded from Android’s media index may not appear.

**Music** and **Videos** start with folder cards. Each card shows a track or video count and a preview of the newest file when Android provides a thumbnail. Search by folder name or tap a folder such as Music, Podcasts, Camera, WhatsApp Video or Download. Inside a folder, search, sorting and playback use only its contents. Returning from the player keeps you in the folder. Use **Back** again for the folder list. Choose **All music** or **All videos** from that list to search across folders. Android’s selected-video permission limits the folders and counts to files you have allowed. Organizing the view does not move or rename files.

Choose **＋ New folder** in Music or Videos. Open a folder or the full library, then tap **⋮ → Move to folder** on a file. Music and video destinations are separate. Android 10 and newer move the original on its current storage volume to `Music/folio/<name>` or `Movies/folio/<name>`. Android may ask for write access. The directory appears on disk with its first file. On Android 8 and 9, assignments exist only inside folio and are cleared with app data.

Search music by name or artist. The sort menu offers newest first, A–Z, recently played and refresh. Tap any card to open the full player and queue the following items in the current view. Use the folder icon to select a custom queue or open cloud files without granting library access. The queue accepts up to 100 items. Each library keeps its own 40 most recently opened items. A file shared temporarily by another app may need to be selected again.

**Music** displays embedded artwork, title and artist when available. Tap the cover or play button to pause or resume. Previous restarts the current track after the first three seconds. Shuffle selects a different track when possible. Repeat loops the current track. The speed control spans 0.5× to 2× where supported. The volume slider controls your device’s media volume. Use **⋮ → Stop playback** to end background playback.

**Videos** pause when the player leaves the screen. Tap the picture to show or hide controls. Double-tap the left or right side to jump ten seconds back or forward. Drag the timeline to seek. **Fit** keeps the whole image visible. **Fill** crops the edges to cover the display. The rotation button switches orientation. Reopening a video resumes near the saved position unless you reached the end.

To rename a file, stop playback, open the corresponding library and tap **⋮ → Rename** beside the file. The extension is preserved. The original file changes name for other apps too. Some read-only or cloud providers do not allow this operation. Use **Remove from history** to hide an item without deleting it.

folio uses Android’s built-in player. MP3, M4A, AAC, FLAC, Ogg, Opus, WAV, MP4, 3GP, WebM and MKV are common choices. MOV, AVI, HEVC, high-resolution video and unusual audio tracks depend on device support. A recognized extension does not guarantee a playable stream. DRM licenses, external subtitles and network streaming are outside this release. Playback is available in the regular media library. Private copies do not expose media to the system player.

## Supported previews

| Files | Viewer |
| --- | --- |
| PDF | Continuous vertical scrolling, zoom, bookmarks, local pen marks and night mode |
| JPG, PNG, WebP, GIF, and other Android-supported images | Image preview with zoom. Image support depends on the Android version. |
| DOCX | Page layout, formatting, tables, images, and headers and footers |
| XLSX | Tables with sheet navigation and stored cell values |
| PPTX | Slide layouts, styles, shapes, images, tables, and supported charts |
| EPUB | Readable chapters in book order |
| CSV and TSV | Table preview with sorting, filtering and frozen headers |
| TXT, Markdown, JSON, XML, and similar files | Text preview with basic Markdown headings and emphasis |
| ZIP and supported RAR versions | Archive contents list only |
| ODT, ODP, ODS, CBZ | Basic text, table or image previews |

PDFs scroll up and down. The PDF arrows move vertically. Tap the page counter to jump and use the menu for bookmarks and nearby thumbnails. Changes to PDF marks stay in folio. For documents of up to 40 pages, **Print or save marked copy** makes a rasterized copy. PDF text search and read-aloud need Android 15 or newer.

Pinch with two fingers to zoom. Swipe left or right at fit size to move between slides, pages, or sections. When zoomed in, drag to pan and use the arrows to change pages.

Use the three-dot menu to rotate the reader, share the original file, or see its information. Use the nearby tools button for additional document controls. Spreadsheet tabs switch sheets. In a presentation, press **Play slideshow** to advance slides at a configurable interval. Rotate the screen for landscape playback, and pause or step through slides from the floating controls.

Word honors page breaks stored by the document editor. Long sections without stored page breaks scroll vertically. Office layout can vary with font availability and advanced features. EPUB uses a text-focused preview. Legacy Office files and encrypted files are unsupported. DOCX and PPTX previews accept files up to 40 MB, with separate limits on expanded content. Spreadsheet previews support up to 10,000 rows, 256 columns and about 200,000 cells per sheet, subject to XML and preview size limits. Excel formulas use their stored results when available. Uncached expressions can appear as formula text. folio handles simple leading-zero formats and preserves masks stored as text.

Tap **Fit** to reset a PDF or image to the viewport, fit a Word page, or show a presentation full screen. Tap the slide or press Back to restore controls. On an XLSX, CSV or TSV, **Fit** shows all columns across the screen. Use two fingers or the minus and plus controls to scale the table. Recent files appear directly on the home screen.

The interface uses Manrope under the SIL Open Font License. See [the bundled license](../app/src/main/assets/Manrope-OFL.txt).

folio displays files on the device using Android’s document picker and optional media library permissions. It requires no account or internet permission.

## Reader controls

The three-dot reader menu contains six or seven actions depending on whether persistent access is available. The four-square icon groups specialist controls by file type. Use **PDF tools → Simple PDF viewer** for a native vertical list without web rendering. The same fallback starts automatically if the interactive reader fails. The simple viewer omits markup, night mode and pinch zoom. Reopen the document to return to interactive mode.

The home screen includes recent file sizes when available and progress for unfinished documents. Word reading layout includes a heading index with page text as fallback. PowerPoint presentation controls include a slide filmstrip. Sheets support copying cell ranges using A1 notation.

## File tools

The **Files** tab creates new copies on your device. Use **Home → Browse files** to read an existing document, and **Saved → Private copies** for PIN-protected storage.

| Tool | Inputs | Output |
| --- | --- | --- |
| Image resizer | Still JPG, JPEG, PNG and WebP | Same format with custom dimensions, aspect lock or 25%, 50%, 75% and 100% presets |
| Image converter | Still JPG, JPEG, PNG and WebP | JPG, JPEG, PNG or a single-page PDF |
| Image converter | Unlocked PDF | One page as JPG, JPEG or PNG, or a folder of numbered images |
| File compressor | Still JPG, JPEG, PNG and WebP | Smaller image with adjustable quality and a limit on the long edge |
| File compressor | Unlocked PDF | Image-based PDF retaining page count and physical page dimensions |
| File compressor | DOCX, PPTX, XLSX, ODT, ODP, ODS, EPUB and CBZ | Same file format with optimized document data and embedded pictures |
| File compressor | UTF-8 JSON | Compact JSON preserving string contents and numeric tokens |

**Save a copy** opens the system save dialog. For all PDF pages, select a writable folder. Compression only offers a result if it is smaller than the input. No extra archive is created. JPEG and JPG are equivalent. JPEG and image-to-PDF use white behind transparent pixels. Re-encoding can discard image metadata, reduce detail or change colors.

PDF compression flattens text, forms, links and signatures. Keep the original for editing, accessibility and verification. Use the highest quality that gives a useful reduction. Text-heavy PDFs and already compressed images may have no smaller result.

Inputs are limited to 160 MiB. Image outputs support up to 16 megapixels, subject to available memory. PDF-to-image exports use up to 200 dpi, 10 megapixels and a 6,000 px long edge per page. PDF compression accepts up to 1,500 pages. Document optimization accepts up to 10,000 entries and 400 MiB of expanded data.

## Batch processing

Choose **Files → Batch processing**, pick a mode and add files. Remove individual inputs with **×**. Use **Choose folder and start** to grant access to a destination. Stay in the tool until the report appears. Each input is processed separately. Stop after the current output to keep completed results. A skipped input does not prevent later files from processing.

Resize uses a common percentage. Conversion produces one PDF per image or one image per PDF page. The format and compression limits above also apply to batches.

## Notes

Choose **Files → Notes → New note**. The lock opens Private copies. Pinned notes appear first, followed by recent notes with checklist progress where applicable. Start typing to save on this device. Scroll the bottom toolbar to insert blocks after the active one. Use **⋮** beside a block to change style, reorder or delete. Undo a deletion before the next structural change. Tap **Done** to save and close. Notes support up to 1,000 blocks and 12 MiB of encoded data.

Regular notes are stored locally in folio, outside the encrypted vault. Search their titles and text in **Notes**. Each note menu offers pinning, Markdown export, deletion and two privacy options. **Copy to private** keeps an independent local version. **Move to private** deletes the local version after the encrypted copy is saved. These copies do not sync.

Use **Private note** or the pencil in **Private copies** to start encrypted. Tap a private note to edit it. Export creates readable Markdown outside the vault. Uninstalling folio or clearing its storage deletes local and private notes.

## Private copies

1. Go to **Saved → Private copies**, create a four-digit PIN and confirm it.
2. Write a custom recovery question. Choose a separate, private answer of at least eight characters and enter it twice. Anyone who knows it can reset your PIN. Avoid public information such as birthdays. The question is visible from the recovery screen. Answers ignore capitalization and surrounding spaces.
3. Unlock with your PIN and tap **Add**. Choose one or more files, up to 12 MiB each. The originals stay in their current locations.
4. Tap a file to open a private preview. Use **Back** to return to the vault. The top lock closes it immediately. PIN settings are in the top **⋮** menu.

The search field filters private filenames and formats. Use **Starred**, **Images** or **Docs** to narrow the list. Tap the sort icon to order by newest, name or size.

Long-press a row or use its **⋮** menu. **Rename** changes the encrypted filename. Keep the correct extension for previews. **Export a copy** writes an unencrypted copy to the destination you select. **Delete** asks for confirmation and permanently removes only the selected vault copy. Originals and previously exported files remain unchanged.

Private previews support common images, PDFs, text, Word, PowerPoint, spreadsheets and EPUB. For formats without a preview, export a copy to use another app. Private previews have their own viewer and do not save reading progress, history or tabs.

Use **Forgot PIN?** and answer your question to choose a new PIN. This preserves access to your existing files. Repeated incorrect attempts trigger a cooldown. If both secrets are lost, the files cannot be recovered. Keep backups outside folio. Clearing app data, losing the device key or uninstalling folio can make recovery impossible.

**Upgrading from password access** — Unlock with your previous password and set a PIN. A PIN has fewer combinations than a long password. Avoid predictable numbers and keep a strong recovery answer.

**Upgrading from biometric access** — Set up the new PIN first. Under **Earlier copies**, each import needs the original Android biometric authorization once. These old files never stored their filenames. Supply the original extension when exporting them. If the old key has been invalidated, use the original documents. New copies need no fingerprint.

The vault encrypts file names and contents with AES-GCM. The PIN and recovery answer each unlock the same random data key through independent salted PBKDF2 envelopes protected by Android Keystore. The vault locks in the background except during an active file picker, which has a two-minute timeout.

## Search and appearance

Tap the magnifying glass on Home, Files or Saved. Combine keywords in any order and filter by Files, Saved, Open tabs or Tools. This searches the folio library and shortcuts. Use **Browse device and cloud** for other locations. Private filenames and file contents are excluded.

Open the **Settings** gear for AMOLED black, Light or System theme. You can keep the screen on while reading, turn video resume and automatic queue playback on or off, and manage permissions in Android settings. The privacy policy explains media access, local data and exports. The portfolio link opens an external browser.

## Device requirements

- Scan and Latin-script OCR use Google Play services. Initial component downloads may be needed. Voice output uses the Android speech engine.
- Experimental summaries and questions use Gemini Nano on supported devices with an available model. They use up to 5,000 characters from the current page or preview. Check answers against the source.
- **Saved → Private copies** supports up to 12 MiB per file and requires Android Keystore. Legacy biometric import requires Android 11 or newer.
- Tabs reopen documents from their URI. New windows and split screen depend on the device. Cloud files use Android document providers. File thumbnails depend on the provider.
- Office printing uses the WebView print layout. Word exposes all rendered pages for printing. Pagination and fonts can differ from the original. Archive and OpenDocument previews are limited. Advanced Excel formats and original PowerPoint animations may be missing.

## Build

Open this folder in Android Studio with Android SDK Platform 35 and JDK 17 or newer. You can also build and lint from a terminal.

```sh
./gradlew testDebugUnitTest assembleRelease bundleRelease lintRelease
```

Release outputs require signing. Use the same certificate for each update to an installed app. The 1.0 update for existing 0.6 testers uses the original test certificate. The separate 1.0 release APK and bundle use a new private key. Do not uninstall to switch certificates without first exporting private copies.

For development, run `./gradlew assembleDebug`. Find the APK at `app/build/outputs/apk/debug/app-debug.apk`.

## Verification

Robolectric runs Android 15 framework tests with synthetic documents. For the PDF tests, PDFBox replaces Android's native page renderer on the host. The tests cover opening files through a provider, local resource responses, PDF fallback, menu size, library navigation, gestures and stored spreadsheet values.

The playback tests use a local test content provider and Robolectric’s simulated media engine. They verify type detection, queue navigation, library history, filename validation, play and pause, and both player screens. They do not decode actual audio or video.

For a device smoke test, select two local tracks, lock the phone and use the Android media controls. Disconnect headphones and check that playback pauses. Test video seeking, rotation, backgrounding, resume and a file with an unsupported codec. Check that rename preserves the extension on a writable provider and reports an error on a read-only provider.

With Python, PyMuPDF, Playwright and Chromium at /usr/bin/chromium, run these from the project root.

```sh
python tests/vertical_pdf.py
python tests/grid.py
python tests/office.py
```

Before distribution, test an upgrade on Android with existing saved documents, rapid page turns, rotation, temporary provider permissions and low memory. Check voice output, password recovery, legacy biometric import, scanner and optional AI on supported hardware.

Version 1.0 introduced cut, fade, push and wipe slide transitions, automatic control hiding during playback, text size and night reading options for text and EPUB, and recovery when the PDF web renderer fails. Transitions respect reduced motion when exposed by the browser.
