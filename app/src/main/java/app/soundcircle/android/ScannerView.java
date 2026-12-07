package app.soundcircle.android;

import android.content.Context;
import android.hardware.Camera;
import android.view.*;
import com.google.zxing.*;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.common.HybridBinarizer;
import java.util.Collections;
import java.util.function.Consumer;

@SuppressWarnings("deprecation")
final class ScannerView extends SurfaceView implements SurfaceHolder.Callback {
    private Camera camera;
    private final Consumer<String> found;
    private final Runnable unavailable;
    private long last;
    private boolean done;

    ScannerView(Context context, Consumer<String> found, Runnable unavailable) {
        super(context);
        this.found = found; this.unavailable = unavailable;
        setContentDescription("Camera pointed at the host QR code");
        getHolder().addCallback(this);
    }

    public void surfaceCreated(SurfaceHolder s) {
        try {
            int id = 0;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) { id = i; break; }
            }
            camera = Camera.open(id);
            Camera.getCameraInfo(id, info);
            camera.setDisplayOrientation(info.orientation);
            Camera.Parameters p = camera.getParameters();
            if (p.getSupportedFocusModes()!=null && p.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            camera.setParameters(p);
            camera.setPreviewDisplay(s);
            camera.setPreviewCallback((data, instance) -> {
                if (done || android.os.SystemClock.elapsedRealtime() - last < 190) return;
                last = android.os.SystemClock.elapsedRealtime();
                Camera.Size size = instance.getParameters().getPreviewSize();
                try {
                    PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(data,size.width,size.height,0,0,size.width,size.height,false);
                    String code = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source)),
                            Collections.singletonMap(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
                    if (code.startsWith("soundcircle://")) { done = true; post(() -> found.accept(code)); }
                } catch (ReaderException ignored) {}
            });
            camera.startPreview();
        } catch (Exception e) { stop(); post(unavailable); }
    }
    public void surfaceChanged(SurfaceHolder s, int f, int w, int h) {}
    public void surfaceDestroyed(SurfaceHolder s) { stop(); }
    void stop() {
        if (camera != null) {
            camera.setPreviewCallback(null); camera.stopPreview(); camera.release(); camera = null;
        }
    }
}
