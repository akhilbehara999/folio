# Folio

Folio is a native Android file viewer for Android 8.0 and newer. Tap **Browse files** or choose a format from the home screen. You can also choose **Folio** from another app’s **Open with** menu when Android offers it. Recent files stay available when the file provider grants ongoing access.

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

PDFs scroll up and down. The PDF arrows move vertically. Tap the page counter to jump and use the menu for bookmarks and nearby thumbnails. Changes to PDF marks stay in Folio. For documents of up to 40 pages, **Print or save marked copy** makes a rasterized copy. PDF text search and read-aloud need Android 15 or newer.

Pinch with two fingers to zoom. Swipe left or right at fit size to move between slides, pages, or sections. When zoomed in, drag to pan and use the arrows to change pages.

Use the three-dot menu to rotate the reader, share the original file, or see its information. Paged documents also offer a page jump and fit-to-width controls. Spreadsheet tabs switch sheets. In a presentation, press **Play slideshow** to advance slides at a configurable interval. Rotate the screen for landscape playback, and pause or step through slides from the floating controls.

Word honors page breaks stored by the document editor. Long sections without stored page breaks scroll vertically. Office layout can vary with font availability and advanced features. EPUB uses a text-focused preview. Legacy Office files and encrypted files are unsupported. DOCX and PPTX previews accept files up to 40 MB, with separate limits on expanded content. Spreadsheet previews support up to 10,000 rows, 256 columns and about 200,000 cells per sheet, subject to XML and preview size limits. Excel formulas use their stored results when available. Uncached expressions can appear as formula text. Folio handles simple leading-zero formats and preserves masks stored as text.

Tap **Fit** to reset a PDF or image to the viewport, fit a Word page, or show a presentation full screen. Tap the slide or press Back to restore controls. On an XLSX, CSV or TSV, **Fit** shows all columns across the screen. Use two fingers or the minus and plus controls to scale the table. Recent files appear directly on the home screen.

The interface uses Manrope under the SIL Open Font License. See [the bundled license](app/src/main/assets/Manrope-OFL.txt).

Folio reads files through Android's document picker and displays them on the device. It requires no account or internet permission.

## Folio 0.6

The three-dot reader menu contains six or seven actions depending on whether persistent access is available. The four-square icon groups specialist controls by file type. Use **PDF tools → Simple PDF viewer** for a native vertical list without web rendering. The same fallback starts automatically if the interactive reader fails. The simple viewer omits markup, night mode and pinch zoom. Reopen the document to return to interactive mode.

The home screen includes recent file sizes when available and progress for unfinished documents. Word reading layout includes a heading index with page text as fallback. PowerPoint presentation controls include a slide filmstrip. Sheets support copying cell ranges using A1 notation.

## Device requirements

- Scan and Latin-script OCR use Google Play services. Initial component downloads may be needed. Voice output uses the Android speech engine.
- Experimental summaries and questions use Gemini Nano on supported devices with an available model. They use up to 5,000 characters from the current page or preview. Check answers against the source.
- **Files → Private copies** uses Android Keystore and strong biometrics on Android 11 and newer. This stores an encrypted copy of up to 12 MB. The original is unchanged. The restore action exports an unencrypted file to a location you choose. Keep the original and remember the extension. Removing the app or changing biometric enrollment can invalidate access.
- Tabs reopen documents from their URI. New windows and split screen depend on the device. Cloud files use Android document providers. File thumbnails depend on the provider.
- Office printing uses the WebView print layout. Word exposes all rendered pages for printing. Pagination and fonts can differ from the original. Archive and OpenDocument previews are limited. Advanced Excel formats and original PowerPoint animations may be missing.

## Build

Open this folder in Android Studio with Android SDK Platform 35 and JDK 17 or newer. You can also build and lint from a terminal.

```sh
./gradlew assembleDebug lintDebug
```

The installable debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
