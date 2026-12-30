# Folio Reader

Folio Reader is a native Android file viewer for Android 8.0 and newer. Tap **Browse files** or choose a format from the home screen. You can also choose **Folio Reader** from another app’s **Open with** menu when Android offers it. Recent files stay available when the file provider grants ongoing access.

## Supported previews

| Files | Viewer |
| --- | --- |
| PDF | Rendered pages with navigation and zoom |
| JPG, PNG, WebP, GIF, and other Android-supported images | Image preview with zoom. Image support depends on the Android version. |
| DOCX | Extracted document text |
| XLSX | Tables with sheet navigation and stored cell values |
| PPTX | Extracted text in presentation order |
| EPUB | Readable chapters in book order |
| CSV and TSV | Table preview |
| TXT, Markdown, JSON, XML, and similar files | Plain-text preview |

Office and EPUB previews preserve readable text and basic structure. They omit original layouts, embedded media, and charts. Legacy Office files and encrypted files are unsupported. Previews have size limits, and tables display up to 500 rows and 50 columns.

Folio reads files through Android's document picker and displays them on the device. It requires no account or internet permission.

## Build

Open this folder in Android Studio with Android SDK Platform 35 and JDK 17 or newer. You can also build and lint from a terminal.

```sh
./gradlew assembleDebug lintDebug
```

The installable debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
