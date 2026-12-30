package dev.folio.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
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
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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
import static dev.folio.reader.FolioIcon.Kind;

public final class MainActivity extends Activity {
    private static final int INK = 0xFFF4F6FC;
    private static final int MUTED = 0xFFA2ADC1;
    private static final int SURFACE = 0xFF0C1019;
    private static final int LINE = 0x1CFFFFFF;
    private static final int READER_BACKGROUND = 0xFF080B11;
    private static final int WHITE = Color.WHITE;
    private static final int PICK_FILE = 100;
    private static final long MAX_COPY = 192L * 1024 * 1024;
    private static final String PREFS = "library";
    private static final String HISTORY = "history";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout root;
    private FrameLayout viewport;
    private TextView positionLabel;
    private ImageView priorButton;
    private ImageView nextButton;
    private ImageView smallerButton;
    private ImageView largerButton;
    private TextView fitButton;
    private boolean focused;
    private float gridScale = 1;
    private final android.view.animation.Interpolator ease =
            new android.view.animation.PathInterpolator(.2f, .8f, .2f, 1);
    private ImageView playButton;
    private ProgressBar slideProgress;
    private TextView intervalButton;
    private LinearLayout sheetTabs;
    private final Handler playback = new Handler(Looper.getMainLooper());
    private final Runnable advance = this::advanceSlide;
    private boolean playing;
    private boolean started;
    private boolean fitWidth;
    private boolean navigationPending;
    private int slideSeconds;
    private int turnDirection;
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
        getWindow().getDecorView().setSystemUiVisibility(0);
        slideSeconds = preferences().getInt("slide_interval", 5);
        if (state != null && state.getString("uri") != null) {
            open(Uri.parse(state.getString("uri")), state.getInt("position"), false);
            fitWidth = state.getBoolean("fit_width");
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
            state.putBoolean("fit_width", fitWidth);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        scheduleSlide();
    }

