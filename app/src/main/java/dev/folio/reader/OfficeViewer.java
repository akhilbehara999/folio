package dev.folio.reader;

import android.content.Context;
import android.net.Uri;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Enumeration;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class OfficeViewer {
    static final long MAX_FILE = 40L * 1024 * 1024;
    private static final long MAX_EXPANDED = 140L * 1024 * 1024;
    private static final long MAX_ENTRY = 48L * 1024 * 1024;
    private static final int MAX_ENTRIES = 4000;
    private static final String HOST = "folio.invalid";
    private static final String HOME = "https://" + HOST + "/office/viewer.html";
    static void validate(File file, boolean slides) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            if (zip.size() > MAX_ENTRIES) throw previewLimit();
            String mainPart = slides ? "ppt/presentation.xml" : "word/document.xml";
            ZipEntry main = zip.getEntry(mainPart);
            if (main == null || main.isDirectory()) throw new IOException("Office document has no main part.");
            long expanded = 0;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                long size = entry.getSize();
                if (size < 0 || size > MAX_ENTRY || expanded + size > MAX_EXPANDED) throw previewLimit();
                expanded += size;
            }
        }
    }

    private static IOException previewLimit() {
        return new IOException("This Office file exceeds the preview limit.");
    }

    static ReaderWebView create(Context context, File file, boolean slides, int start,
                                IntConsumer swipe, Runnable zoom, BiConsumer<Integer, Integer> page,
                                Runnable loadError, Runnable rendererError) {
        return create(context,file,null,slides,start,swipe,zoom,page,loadError,rendererError);
    }

    static ReaderWebView create(Context context,File file,byte[] memory,boolean slides,int start,
                                IntConsumer swipe,Runnable zoom,BiConsumer<Integer,Integer> page,
                                Runnable loadError,Runnable rendererError){
        ReaderWebView view = new ReaderWebView(context, true, swipe, zoom);
        if(memory!=null)view.getSettings().setCacheMode(android.webkit.WebSettings.LOAD_NO_CACHE);
        view.setBackgroundColor(0xFF080B11);
        view.setWebViewClient(new WebViewClient() {
            private java.util.List<String> order;
            private synchronized String effect(int index){
                if(memory!=null)return "";
                try(ZipFile zip=new ZipFile(file)){
                    if(order==null)order=FilePreview.slidePaths(zip);
                    return FilePreview.transition(zip,order.get(index));
                }catch(Exception ignored){return "";}
            }

            @Override public boolean shouldOverrideUrlLoading(WebView web, WebResourceRequest request) {
                return true;
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView web, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (!"GET".equals(request.getMethod()) || !"https".equals(uri.getScheme())
                        || !HOST.equals(uri.getHost()) || (uri.getPort() != -1 && uri.getPort() != 443)) {
                    return missing();
                }
                String path = uri.getPath();
                if (path == null) return missing();
                try {
                    if (slides && path.matches("/office/transition/[0-9]{1,6}")) {
                        String name=effect(Integer.parseInt(uri.getLastPathSegment()));
                        return response("text/plain","UTF-8",new ByteArrayInputStream(
                                name.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    }
                    if ("/office/document".equals(path)) {
                        return response("application/octet-stream", null, memory==null?new FileInputStream(file):new ByteArrayInputStream(memory));
                    }
                    String mime = switch (path) {
                        case "/office/viewer.html" -> "text/html";
                        case "/office/viewer.css" -> "text/css";
                        case "/office/viewer.mjs", "/office/vendor/jszip.js", "/office/vendor/docx-preview.js",
                                "/office/vendor/pptx-renderer.mjs" -> "text/javascript";
                        default -> null;
                    };
                    if (mime != null) {
                        return response(mime, "UTF-8", context.getAssets().open(path.substring(1)));
                    }
                } catch (IOException ignored) {
                    return missing();
                }
                return missing();
            }

            @Override public void onScaleChanged(WebView web, float oldScale, float newScale) {
                view.updateScale(newScale);
            }

            @Override public void onReceivedError(WebView web, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) loadError.run();
            }

            @Override public boolean onRenderProcessGone(WebView web, RenderProcessGoneDetail detail) {
                rendererError.run();
                return true;
            }
        });
        view.setWebChromeClient(new WebChromeClient() {
            @Override public void onReceivedTitle(WebView web, String title) {
                if ("folio:error".equals(title)) {
                    loadError.run();
                    return;
                }
                if (title==null || !title.startsWith("folio:")) return;
                String[] fields = title.split(":");
                if (fields.length != 3) return;
                try {
                    int index = Integer.parseInt(fields[1]);
                    int count = Integer.parseInt(fields[2]);
                    if (index >= 0 && index < count) page.accept(index, count);
                } catch (NumberFormatException ignored) {
                    // Ignore titles that do not carry a valid position.
                }
            }
        });
        view.loadUrl(HOME + "?format=" + (slides ? "slides" : "word") + "&page=" + start);
        return view;
    }

    private static WebResourceResponse response(String mime, String encoding, InputStream source) {
        return new WebResourceResponse(mime, encoding, 200, "OK",
                Collections.singletonMap("Cache-Control", "no-store"), source);
    }

    private static WebResourceResponse missing() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private OfficeViewer() {}
}
