# Folio

Folio is a native Android file viewer for Android 8.0 and newer. Tap **Browse files** or choose a format from the home screen. You can also choose **Folio** from another app’s **Open with** menu when Android offers it. Recent files stay available when the file provider grants ongoing access.

## Supported previews

| Files | Viewer |
| --- | --- |
| PDF | Rendered pages with navigation and zoom |
| JPG, PNG, WebP, GIF, and other Android-supported images | Image preview with zoom. Image support depends on the Android version. |
| DOCX | Page layout, formatting, tables, images, and headers and footers |
| XLSX | Tables with sheet navigation and stored cell values |
| PPTX | Slide layouts, styles, shapes, images, tables, and supported charts |
| EPUB | Readable chapters in book order |
| CSV and TSV | Table preview |
| TXT, Markdown, JSON, XML, and similar files | Plain-text preview |

Pinch with two fingers to zoom. Swipe left or right at fit size to move between slides, pages, or sections. When zoomed in, drag to pan and use the arrows to change pages.

Use the three-dot menu to rotate the reader, share the original file, or see its information. Paged documents also offer a page jump and fit-to-width controls. Spreadsheet tabs switch sheets. In a presentation, press **Play slideshow** to advance slides at a configurable interval. Rotate the screen for landscape playback, and pause or step through slides from the floating controls.

Word honors page breaks stored by the document editor. Long sections without stored page breaks scroll vertically. Office layout can vary with font availability and advanced features. EPUB uses a text-focused preview. Legacy Office files and encrypted files are unsupported. DOCX and PPTX previews accept files up to 40 MB, with separate limits on expanded content. Spreadsheet previews display up to 500 rows and 50 columns.

Folio reads files through Android's document picker and displays them on the device. It requires no account or internet permission.

## Build

Open this folder in Android Studio with Android SDK Platform 35 and JDK 17 or newer. You can also build and lint from a terminal.

```sh
./gradlew assembleDebug lintDebug
```

The installable debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