    @Override
    protected void onStop() {
        started = false;
        stopSlideshow();
        super.onStop();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (currentUri == null) showHome();
        else if (root != null) {
            root.requestApplyInsets();
            updateIntervalButton();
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
        if (focused) setFocused(false);
        else if (currentUri != null) showHome();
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
        if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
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

        LinearLayout mast = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_folio);
        mast.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView brand = label("Folio", 28, INK, true);
        brand.setPadding(dp(11), 0, 0, 0);
        mast.addView(brand);
        content.addView(mast);
        space(content, 24);

        LinearLayout browse = row();
        browse.setPadding(dp(19), 0, dp(17), 0);
        browse.addView(icon(Kind.FOLDER, 26), new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView browseLabel = label("Browse files", 18, WHITE, true);
        browseLabel.setPadding(dp(14), 0, 0, 0);
        browse.addView(browseLabel, new LinearLayout.LayoutParams(0, -2, 1));
        browse.addView(icon(Kind.NEXT, 20), new LinearLayout.LayoutParams(dp(24), dp(24)));
        glassAction(browse, 22, true, () -> pickFile(Format.UNKNOWN));
        content.addView(browse, new LinearLayout.LayoutParams(-1, dp(72)));
        space(content, 26);
        content.addView(label("File types", 18, INK, true));
        space(content, 14);
        Format[] formats = {Format.PDF, Format.WORD, Format.SLIDES, Format.SHEET,
                Format.BOOK, Format.IMAGE, Format.TEXT, Format.UNKNOWN};
        for (int i = 0; i < formats.length; i += 4) {
            LinearLayout pair = row();
            for (int j = 0; j < 4; j++) {
                LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, dp(78), 1);
                if (j > 0) cell.leftMargin = dp(7);
                pair.addView(formatTile(formats[i + j]), cell);
            }
            content.addView(pair);
            space(content, 9);
        }
        space(content, 17);
        content.addView(label("Recent files", 18, INK, true));
        space(content, 13);
        List<Recent> recent = history();
        if (recent.isEmpty()) {
            TextView empty = label("Files you open will appear here.", 14, MUTED, false);
            empty.setPadding(dp(16), dp(22), dp(16), dp(22));
            empty.setBackground(shape(0xFF161C28, 18, LINE));
            content.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        } else addRecents(content, recent);
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (child instanceof LinearLayout || child instanceof TextView) enter(child, Math.min(180, i * 12));
        }
    }

    private void enter(View view, int delay) {
        view.setAlpha(0);
        view.setTranslationY(dp(14));
        view.animate().setStartDelay(delay).translationY(0).alpha(1).setDuration(320).setInterpolator(ease).start();
    }

    private void addRecents(LinearLayout content, List<Recent> history) {
        for (Recent recent : history) {
            Uri uri = Uri.parse(recent.uri());
            LinearLayout item = row();
            item.setPadding(dp(14), dp(10), dp(3), dp(10));
            ImageView badge = formatIcon(recent.format());
            badge.setBackground(shape((tint(recent.format()) & 0xffffff) | 0x19000000, 12, 0));
            item.addView(badge, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView name = label(recent.name(), 14, INK, true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameSize = new LinearLayout.LayoutParams(0, -2, 1);
            nameSize.leftMargin = dp(10);
            LinearLayout detail = column();
            detail.addView(name);
            space(detail, 3);
            int dot = recent.name().lastIndexOf('.');
            String type = dot < 0 ? recent.format().label : recent.name().substring(dot + 1).toUpperCase(java.util.Locale.ROOT);
            detail.addView(label(type, 11, MUTED, false));
            item.addView(detail, nameSize);
            ImageView menu = iconButton(Kind.MORE, "File options for " + recent.name(), null);
            menu.setOnClickListener(view -> showRecentMenu(view, recent, uri));
            item.addView(menu, new LinearLayout.LayoutParams(dp(48), dp(48)));
            glassAction(item, 14, false, () -> open(uri, 0, false));
            content.addView(item, new LinearLayout.LayoutParams(-1, -2));
            space(content, 7);
        }
    }

    private View formatTile(Format format) {
        LinearLayout tile = column();
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(3), dp(5), dp(3), dp(5));
        tile.addView(formatIcon(format), new LinearLayout.LayoutParams(dp(26), dp(26)));
        space(tile, 7);
        TextView name = label(format == Format.UNKNOWN ? "All files" : format.label, 12, INK, true);
        name.setGravity(Gravity.CENTER);
        tile.addView(name);
        glassAction(tile, 17, false, () -> pickFile(format));
        return tile;
    }

    private int tint(Format format) {
        return switch (format) {
            case PDF -> 0xFFFF8587;
            case WORD -> 0xFF7EB4FF;
            case SLIDES -> 0xFFFFAE70;
            case SHEET -> 0xFF54DCB2;
            case BOOK -> 0xFFC79AFF;
            case IMAGE -> 0xFF64D8F6;
            case TEXT -> 0xFFB7C4DD;
            default -> 0xFFF6D485;
        };
    }

    private ImageView formatIcon(Format format) {
        Kind kind = switch (format) {
            case PDF -> Kind.PDF;
            case WORD -> Kind.WORD;
            case SLIDES -> Kind.SLIDES;
            case SHEET -> Kind.SHEET;
            case BOOK -> Kind.BOOK;
            case IMAGE -> Kind.IMAGE;
            case TEXT -> Kind.TEXT;
            default -> Kind.FOLDER;
        };
        ImageView view = icon(kind, 24);
        view.setColorFilter(tint(format));
        return view;
    }

    private void open(Uri uri, int requestedPosition, boolean remember) {
        discardReader();
        currentUri = uri;
        position = requestedPosition;
        createRoot();
        header("Opening file", false);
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
        header(document.info().name(), true);
        viewport = new FrameLayout(this);
        viewport.setBackgroundColor(READER_BACKGROUND);
        root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));

        if (document.info().format() == Format.SHEET && document.count() > 1) {
            HorizontalScrollView scroller = new HorizontalScrollView(this);
            scroller.setHorizontalScrollBarEnabled(false);
            scroller.setFillViewport(false);
            sheetTabs = row();
            sheetTabs.setPadding(dp(5), dp(3), dp(5), dp(3));
            scroller.addView(sheetTabs, new FrameLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams tabsSize = centered(-2, -2);
            tabsSize.setMargins(dp(12), dp(4), dp(12), 0);
            root.addView(scroller, tabsSize);
            for (int i = 0; i < document.count(); i++) {
                final int index = i;
                TextView tab = label(document.pages().get(i).title(), 13, INK, true);
                tab.setMaxWidth(dp(170));
                tab.setSingleLine(true);
                tab.setEllipsize(TextUtils.TruncateAt.END);
                tab.setGravity(Gravity.CENTER);
                tab.setPadding(dp(13), 0, dp(13), 0);
                tab.setOnClickListener(view -> goTo(index));
                sheetTabs.addView(tab, new LinearLayout.LayoutParams(-2, dp(48)));
            }
        }

        LinearLayout dock = row();
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(7), dp(5), dp(7), dp(8));
        LinearLayout capsule = row();
        capsule.setPadding(dp(3), 0, dp(3), 0);
        capsule.setBackground(glass(28, false));
        capsule.setElevation(dp(5));
        boolean paged = sheetTabs == null && (isOffice() || document.count() > 1);
        if (paged) {
            priorButton = iconButton(Kind.PREVIOUS, "Previous page", () -> move(-1));
            capsule.addView(priorButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else {
            smallerButton = iconButton(Kind.MINUS, "Zoom out", () -> resize(0.8f));
            capsule.addView(smallerButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }

        positionLabel = label("", 13, INK, true);
        positionLabel.setGravity(Gravity.CENTER);
        positionLabel.setSingleLine(true);
        positionLabel.setEllipsize(TextUtils.TruncateAt.END);
        if (paged) positionLabel.setOnClickListener(view -> showPageDialog());
        capsule.addView(positionLabel, new LinearLayout.LayoutParams(dp(59), dp(48)));

        if (isSlides()) {
            playButton = iconButton(Kind.PLAY, "Play slideshow", this::toggleSlideshow);
            playButton.setBackground(glass(24, true));
            capsule.addView(playButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        if (paged) {
            nextButton = iconButton(Kind.NEXT, "Next page", () -> move(1));
            capsule.addView(nextButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else {
            largerButton = iconButton(Kind.PLUS, "Zoom in", () -> resize(1.25f));
            capsule.addView(largerButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        if (isSlides()) {
            LinearLayout playbackDock = column();
            playbackDock.addView(capsule);
            slideProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            LinearLayout.LayoutParams progressSize = new LinearLayout.LayoutParams(-1, dp(4));
            progressSize.setMargins(dp(16), dp(3), dp(16), 0);
            playbackDock.addView(slideProgress, progressSize);
            dock.addView(playbackDock);
        } else {
            dock.addView(capsule);
        }
        fitButton = button("Fit", this::fitScreen);
        fitButton.setContentDescription("Fit to screen");
        fitButton.setCompoundDrawablesWithIntrinsicBounds(new FolioIcon(Kind.FIT, WHITE, dp(17)), null, null, null);
        fitButton.setCompoundDrawablePadding(dp(5));
        fitButton.setPadding(dp(12), 0, dp(12), 0);
        LinearLayout.LayoutParams fitSize = new LinearLayout.LayoutParams(-2, dp(48));
        fitSize.leftMargin = dp(9);
        dock.addView(fitButton, fitSize);
        if (isSlides()) {
            intervalButton = button("", this::showSlideInterval);
            intervalButton.setContentDescription("Slide interval");
            LinearLayout.LayoutParams intervalSize = new LinearLayout.LayoutParams(dp(64), dp(48));
            intervalSize.leftMargin = dp(7);
            dock.addView(intervalButton, intervalSize);
            updateIntervalButton();
        }
        root.addView(dock, new LinearLayout.LayoutParams(-1, -2));
        enter(dock, 65);
        enter(viewport, 0);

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
        Document opened = document;
        Info info = opened.info();
        web = OfficeViewer.create(this, document.file(), info.format() == Format.SLIDES, position,
                this::move, this::updateControls, (index, count) -> {
                    if (document != opened) return;
                    position = index;
                    officeRequested = index;
                    officeCount = count;
                    navigationPending = false;
                    updateControls();
                    scheduleSlide();
                }, () -> {
                    if (document != opened) return;
                    officeRequested = position;
                    navigationPending = false;
                    stopSlideshow();
                    updateControls();
                }, () -> {
                    if (document != opened) return;
                    discardReader();
                    showError(info, "The document renderer stopped. Reopen the file to try again.");
                });
        viewport.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.onTap = () -> { if (focused) setFocused(false); };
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
        if (fitWidth) pageView.setFitWidth(true);
        animatePage(pageView);
        updateControls();
    }

    private void updateControls() {
        if (document == null || positionLabel == null) return;
        int count = pageCount();
        float scale = grid() ? gridScale : pageView != null ? pageView.zoom() : web != null ? web.zoom() : 1f;
        int selected = isOffice() ? officeRequested : position;
        enabled(priorButton, !navigationPending && count > 0 && selected > 0);
        enabled(nextButton, !navigationPending && selected + 1 < count);
        if (priorButton != null && count > 0) {
            positionLabel.setText(getString(R.string.page_counter, position + 1, count));
            String label = isSlides() ? "Go to slide" : "Go to page";
            positionLabel.setContentDescription(label + ", " + (position + 1) + " of " + count);
        } else {
            positionLabel.setText(count > 0 ? getString(R.string.zoom_percent, Math.round(scale * 100)) : "");
        }
        boolean canZoom = count > 0 && (pageView != null || web != null);
        enabled(smallerButton, canZoom && scale > (grid() ? .101f : 1.01f));
        enabled(largerButton, canZoom && scale < 3.99f);
        if (fitButton != null) enabled(fitButton, isSlides() || canZoom);
        if (playButton != null) {
            setIcon(playButton, playing ? Kind.PAUSE : Kind.PLAY, 23);
            playButton.setContentDescription(playing ? "Pause slideshow" : "Play slideshow");
            enabled(playButton, count > 1);
        }
        if (slideProgress != null) {
            slideProgress.setMax(Math.max(1, count));
            slideProgress.setProgress(count > 0 ? position + 1 : 0);
        }
        if (sheetTabs != null) {
            for (int i = 0; i < sheetTabs.getChildCount(); i++) {
                View tab = sheetTabs.getChildAt(i);
                tab.setSelected(i == position);
                tab.setBackground(glass(24, i == position));
                if (i == position) tab.requestRectangleOnScreen(new android.graphics.Rect(0, 0, tab.getWidth(), tab.getHeight()));
            }
        }
    }

    private void showHtml(String html) {
        boolean sheet = grid();
        gridScale = 1;
        ReaderWebView preview = new ReaderWebView(this, sheet, sheet ? ignored -> {} : this::move, this::updateControls);
        if (sheet) {
            preview.getSettings().setSupportZoom(false);
            preview.getSettings().setTextZoom(100);
            preview.setWebChromeClient(new android.webkit.WebChromeClient() {
                @Override public void onReceivedTitle(WebView view, String title) {
                    if (view != web || title == null || !title.startsWith("grid:")) return;
                    try {
                        gridScale = Float.parseFloat(title.substring(5));
                        updateControls();
                    } catch (NumberFormatException ignored) { }
                }
            });
        }
        web = preview;
        web.setBackgroundColor(WHITE);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (!sheet || view != web) return;
                try (java.util.Scanner source = new java.util.Scanner(getResources().openRawResource(R.raw.grid), "UTF-8")) {
                    view.evaluateJavascript(source.useDelimiter("\\A").next(), null);
                }
            }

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
        animatePage(web);
        web.loadDataWithBaseURL(null, """
                <!doctype html><html><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=4">
                <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
                <style>
                body{background:#fff;color:#17243a;font:16px/1.6 sans-serif;margin:22px auto;
                padding:0 18px;max-width:740px;overflow-wrap:anywhere}
                h1,h2,h3{line-height:1.2} p{white-space:pre-wrap}
                pre{white-space:pre-wrap;font:14px/1.6 monospace}
                body.grid{margin:0;padding:0;max-width:none;text-size-adjust:none;-webkit-text-size-adjust:none}
                table{border-collapse:collapse;font:14px/1.45 sans-serif;font-variant-numeric:tabular-nums;
                    width:max-content;transform-origin:0 0;overflow-wrap:normal}
                td{border:1px solid #e3e8f0;padding:10px 13px;min-width:44px;white-space:pre}
                tr:nth-child(even){background:#f7f9fc}
                tr:first-child{background:#e9effa;color:#253b60;font-weight:600}
                blockquote{margin-inline:12px}
                </style></head>
                """ + (sheet ? "<body class=grid>" : "<body>") + html + "</body></html>", "text/html", "UTF-8", null);
    }

    private int pageCount() {
        return document == null ? 0 : isOffice() ? officeCount : document.count();
    }

    private boolean isSlides() {
        return document != null && document.info().format() == Format.SLIDES;
    }

    private void move(int delta) {
        if (document != null) goTo((isOffice() ? officeRequested : position) + delta);
    }

    private void goTo(int requested) {
        if (document == null || requested < 0 || requested >= pageCount()) return;
        int current = isOffice() ? officeRequested : position;
        if (requested == current) return;
        if (isOffice()) {
            if (web == null || navigationPending) return;
            playback.removeCallbacks(advance);
            navigationPending = true;
            officeRequested = requested;
            web.evaluateJavascript("window.folioGoToPage?.(" + requested + ")", null);
            updateControls();
        } else {
            turnDirection = Integer.compare(requested, current);
            position = requested;
            render();
        }
    }

    private void animatePage(View page) {
        if (turnDirection == 0) return;
        page.setTranslationX(dp(19) * turnDirection);
        page.setAlpha(0.82f);
        page.animate().translationX(0).alpha(1f).setDuration(230).setInterpolator(ease).start();
        turnDirection = 0;
    }

    private boolean grid() {
        return document != null && document.info().format() == Format.SHEET;
    }

    private void setFocused(boolean value) {
        focused = value;
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child == viewport) continue;
            child.setVisibility(value ? View.GONE : View.VISIBLE);
            if (!value) enter(child, 0);
        }
        getWindow().getDecorView().setSystemUiVisibility(value ?
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0);
        root.requestApplyInsets();
    }

    private void fitScreen() {
        fitWidth = false;
        if (pageView != null) pageView.setFitWidth(false);
        else if (web != null) {
            if (grid()) {
                web.evaluateJavascript("window.gridZoom?.(0)", null);
                return;
            }
            if (web.zoom() > 1.01f) web.zoomBy(1f / web.zoom());
            if (isOffice()) web.evaluateJavascript("window.folioFit?.(true)", null);
            web.scrollTo(0, isOffice() ? 0 : web.getScrollY());
            if (isSlides()) setFocused(true);
        }
    }

    private void fitToWidth() {
        if (pageView != null) {
            fitWidth = true;
            pageView.setFitWidth(true);
        } else if (web != null && isOffice()) {
            if (web.zoom() > 1.01f) web.zoomBy(1f / web.zoom());
            web.evaluateJavascript("window.folioFit?.(false)", null);
        } else fitScreen();
    }

    private void rotateScreen() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void toggleSlideshow() {
        if (!isSlides() || pageCount() < 2) return;
        if (playing) {
            stopSlideshow();
            return;
        }
        playing = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (officeRequested == pageCount() - 1) goTo(0);
        updateControls();
        scheduleSlide();
    }

    private void scheduleSlide() {
        playback.removeCallbacks(advance);
        if (!playing || !started || navigationPending || !isSlides()) return;
        if (position + 1 >= pageCount()) {
            stopSlideshow();
        } else {
            playback.postDelayed(advance, slideSeconds * 1000L);
        }
    }

    private void advanceSlide() {
        if (playing && started && isSlides() && !navigationPending) move(1);
    }

    private void stopSlideshow() {
        playback.removeCallbacks(advance);
        if (!playing) return;
        playing = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateControls();
    }

    private void updateIntervalButton() {
        if (intervalButton == null) return;
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        intervalButton.setVisibility(landscape && getResources().getConfiguration().screenWidthDp >= 430 ? View.VISIBLE : View.GONE);
        intervalButton.setText(getString(R.string.slide_interval_short, slideSeconds));
    }

    private void showSlideInterval() {
        int[] intervals = {3, 5, 8, 10, 15, 30};
        CharSequence[] labels = new CharSequence[intervals.length];
        int selected = -1;
        for (int i = 0; i < intervals.length; i++) {
            labels[i] = getResources().getQuantityString(R.plurals.slide_seconds, intervals[i], intervals[i]);
            if (intervals[i] == slideSeconds) selected = i;
        }
        new AlertDialog.Builder(this).setTitle("Slide interval")
                .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                    slideSeconds = intervals[index];
                    preferences().edit().putInt("slide_interval", slideSeconds).apply();
                    updateIntervalButton();
                    scheduleSlide();
                    dialog.dismiss();
                }).setNegativeButton("Cancel", null).show();
    }

    private void showPageDialog() {
        int count = pageCount();
        if (count < 2) return;
        EditText entry = new EditText(this);
        entry.setInputType(InputType.TYPE_CLASS_NUMBER);
        entry.setSingleLine(true);
        entry.setText(String.valueOf(position + 1));
        entry.selectAll();
        FrameLayout body = new FrameLayout(this);
        body.setPadding(dp(22), dp(6), dp(22), 0);
        body.addView(entry, new FrameLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(isSlides() ? "Go to slide" : "Go to page")
                .setView(body).setNegativeButton("Cancel", null).setPositiveButton("Go", null).create();
        dialog.show();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        entry.requestFocus();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                int number = Integer.parseInt(entry.getText().toString());
                if (number >= 1 && number <= count) {
                    goTo(number - 1);
                    dialog.dismiss();
                    return;
                }
            } catch (NumberFormatException ignored) {
                // Show a range hint for empty input and out-of-range integers.
            }
            entry.setError(getString(R.string.page_range, count));
        });
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (pageCount() > 1 && (event.getKeyCode() == KeyEvent.KEYCODE_PAGE_DOWN
                || event.getKeyCode() == KeyEvent.KEYCODE_PAGE_UP)) {
            move(keyCode == KeyEvent.KEYCODE_PAGE_DOWN ? 1 : -1);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void resize(float factor) {
        if (web != null && grid()) web.evaluateJavascript("window.gridZoom?.(" + factor + ")", null);
        else if (pageView != null) pageView.zoomBy(factor);
        else if (web != null) {
            float scale = web.zoom();
            float target = Math.max(1f, Math.min(4f, scale * factor));
            if (Math.abs(target - scale) > 0.005f) web.zoomBy(target / scale);
        }
    }

    private void showError(Info info, String message) {
        createRoot();
        header(info.name(), false);
        LinearLayout content = column();
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(26), dp(20), dp(26), dp(20));
        content.addView(label("Unable to preview this file", 22, INK, true));
        TextView description = label(message, 15, MUTED, false);
        description.setGravity(Gravity.CENTER);
        space(content, 8);
        content.addView(description);
        space(content, 18);
        content.addView(button("Browse files", () -> pickFile(Format.UNKNOWN)),
                new LinearLayout.LayoutParams(-1, dp(50)));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void header(String title, boolean fileActions) {
        LinearLayout bar = row();
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        ImageView back = iconButton(Kind.BACK, "Back to library", this::showHome);

        bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView name = label(title, 14, INK, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(4), 0, dp(4), 0);
        bar.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        if (fileActions) {
            if (isSlides()) bar.addView(iconButton(Kind.ROTATE, "Rotate screen", this::rotateScreen),
                    new LinearLayout.LayoutParams(dp(48), dp(48)));
            ImageView more = iconButton(Kind.MORE, "File options", null);

            more.setOnClickListener(this::showFileMenu);
            bar.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showFileMenu(View anchor) {
        if (document == null) return;
        PopupMenu popup = new PopupMenu(this, anchor);
        if (isSlides()) {
            menuAction(popup, playing ? "Pause slideshow" : "Play slideshow", this::toggleSlideshow, pageCount() > 1);
            menuAction(popup, "Slide interval", this::showSlideInterval, true);
        } else {
            if (pageCount() > 1 && sheetTabs == null) menuAction(popup, "Go to page", this::showPageDialog, true);
            menuAction(popup, "Fit to width", this::fitToWidth, pageView != null || web != null);
        }
        if (smallerButton == null) {
            menuAction(popup, "Zoom in", () -> resize(1.25f), pageView != null || web != null);
            menuAction(popup, "Zoom out", () -> resize(0.8f), pageView != null || web != null);
        }
        menuAction(popup, "Rotate screen", this::rotateScreen, true);
        menuAction(popup, "Share file", () -> shareFile(currentUri, document.info().mime()), true);
        menuAction(popup, "File info", () -> showFileInfo(currentUri, document.info().name(), document.info().format()), true);
        popup.show();
    }

    private void showRecentMenu(View anchor, Recent recent, Uri uri) {
        PopupMenu popup = new PopupMenu(this, anchor);
        menuAction(popup, "Share file", () -> shareFile(uri, null), true);
        menuAction(popup, "File info", () -> showFileInfo(uri, recent.name(), recent.format()), true);
        menuAction(popup, "Remove from recent files", () -> {
            List<Recent> rows = history();
            rows.removeIf(row -> row.uri().equals(recent.uri()));
            storeHistory(rows);
            release(uri);
            showHome();
        }, true);
        popup.show();
    }

    private void menuAction(PopupMenu menu, String title, Runnable action, boolean available) {
        menu.getMenu().add(title).setEnabled(available).setOnMenuItemClickListener(item -> {
            action.run();
            return true;
        });
    }

    private void shareFile(Uri uri, String mime) {
        try {
            if (mime == null) mime = getContentResolver().getType(uri);
            Intent share = new Intent(Intent.ACTION_SEND).setType(mime == null ? "application/octet-stream" : mime);
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.setClipData(ClipData.newRawUri("File", uri));
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "Share file"));
        } catch (SecurityException | android.content.ActivityNotFoundException failure) {
            Toast.makeText(this, "This file couldn’t be shared.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showFileInfo(Uri uri, String name, Format format) {
        worker.submit(() -> {
            String size = "";
            try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0) && cursor.getLong(0) >= 0) {
                    size = Formatter.formatShortFileSize(this, cursor.getLong(0));
                }
            } catch (SecurityException | IllegalArgumentException ignored) {
                // A provider may expose a name and format without a size.
            }
            String details = size.isEmpty() ? format.label : format.label + "  ·  " + size;
            runOnUiThread(() -> {
                if (started && !isFinishing() && !isDestroyed()) {
                    new AlertDialog.Builder(this).setTitle("File info").setMessage(name + "\n" + details)
                            .setPositiveButton("Done", null).show();
                }
            });
        });
    }

    private void createRoot() {
        root = column();
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF141D30, SURFACE, 0xFF0D111A});
        root.setBackground(backdrop);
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
        view.setTypeface(getResources().getFont(R.font.manrope));
        view.setFontVariationSettings(bold ? (size >= 18 ? "'wght' 740" : "'wght' 630") : "'wght' 480");
        view.setIncludeFontPadding(false);
        view.setLetterSpacing(size >= 18 ? -0.035f : -0.008f);
        return view;
    }

    private ImageView icon(Kind kind, int size) {
        ImageView view = new ImageView(this);
        setIcon(view, kind, size);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private void setIcon(ImageView view, Kind kind, int size) {
        view.setImageDrawable(new FolioIcon(kind, INK, dp(size)));
        view.setScaleType(ImageView.ScaleType.CENTER);
    }

    private ImageView iconButton(Kind kind, String description, Runnable action) {
        ImageView view = icon(kind, 23);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        view.setContentDescription(description);
        view.setFocusable(true);
        view.setForeground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x36C8D8FF),
                null, shape(WHITE, 24, 0)));
        if (action != null) view.setOnClickListener(ignored -> action.run());
        return view;
    }

    private TextView button(String text, Runnable action) {
        TextView view = label(text, 15, INK, true);
        view.setGravity(Gravity.CENTER);
        glassAction(view, 24, true, action);
        return view;
    }

    private void enabled(View view, boolean enabled) {
        if (view == null) return;
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.36f);
    }

    private LinearLayout.LayoutParams centered(int width, int height) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        return params;
    }

    private void glassAction(View view, int radius, boolean highlighted, Runnable action) {
        view.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x42C8D8FF),
                glass(radius, highlighted), shape(WHITE, radius, 0)));
        android.animation.StateListAnimator press = new android.animation.StateListAnimator();
        for (boolean down : new boolean[]{true, false}) {
            float scale = down ? .96f : 1f;
            press.addState(new int[]{down ? android.R.attr.state_pressed : -android.R.attr.state_pressed},
                    android.animation.ObjectAnimator.ofPropertyValuesHolder(view,
                        android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
                        android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, scale))
                        .setDuration(down ? 90 : 190));
        }
        view.setStateListAnimator(press);
        view.setFocusable(true);
        view.setOnClickListener(ignored -> action.run());
    }

    private GradientDrawable glass(int radius, boolean highlighted) {
        int[] stops = highlighted
                ? new int[]{0xFF357BE8, 0xFF5258D9}
                : new int[]{0xED202838, 0xF0161C29};
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TL_BR, stops);
        glass.setCornerRadius(dp(radius));
        glass.setStroke(1, highlighted ? 0x55FFFFFF : LINE);
        return glass;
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
        storeHistory(rows);
        for (int i = 12; i < rows.size(); i++) release(Uri.parse(rows.get(i).uri()));
    }

    private void storeHistory(List<Recent> rows) {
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
        if (focused) setFocused(false);
        stopSlideshow();
        fitWidth = false;
        navigationPending = false;
        turnDirection = 0;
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
        fitButton = null;
        playButton = null;
        slideProgress = null;
        intervalButton = null;
        sheetTabs = null;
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
