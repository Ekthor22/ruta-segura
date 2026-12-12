package cl.ekthor.rutasegura;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * Audio de emergencia (código de coacción): graba el micrófono en trozos de ~10 s y los sube al servidor,
 * donde el tutor los escucha casi en vivo desde el mapa. Si no hay internet, los trozos esperan en el
 * teléfono y se suben apenas vuelve la señal. Corre dentro de TrackingService (servicio en primer plano).
 */
final class AudioRec {

    static final String T_ON = "t_audioOn";      // se pidió grabar en esta salida
    static final String T_SEQ = "t_audioSeq";    // número del siguiente trozo
    static final String T_FROM = "t_audioFrom";  // inicio de la grabación
    static final long CHUNK_MS = 10000;
    static final long MAX_MS = 60 * 60000L;      // tope: 60 min de audio por salida

    private final Context c;
    private final Handler h;
    private MediaRecorder rec;
    private File cur;
    private boolean running;
    private volatile boolean uploading;

    AudioRec(Context ctx, Handler handler) {
        c = ctx.getApplicationContext();
        h = handler;
    }

    static boolean allowed(Context c) {
        return Server.enabled() && c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** Se debe grabar ahora: hay emergencia silenciosa activa y no se pasó del tope. */
    static boolean wanted(Context c) {
        if (!Trip.active(c) || !Store.b(c, T_ON, false) || !Trip.silent(c)) return false;
        long from = Store.l(c, T_FROM, 0);
        return from == 0 || System.currentTimeMillis() - from < MAX_MS;
    }

    boolean running() { return running; }

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "audio");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    private final Runnable rotate = new Runnable() {
        @Override public void run() {
            if (!running) return;
            closeChunk();
            if (wanted(c)) openChunk(); else stop();
            uploadAsync();
            if (running) h.postDelayed(this, CHUNK_MS);
        }
    };

    void start() {
        if (running || !allowed(c)) return;
        if (Store.l(c, T_FROM, 0) == 0) Store.putL(c, T_FROM, System.currentTimeMillis());
        // Trozos que quedaron a medio grabar (servicio cerrado de golpe) no se pueden reproducir: se borran
        File[] parts = dir(c).listFiles((d, n) -> n.endsWith(".part"));
        if (parts != null) for (File f : parts) { //noinspection ResultOfMethodCallIgnored
            f.delete(); }
        running = true;
        if (!openChunk()) { running = false; return; }
        Store.log(c, "Audio de emergencia: grabando para los tutores.");
        h.postDelayed(rotate, CHUNK_MS);
    }

    void stop() {
        if (!running) return;
        running = false;
        h.removeCallbacks(rotate);
        closeChunk();
        uploadAsync();
        Store.log(c, "Audio de emergencia: grabación detenida.");
    }

    @SuppressWarnings("deprecation")
    private boolean openChunk() {
        try {
            int seq = Store.i(c, T_SEQ, 0);
            Store.putI(c, T_SEQ, seq + 1);
            cur = new File(dir(c), String.format(java.util.Locale.US, "%s_%06d_%d.part",
                    Store.s(c, Server.T_TRIP, "x"), seq, System.currentTimeMillis()));
            rec = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(c) : new MediaRecorder();
            rec.setAudioSource(MediaRecorder.AudioSource.MIC);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            rec.setAudioChannels(1);
            rec.setAudioSamplingRate(22050);
            rec.setAudioEncodingBitRate(32000);
            rec.setOutputFile(cur.getAbsolutePath());
            rec.prepare();
            rec.start();
            return true;
        } catch (Exception e) {
            Store.log(c, "Audio de emergencia: no se pudo usar el micrófono (" + e.getMessage() + ").");
            releaseRec();
            if (cur != null) { //noinspection ResultOfMethodCallIgnored
                cur.delete(); }
            cur = null;
            return false;
        }
    }

    private void closeChunk() {
        if (rec == null) return;
        boolean ok = true;
        try { rec.stop(); } catch (Exception e) { ok = false; }   // falla si el trozo quedó vacío
        releaseRec();
        if (cur != null) {
            // Solo el trozo cerrado pasa a .m4a (listo para subir); el que se está grabando sigue como .part
            File done = new File(cur.getParentFile(), cur.getName().replace(".part", ".m4a"));
            //noinspection ResultOfMethodCallIgnored
            if (!ok || !cur.renameTo(done)) cur.delete();
        }
        cur = null;
    }

    private void releaseRec() {
        try { if (rec != null) rec.release(); } catch (Exception ignored) {}
        rec = null;
    }

    /** Sube los trozos pendientes en orden; los que fallan quedan para el siguiente intento. */
    void uploadAsync() {
        if (uploading || !Server.enabled()) return;
        uploading = true;
        new Thread(() -> {
            try { uploadPending(c); } finally { uploading = false; }
        }).start();
    }

    static void uploadPending(Context c) {
        File[] files = dir(c).listFiles((d, n) -> n.endsWith(".m4a"));
        if (files == null || files.length == 0) return;
        Arrays.sort(files);
        String curPrefix = Store.s(c, Server.T_TRIP, "");
        for (File f : files) {
            String[] parts = f.getName().replace(".m4a", "").split("_");
            if (parts.length < 3) { //noinspection ResultOfMethodCallIgnored
                f.delete(); continue; }
            String trip = parts[0];
            if ("x".equals(trip)) trip = curPrefix;
            if (trip.isEmpty()) continue;   // aún sin salida en el servidor: se reintenta luego
            try {
                byte[] data = read(f);
                JSONObject b = new JSONObject().put("tripId", trip).put("seq", Integer.parseInt(parts[1]))
                        .put("t", Long.parseLong(parts[2])).put("mime", "audio/mp4")
                        .put("data", Base64.encodeToString(data, Base64.NO_WRAP));
                JSONObject r = Server.post(c, "/api/trip/audio", b);
                if (r == null) return;                       // sin internet: se reintenta después
                int code = r.optInt("_http");
                if (r.optBoolean("ok") || code == 404 || code == 400 || code == 413) {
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

    private static byte[] read(File f) throws IOException {
        byte[] b = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) break;
                off += n;
            }
        }
        return b;
    }
}
