package cl.ekthor.rutasegura;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Base64;
import android.util.Size;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Locale;

/**
 * Fotos de emergencia (código de coacción): toma varias fotos con la cámara frontal, sin vista previa en pantalla,
 * y las sube al servidor para los tutores (mapa en vivo y Telegram). Sin internet, esperan en el teléfono.
 */
final class PhotoCap {
    private PhotoCap() {}

    static final String T_SEQ = "t_photoSeq";
    static final int SHOTS = 4;
    static final long GAP_MS = 1500;

    static boolean allowed(Context c) {
        return Server.enabled() && c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "photo");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private static String frontCamera(CameraManager cm) throws CameraAccessException {
        String any = null;
        for (String id : cm.getCameraIdList()) {
            Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (f != null && f == CameraCharacteristics.LENS_FACING_FRONT) return id;
            if (any == null) any = id;
        }
        return any;
    }

    /** Tamaño JPEG cercano a 1280×960 (suficiente para reconocer una cara, liviano para subir). */
    private static Size pick(Size[] sizes, int target) {
        Size best = null;
        for (Size s : sizes) {
            int px = s.getWidth() * s.getHeight();
            if (best == null || Math.abs(px - target) < Math.abs(best.getWidth() * best.getHeight() - target)) best = s;
        }
        return best;
    }

    /** Toma las fotos en un hilo propio. Debe llamarse con el servicio en primer plano con tipo cámara. */
    @SuppressWarnings("MissingPermission")
    static void takeAsync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!allowed(c)) return;
        HandlerThread ht = new HandlerThread("rs-camara");
        ht.start();
        final Handler h = new Handler(ht.getLooper());
        h.post(() -> {
            try {
                CameraManager cm = c.getSystemService(CameraManager.class);
                String id = frontCamera(cm);
                if (id == null) { ht.quitSafely(); return; }
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                Integer orient = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
                Size js = pick(map.getOutputSizes(ImageFormat.JPEG), 1280 * 960);
                Size ps = pick(map.getOutputSizes(ImageFormat.YUV_420_888), 320 * 240);
                final ImageReader jpeg = ImageReader.newInstance(js.getWidth(), js.getHeight(), ImageFormat.JPEG, 2);
                // "Vista previa" invisible: deja que la cámara ajuste luz y foco antes de cada foto
                final ImageReader prev = ImageReader.newInstance(ps.getWidth(), ps.getHeight(), ImageFormat.YUV_420_888, 2);
                prev.setOnImageAvailableListener(r -> {
                    Image im = r.acquireLatestImage();
                    if (im != null) im.close();
                }, h);
                jpeg.setOnImageAvailableListener(r -> {
                    Image im = r.acquireNextImage();
                    if (im == null) return;
                    try {
                        java.nio.ByteBuffer buf = im.getPlanes()[0].getBuffer();
                        byte[] b = new byte[buf.remaining()];
                        buf.get(b);
                        save(c, b);
                    } finally {
                        im.close();
                    }
                }, h);
                cm.openCamera(id, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice cd) {
                        try {
                            cd.createCaptureSession(Arrays.asList(prev.getSurface(), jpeg.getSurface()),
                                    new CameraCaptureSession.StateCallback() {
                                        @Override public void onConfigured(CameraCaptureSession s) {
                                            try {
                                                CaptureRequest.Builder pb = cd.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                                pb.addTarget(prev.getSurface());
                                                pb.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                                s.setRepeatingRequest(pb.build(), null, h);
                                                for (int k = 0; k < SHOTS; k++) {
                                                    h.postDelayed(() -> {
                                                        try {
                                                            CaptureRequest.Builder sb = cd.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                                            sb.addTarget(jpeg.getSurface());
                                                            sb.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                                            sb.set(CaptureRequest.JPEG_QUALITY, (byte) 75);
                                                            if (orient != null) sb.set(CaptureRequest.JPEG_ORIENTATION, orient);
                                                            s.capture(sb.build(), null, h);
                                                        } catch (Exception ignored) {}
                                                    }, 1200 + k * GAP_MS);
                                                }
                                                h.postDelayed(() -> {
                                                    try { s.close(); } catch (Exception ignored) {}
                                                    try { cd.close(); } catch (Exception ignored) {}
                                                    jpeg.close();
                                                    prev.close();
                                                    ht.quitSafely();
                                                    uploadPendingAsync(c);
                                                }, 1200 + SHOTS * GAP_MS + 1500);
                                            } catch (Exception e) {
                                                fail(c, cd, ht, e);
                                            }
                                        }

                                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                                            fail(c, cd, ht, null);
                                        }
                                    }, h);
                        } catch (Exception e) {
                            fail(c, cd, ht, e);
                        }
                    }

                    @Override public void onDisconnected(CameraDevice cd) { fail(c, cd, ht, null); }

                    @Override public void onError(CameraDevice cd, int error) { fail(c, cd, ht, new Exception("error " + error)); }
                }, h);
                Store.log(c, "Fotos de emergencia: cámara frontal activada.");
            } catch (Exception e) {
                Store.log(c, "Fotos de emergencia: no se pudo usar la cámara (" + e.getMessage() + ").");
                ht.quitSafely();
            }
        });
    }

    private static void fail(Context c, CameraDevice cd, HandlerThread ht, Exception e) {
        Store.log(c, "Fotos de emergencia: la cámara se cerró" + (e != null ? " (" + e.getMessage() + ")" : "") + ".");
        try { cd.close(); } catch (Exception ignored) {}
        ht.quitSafely();
        uploadPendingAsync(c);
    }

    private static synchronized void save(Context c, byte[] jpg) {
        try {
            int seq = Store.i(c, T_SEQ, 0);
            Store.putI(c, T_SEQ, seq + 1);
            File f = new File(dir(c), String.format(Locale.US, "%s_%04d_%d.jpg",
                    Store.s(c, Server.T_TRIP, "x"), seq, System.currentTimeMillis()));
            try (FileOutputStream out = new FileOutputStream(f)) { out.write(jpg); }
        } catch (Exception e) {
            Store.log(c, "Fotos de emergencia: no se pudo guardar (" + e.getMessage() + ").");
        }
    }

    private static volatile boolean uploading;

    static void uploadPendingAsync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (uploading || !Server.enabled()) return;
        File[] files = dir(c).listFiles((d, n) -> n.endsWith(".jpg"));
        if (files == null || files.length == 0) return;
        uploading = true;
        new Thread(() -> {
            try { upload(c); } finally { uploading = false; }
        }).start();
    }

    private static void upload(Context c) {
        File[] files = dir(c).listFiles((d, n) -> n.endsWith(".jpg"));
        if (files == null) return;
        Arrays.sort(files);
        String current = Store.s(c, Server.T_TRIP, "");
        for (File f : files) {
            String[] p = f.getName().replace(".jpg", "").split("_");
            if (p.length < 3) { //noinspection ResultOfMethodCallIgnored
                f.delete(); continue; }
            String trip = "x".equals(p[0]) ? current : p[0];
            if (trip.isEmpty()) continue;
            try {
                byte[] b = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0, n;
                    while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
                }
                JSONObject body = new JSONObject().put("tripId", trip).put("seq", Integer.parseInt(p[1]))
                        .put("t", Long.parseLong(p[2])).put("data", Base64.encodeToString(b, Base64.NO_WRAP));
                JSONObject r = Server.post(c, "/api/trip/photo", body);
                if (r == null) return;
                int code = r.optInt("_http");
                if (r.optBoolean("ok") || code == 404 || code == 400) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                } else {
                    return;
                }
            } catch (Exception e) {
                return;
            }
        }
    }
}
