package dev.folio.reader;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipFile;

import static dev.folio.reader.FilePreview.Format;

public final class MainActivity extends Activity {
    private static final int INK = 0xFF17243A;
    private static final int MUTED = 0xFF566477;
    private static final int ACCENT = 0xFF244FC0;
    private static final int SURFACE = 0xFFF6F8FB;
    private static final int LINE = 0xFFE1E7EF;
    private static final int READER_BACKGROUND = 0xFFE9EDF3;
    private static final int WHITE = Color.WHITE;
    private static final int PICK_FILE = 100;
    private static final long MAX_COPY = 192L * 1024 * 1024;
    private static final String PREFS = "library";
    private static final String HISTORY = "history";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout root;
    private FrameLayout viewport;
    private TextView positionLabel;
    private TextView priorButton;
    private TextView nextButton;
    private TextView smallerButton;
    private TextView largerButton;
    private ReaderWebView web;
    private Future<?> operation;
    private Uri currentUri;
    private Document document;
    private int job;
    private int position;
    private ZoomPageView pageView;
    private int officeCount;
    private int officeRequested;

    private record Recent(String uri, String name, Format format) {}
    private record Info(String name, String mime, Format format) {}
    private record Document(Info info, List<FilePreview.Page> pages, File file, Drawable image, int count) {}

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (state != null && state.getString("uri") != null) {
            open(Uri.parse(state.getString("uri")), state.getInt("position"), false);
        } else if (!openIntent(getIntent())) {
            showHome();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openIntent(intent);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (currentUri != null) {
            state.putString("uri", currentUri.toString());
            state.putInt("position", position);
        }
    }

    @Override
    protected void onDestroy() {
        discardReader();
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (currentUri != null) showHome();
        else super.onBackPressed();
    }

    private boolean openIntent(Intent intent) {
        Uri uri = intent.getData();
        if (!Intent.ACTION_VIEW.equals(intent.getAction()) || uri == null || !"content".equals(uri.getScheme())) {
            return false;
        }
        open(uri, 0, true);
        return true;
    }

    private void pickFile(Format format) {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        String[] types = switch (format) {
            case PDF -> new String[]{"application/pdf"};
            case WORD -> new String[]{"application/vnd.openxmlformats-officedocument.wordprocessingml.document"};
            case SHEET -> new String[]{"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "text/csv", "text/tab-separated-values"};
            case SLIDES -> new String[]{"application/vnd.openxmlformats-officedocument.presentationml.presentation"};
            case IMAGE -> new String[]{"image/*"};
            case BOOK -> new String[]{"application/epub+zip"};
            case TEXT -> new String[]{"text/*", "application/json", "application/xml"};
            default -> new String[]{"*/*"};
        };
        picker.setType(types.length == 1 ? types[0] : "*/*");
        if (types.length > 1) picker.putExtra(Intent.EXTRA_MIME_TYPES, types);
        startActivityForResult(picker, PICK_FILE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FILE && result == RESULT_OK && data != null && data.getData() != null) {
            open(data.getData(), 0, true);
        }
    }

    private void showHome() {
        discardReader();
        currentUri = null;
        setIntent(new Intent(this, MainActivity.class));
        createRoot();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        FrameLayout centering = new FrameLayout(this);
        scroll.addView(centering, new ScrollView.LayoutParams(-1, -2));
        LinearLayout content = column();
        content.setPadding(dp(22), dp(21), dp(22), dp(28));
        int available = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(available, dp(700));
        centering.addView(content, new FrameLayout.LayoutParams(width, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        LinearLayout brand = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_folio);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView brandName = label("Folio Reader", 20, INK, true);
        LinearLayout.LayoutParams brandText = new LinearLayout.LayoutParams(-2, -2);
        brandText.leftMargin = dp(11);
        brand.addView(brandName, brandText);
        content.addView(brand);
        space(content, 19);

        LinearLayout hero = column();
        hero.setPadding(dp(20), dp(22), dp(20), dp(19));
        GradientDrawable heroFill = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF162C57, 0xFF1C3D83, 0xFF2854BB});
        heroFill.setCornerRadius(dp(22));
        hero.setBackground(heroFill);
        TextView heading = label("Open a file", 30, WHITE, true);
        heading.setLetterSpacing(-0.025f);
        hero.addView(heading);
        TextView description = label("Read documents, slides, and images on your device.", 14, 0xFFDCE8FF, false);
        description.setLineSpacing(dp(2), 1f);
        hero.addView(description);
        space(hero, 17);
        TextView browse = button("Browse files", 0xFF1C3D83, WHITE, () -> pickFile(Format.UNKNOWN));
        hero.addView(browse, new LinearLayout.LayoutParams(-1, dp(48)));
        content.addView(hero);
        space(content, 22);

        List<Recent> history = history();
        if (!history.isEmpty()) {
            addRecents(content, history);
            space(content, 14);
        }
        content.addView(label("Browse by format", 19, INK, true));
        space(content, 10);
        Format[] formats = {Format.PDF, Format.WORD, Format.SHEET, Format.SLIDES,
                Format.IMAGE, Format.BOOK, Format.TEXT};
        String[] captions = {"PDF", "DOCX", "XLSX, CSV, TSV", "PPTX", "JPG, PNG & more", "EPUB", "TXT, Markdown & more"};
        for (int i = 0; i < formats.length; i += 2) {
            LinearLayout pair = row();
            for (int j = i; j < Math.min(i + 2, formats.length); j++) {
                LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, dp(62), 1);
                if (j == i) cell.rightMargin = dp(5);
                else cell.leftMargin = dp(5);
                pair.addView(formatTile(formats[j], captions[j]), cell);
            }
            if (i + 1 == formats.length) pair.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            content.addView(pair);
            space(content, 8);
        }
    }

    private void addRecents(LinearLayout content, List<Recent> history) {
        content.addView(label("Recent files", 19, INK, true));
        space(content, 10);
        for (Recent recent : history) {
            LinearLayout item = row();
            item.setPadding(dp(12), dp(10), dp(12), dp(10));
            item.addView(mark(recent.format()), new LinearLayout.LayoutParams(dp(36), dp(36)));
            LinearLayout details = column();
            TextView name = label(recent.name(), 15, INK, true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            details.addView(name);
            details.addView(label(recent.format().label, 12, MUTED, false));
            LinearLayout.LayoutParams detailsSize = new LinearLayout.LayoutParams(0, -2, 1);
            detailsSize.leftMargin = dp(10);
            item.addView(details, detailsSize);
            item.addView(label("›", 22, MUTED, false));
            clickable(item, WHITE, 16, LINE, () -> open(Uri.parse(recent.uri()), 0, false));
            content.addView(item, new LinearLayout.LayoutParams(-1, -2));
            space(content, 7);
        }
    }

    private View formatTile(Format format, String caption) {
        LinearLayout tile = row();
        tile.setPadding(dp(10), dp(7), dp(7), dp(7));
        tile.addView(mark(format), new LinearLayout.LayoutParams(dp(35), dp(35)));
        LinearLayout text = column();
        text.addView(label(format.label, 14, INK, true));
        TextView detail = label(caption, 11, MUTED, false);
        detail.setMaxLines(2);
        text.addView(detail);
        LinearLayout.LayoutParams details = new LinearLayout.LayoutParams(0, -2, 1);
        details.leftMargin = dp(7);
        tile.addView(text, details);
        clickable(tile, WHITE, 16, LINE, () -> pickFile(format));
        return tile;
    }

    private TextView mark(Format format) {
        String mark = switch (format) {
            case PDF -> "PDF";
            case WORD -> "DOC";
            case SHEET -> "XLS";
            case SLIDES -> "PPT";
            case IMAGE -> "IMG";
            case BOOK -> "EPUB";
            case TEXT -> "TXT";
            case UNKNOWN -> "•";
        };
        TextView view = label(mark, mark.length() > 3 ? 9 : 10, format.ink, true);
        view.setLetterSpacing(0.04f);
        view.setGravity(Gravity.CENTER);
        view.setBackground(shape(format.background, 10, 0));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private void open(Uri uri, int requestedPosition, boolean remember) {
        discardReader();
        currentUri = uri;
        position = requestedPosition;
        createRoot();
        header("Opening file", "");
        FrameLayout loading = new FrameLayout(this);
        root.addView(loading, new LinearLayout.LayoutParams(-1, 0, 1));
        ProgressBar progress = new ProgressBar(this);
        progress.setContentDescription("Opening file");
        loading.addView(progress, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
        int ticket = ++job;
        operation = worker.submit(() -> {
            Info info = new Info("File", null, Format.UNKNOWN);
            try {
                info = describe(uri);
                Document opened = load(uri, info);
                runOnUiThread(() -> {
                    if (ticket != job || isDestroyed()) {
                        delete(opened.file());
                        return;
                    }
                    document = opened;
                    position = isOffice() ? Math.max(0, requestedPosition)
                            : Math.max(0, Math.min(requestedPosition, document.count() - 1));
                    if (remember) persistAccess(uri);
                    addRecent(uri, opened.info());
                    showReader();
                });
            } catch (Exception failure) {
                Info failed = info;
                String message = failure instanceof IOException && failure.getMessage() != null
                        && failed.format() == Format.UNKNOWN
                        ? failure.getMessage() : failureMessage(failure);
                runOnUiThread(() -> {
                    if (ticket == job && !isDestroyed()) showError(failed, message);
                });
            }
        });
    }

    private static String failureMessage(Exception failure) {
        if (failure instanceof SecurityException) return "Access to this file has expired. Browse for it again to reopen it.";
        if (failure instanceof IOException && failure.getMessage() != null
                && (failure.getMessage().contains("preview limit") || failure.getMessage().equals("The file contains no readable pages."))) {
            return failure.getMessage();
        }
        return "Folio couldn’t read this file. It may be damaged, password protected, or in an unsupported format.";
    }

    private Info describe(Uri uri) {
        ContentResolver resolver = getContentResolver();
        String name = null;
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (IllegalArgumentException ignored) {
            // A provider can offer a stream without exposing display metadata.
        }
        if (name == null || name.trim().isEmpty()) name = "Untitled file";
        String mime = resolver.getType(uri);
        return new Info(name, mime, FilePreview.format(name, mime));
    }

    private Document load(Uri uri, Info info) throws Exception {
        Format format = info.format();
        if (format == Format.UNKNOWN) {
            throw new IOException("Open a PDF, DOCX, XLSX, PPTX, CSV, EPUB, text file, or supported image.");
        }
        if (format == Format.IMAGE) return new Document(info, Collections.emptyList(), null, image(uri), 1);
        if (format == Format.TEXT || (format == Format.SHEET && FilePreview.delimited(info.name(), info.mime()))) {
            try (InputStream input = stream(uri)) {
                FilePreview.Page page = format == Format.TEXT ? FilePreview.text(input)
                        : FilePreview.delimited(input, info.name(), info.mime());
                return new Document(info, Collections.singletonList(page), null, null, 1);
            }
        }

        File cached = File.createTempFile("preview-", ".cache", getCacheDir());
        boolean keep = false;
        try {
            boolean office = format == Format.WORD || format == Format.SLIDES;
            copy(uri, cached, office ? OfficeViewer.MAX_FILE : MAX_COPY);
            if (office) {
                OfficeViewer.validate(cached, format == Format.SLIDES);
                keep = true;
                return new Document(info, Collections.emptyList(), cached, null, 0);
            }
            if (format == Format.PDF) {
                try (PdfRenderer renderer = pdf(cached)) {
                    int count = renderer.getPageCount();
                    if (count == 0) throw new IOException("The file contains no readable pages.");
                    keep = true;
                    return new Document(info, Collections.emptyList(), cached, null, count);
                }
            }
            try (ZipFile zip = new ZipFile(cached)) {
                List<FilePreview.Page> pages = FilePreview.officeOrBook(zip, format);
                return new Document(info, pages, null, null, pages.size());
            }
        } finally {
            if (!keep) delete(cached);
        }
    }

    private Drawable image(Uri uri) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
            return ImageDecoder.decodeDrawable(source, (decoder, info, ignored) -> {
                int width = info.getSize().getWidth();
                int height = info.getSize().getHeight();
                float scale = Math.min(1f, 2200f / Math.max(width, height));
                if (scale < 1f) decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                        Math.max(1, Math.round(height * scale)));
            });
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = stream(uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 2200) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        try (InputStream input = stream(uri)) {
            Bitmap bitmap = BitmapFactory.decodeStream(input, null, options);
            if (bitmap == null) throw new IOException("Unsupported image.");
            return new BitmapDrawable(getResources(), bitmap);
        }
    }

    private InputStream stream(Uri uri) throws IOException {
        InputStream stream = getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("The file is unavailable.");
        return stream;
    }

    private void copy(Uri uri, File dest, long limit) throws IOException {
        try (InputStream input = stream(uri); FileOutputStream output = new FileOutputStream(dest)) {
            byte[] buffer = new byte[32768];
            long copied = 0;
            for (int bytes; (bytes = input.read(buffer)) != -1; ) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Preview canceled.");
                copied += bytes;
                if (copied > limit) throw new IOException("This file exceeds the " + (limit / (1024 * 1024)) + " MB preview limit.");
                output.write(buffer, 0, bytes);
            }
        }
    }

    private static PdfRenderer pdf(File file) throws IOException {
        ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            return new PdfRenderer(descriptor);
        } catch (RuntimeException | IOException invalid) {
            descriptor.close();
            throw invalid;
        }
    }

    private boolean isOffice() {
        Format format = document.info().format();
        return format == Format.WORD || format == Format.SLIDES;
    }

    private void showReader() {
        createRoot();
        header(document.info().name(), document.info().format().label);
        viewport = new FrameLayout(this);
        viewport.setBackgroundColor(READER_BACKGROUND);
        root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout controls = row();
        controls.setPadding(dp(12), dp(7), dp(12), dp(7));
        controls.setBackgroundColor(WHITE);
        boolean paged = isOffice() || document.count() > 1;
        if (paged) {
            priorButton = control("‹", "Previous page", () -> move(-1));
            controls.addView(priorButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        positionLabel = label("", 13, INK, true);
        positionLabel.setGravity(Gravity.CENTER);
        positionLabel.setMaxLines(2);
        positionLabel.setEllipsize(TextUtils.TruncateAt.END);
        controls.addView(positionLabel, new LinearLayout.LayoutParams(0, dp(48), 1));
        if (paged) {
            nextButton = control("›", "Next page", () -> move(1));
            controls.addView(nextButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
            View divider = new View(this);
            divider.setBackgroundColor(LINE);
            LinearLayout.LayoutParams dividerSize = new LinearLayout.LayoutParams(dp(1), dp(25));
            dividerSize.setMargins(dp(6), 0, dp(6), 0);
            controls.addView(divider, dividerSize);
        }
        smallerButton = control("−", "Zoom out", () -> resize(0.8f));
        largerButton = control("+", "Zoom in", () -> resize(1.25f));
        controls.addView(smallerButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        controls.addView(largerButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        if (isOffice()) showOffice();
        else render();
    }

    private void render() {
        disposeWeb();
        viewport.removeAllViews();
        pageView = null;
        if (document.image() != null) {
            showVisual(document.image());
        } else if (document.file() != null) {
            renderPdf();
        } else {
            showHtml(document.pages().get(position).html());
        }
        updateControls();
    }

    private void showOffice() {
        officeRequested = position;
        Info info = document.info();
        web = OfficeViewer.create(this, document.file(), info.format() == Format.SLIDES, position,
                this::move, this::updateControls, (index, count) -> {
                    if (document == null || !isOffice()) return;
                    position = index;
                    officeRequested = index;
                    officeCount = count;
                    updateControls();
                }, () -> {
                    officeRequested = position;
                    updateControls();
                }, () -> {
                    if (document == null) return;
                    discardReader();
                    showError(info, "The document renderer stopped. Reopen the file to try again.");
                });
        viewport.addView(web, new FrameLayout.LayoutParams(-1, -1));
        updateControls();
    }

    private void renderPdf() {
        ProgressBar busy = new ProgressBar(this);
        viewport.addView(busy, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        int ticket = ++job;
        if (operation != null) operation.cancel(true);
        File file = document.file();
        int pageNumber = position;
        operation = worker.submit(() -> {
            try (PdfRenderer renderer = pdf(file); PdfRenderer.Page page = renderer.openPage(pageNumber)) {
                float scale = 2100f / Math.max(page.getWidth(), page.getHeight());
                Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(page.getWidth() * scale)),
                        Math.max(1, Math.round(page.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(WHITE);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                runOnUiThread(() -> {
                    if (ticket != job || isDestroyed()) {
                        bitmap.recycle();
                        return;
                    }
                    showVisual(new BitmapDrawable(getResources(), bitmap));
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (ticket == job && !isDestroyed()) {
                        viewport.removeAllViews();
                        TextView message = label("This PDF page couldn’t be displayed.", 15, MUTED, false);
                        message.setGravity(Gravity.CENTER);
                        viewport.addView(message, new FrameLayout.LayoutParams(-1, -1));
                    }
                });
            }
        });
    }

    private void showVisual(Drawable drawable) {
        viewport.removeAllViews();
        String description = document.info().format() == Format.PDF
                ? getString(R.string.pdf_page, position + 1) : document.info().name();
        pageView = new ZoomPageView(this, drawable, description, this::move, this::updateControls);
        viewport.addView(pageView, new FrameLayout.LayoutParams(-1, -1));
        updateControls();
    }

    private void updateControls() {
        if (document == null || positionLabel == null) return;
        int count = isOffice() ? officeCount : document.count();
        float scale = pageView != null ? pageView.zoom() : web != null ? web.zoom() : 1f;
        if (priorButton != null) enabled(priorButton, count > 0 && position > 0);
        if (nextButton != null) enabled(nextButton, position + 1 < count);
        if (count > 1) {
            String title = switch (document.info().format()) {
                case WORD, PDF -> getString(R.string.page_label);
                case SLIDES -> getString(R.string.slide_label);
                default -> document.pages().get(position).title();
            };
            positionLabel.setText(getString(R.string.section_position, title, position + 1, count));
        } else if (pageView != null || web != null && count > 0) {
            positionLabel.setText(getString(R.string.zoom_percent, Math.round(scale * 100)));
        } else {
            positionLabel.setText("");
        }
        boolean canZoom = count > 0 && (pageView != null || web != null);
        enabled(smallerButton, canZoom && scale > 1.01f);
        enabled(largerButton, canZoom && scale < 3.99f);
    }

    private void showHtml(String html) {
        ReaderWebView preview = new ReaderWebView(this, false, this::move, this::updateControls);
        web = preview;
        web.setBackgroundColor(WHITE);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }

            @Override public void onScaleChanged(WebView view, float oldScale, float newScale) {
                preview.updateScale(newScale);
            }

            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Info info = document.info();
                discardReader();
                showError(info, "The document renderer stopped. Reopen the file to try again.");
                return true;
            }
        });
        viewport.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.loadDataWithBaseURL(null, """
                <!doctype html><html><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=4">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
                <style>
                body{background:#fff;color:#17243a;font:16px/1.6 sans-serif;margin:22px auto;
                padding:0 18px;max-width:740px;overflow-wrap:anywhere}
                h1,h2,h3{line-height:1.2} p{white-space:pre-wrap}
                pre{white-space:pre-wrap;font:14px/1.6 monospace}
                table{border-collapse:collapse;font-size:14px;max-width:100%;overflow-wrap:normal}
                td,th{border:1px solid #e1e7ef;padding:7px 10px;min-width:42px;white-space:pre-wrap}
                tr:nth-child(even){background:#f6f8fb} blockquote{margin-inline:12px}
                </style></head><body>
                """ + html + "</body></html>", "text/html", "UTF-8", null);
    }

    private void move(int delta) {
        if (document == null) return;
        if (isOffice()) {
            int requested = officeRequested + delta;
            if (web == null || requested < 0 || requested >= officeCount) return;
            officeRequested = requested;
            web.evaluateJavascript("window.folioGoToPage?.(" + requested + ")", null);
            return;
        }
        int requested = position + delta;
        if (requested < 0 || requested >= document.count()) return;
        position = requested;
        render();
    }

    private void resize(float factor) {
        if (pageView != null) pageView.zoomBy(factor);
        else if (web != null) {
            float scale = web.zoom();
            float target = Math.max(1f, Math.min(4f, scale * factor));
            if (Math.abs(target - scale) > 0.005f) web.zoomBy(target / scale);
        }
    }

    private void showError(Info info, String message) {
        createRoot();
        header(info.name(), info.format().label);
        LinearLayout content = column();
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(26), dp(20), dp(26), dp(20));
        content.addView(label("Unable to preview this file", 22, INK, true));
        TextView description = label(message, 15, MUTED, false);
        description.setGravity(Gravity.CENTER);
        space(content, 8);
        content.addView(description);
        space(content, 18);
        content.addView(button("Browse files", WHITE, ACCENT, () -> pickFile(Format.UNKNOWN)),
                new LinearLayout.LayoutParams(-1, dp(50)));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void header(String title, String subtitle) {
        LinearLayout bar = row();
        bar.setPadding(dp(10), dp(6), dp(16), dp(6));
        bar.setBackgroundColor(WHITE);
        TextView back = control("←", "Back to library", this::showHome);
        bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout content = column();
        TextView name = label(title, 17, INK, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        content.setPadding(dp(10), 0, 0, 0);
        content.addView(name);
        if (!subtitle.isEmpty()) content.addView(label(subtitle, 12, MUTED, false));
        bar.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    private void createRoot() {
        root = column();
        root.setBackgroundColor(SURFACE);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private TextView control(String text, String description, Runnable action) {
        TextView view = button(text, ACCENT, 0xFFF0F4FD, action);
        view.setTextSize(23);
        view.setContentDescription(description);
        return view;
    }

    private TextView button(String text, int ink, int background, Runnable action) {
        TextView view = label(text, 15, ink, true);
        view.setGravity(Gravity.CENTER);
        clickable(view, background, 14, 0, action);
        return view;
    }

    private void enabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.36f);
    }

    private void clickable(View view, int fill, int radius, int border, Runnable action) {
        GradientDrawable background = shape(fill, radius, border);
        view.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x27244FC0),
                background, shape(WHITE, radius, 0)));
        view.setFocusable(true);
        view.setOnClickListener(ignored -> action.run());
    }

    private GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (border != 0) drawable.setStroke(dp(1), border);
        return drawable;
    }

    private void space(LinearLayout parent, int height) {
        parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height)));
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private SharedPreferences preferences() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private List<Recent> history() {
        List<Recent> rows = new ArrayList<>();
        try {
            JSONArray stored = new JSONArray(preferences().getString(HISTORY, "[]"));
            for (int i = 0; i < stored.length(); i++) {
                JSONObject item = stored.getJSONObject(i);
                rows.add(new Recent(item.getString("uri"), item.getString("name"), Format.valueOf(item.getString("format"))));
            }
        } catch (IllegalArgumentException | JSONException ignored) {
            // Read any well-formed entries preceding an invalid one.
        }
        return rows;
    }

    private void addRecent(Uri uri, Info info) {
        boolean persisted = getContentResolver().getPersistedUriPermissions().stream()
                .anyMatch(grant -> grant.isReadPermission() && grant.getUri().equals(uri));
        if (!persisted) return;
        List<Recent> rows = history();
        rows.removeIf(row -> row.uri().equals(uri.toString()));
        rows.add(0, new Recent(uri.toString(), info.name(), info.format()));
        JSONArray stored = new JSONArray();
        for (Recent row : rows.subList(0, Math.min(rows.size(), 12))) {
            JSONObject item = new JSONObject();
            try {
                item.put("uri", row.uri());
                item.put("name", row.name());
                item.put("format", row.format().name());
                stored.put(item);
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
        preferences().edit().putString(HISTORY, stored.toString()).apply();
        for (int i = 12; i < rows.size(); i++) release(Uri.parse(rows.get(i).uri()));
    }

    private void persistAccess(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Some Open with providers grant access only for the current activity.
        }
    }

    private void release(Uri uri) {
        try {
            getContentResolver().releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Access has already been revoked.
        }
    }

    private void discardReader() {
        job++;
        if (operation != null) operation.cancel(true);
        if (document != null) {
            delete(document.file());
        }
        disposeWeb();
        document = null;
        pageView = null;
        officeCount = 0;
        officeRequested = 0;
        viewport = null;
        positionLabel = null;
        priorButton = null;
        nextButton = null;
        smallerButton = null;
        largerButton = null;
    }

    private void disposeWeb() {
        if (web == null) return;
        WebView disposed = web;
        web = null;
        if (disposed.getParent() instanceof FrameLayout parent) parent.removeView(disposed);
        disposed.destroy();
    }

    private static void delete(File file) {
        if (file != null) file.delete();
    }
}
