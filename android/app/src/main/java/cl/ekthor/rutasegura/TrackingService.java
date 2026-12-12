package cl.ekthor.rutasegura;

import android.Manifest;
import android.app.Notification;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/** Servicio en primer plano: sigue la ubicación con la pantalla apagada y revisa desvíos. */
public class TrackingService extends Service implements LocationListener {

    static final String A_SOS = "cl.ekthor.rutasegura.SOS";
    static final String A_AUDIO = "cl.ekthor.rutasegura.AUDIO";
    private static final long TICK_MS = 20000;

    private Handler handler;
    private LocationManager lm;
    private boolean listening;
    private PowerManager.WakeLock wakeLock;
    private BroadcastReceiver sysRx;
    private AudioRec audio;
    private boolean micFg;     // el servicio tiene permiso de usar el micrófono en segundo plano

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!Trip.active(TrackingService.this)) { stopSelf(); return; }
            try { Trip.onTick(TrackingService.this); } catch (Exception e) { Store.log(TrackingService.this, "Error: " + e); }
            if (!Trip.active(TrackingService.this)) { stopSelf(); return; }
            Notif.updateOngoing(TrackingService.this);
            checkAudio();
            Telegram.pollAsync(TrackingService.this);   // bot propio: responde "ubicación" a los tutores
            Server.tick(TrackingService.this);          // servidor: reporte periódico (aviso si el teléfono se apaga)
            handler.postDelayed(this, TICK_MS);
        }
    };

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, TrackingService.class));
        } catch (Exception e) {
            Store.log(c, "No se pudo iniciar el servicio: " + e.getMessage());
            Notif.info(c, "Abre RutaSegura", "Toca aquí para reanudar el seguimiento.", null);
        }
    }

    /** Código de coacción: grabar audio y tomar fotos. Se llama con la app en pantalla (Android lo exige para el micrófono). */
    static void startAudio(Context c) {
        try {
            c.startForegroundService(new Intent(c, TrackingService.class).setAction(A_AUDIO));
        } catch (Exception e) {
            Store.log(c, "Audio de emergencia: " + e.getMessage());
        }
    }

    /**
     * Pasa a primer plano. Con mic/cam pide también micrófono y cámara (solo se puede con la app en pantalla);
     * si Android no lo permite, prueba solo con micrófono y, si no, sigue solo con ubicación.
     * Devuelve true si quedó con permiso de cámara.
     */
    private boolean goForeground(Notification n, boolean mic, boolean cam) {
        if (Build.VERSION.SDK_INT >= 30 && (mic || cam)) {
            int loc = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
            int m = mic ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0;
            if (cam) {
                try {
                    startForeground(Notif.ID_ONGOING, n, loc | m | ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
                    micFg = mic;
                    return true;
                } catch (Exception e) {
                    Store.log(this, "Fotos de emergencia: Android no permitió la cámara (" + e.getMessage() + ").");
                }
            }
            if (mic) {
                try {
                    startForeground(Notif.ID_ONGOING, n, loc | m);
                    micFg = true;
                    return false;
                } catch (Exception e) {
                    Store.log(this, "Audio de emergencia: Android no permitió el micrófono en segundo plano (" + e.getMessage() + ").");
                }
            }
        }
        micFg = false;
        if (Build.VERSION.SDK_INT >= 29) startForeground(Notif.ID_ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        else startForeground(Notif.ID_ONGOING, n);
        return Build.VERSION.SDK_INT < 30 && cam;
    }

    /** Cada tick: arranca o detiene la grabación según el estado, y sube los trozos pendientes. */
    private void checkAudio() {
        boolean want = AudioRec.wanted(this) && AudioRec.allowed(this);
        if (want && !audio.running() && (micFg || Build.VERSION.SDK_INT < 30)) audio.start();
        else if (!want && audio.running()) audio.stop();
        audio.uploadAsync();
        PhotoCap.uploadPendingAsync(this);
    }

    @Override public void onCreate() {
        super.onCreate();
        Notif.channels(this);
        handler = new Handler(Looper.getMainLooper());
        audio = new AudioRec(this, handler);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        boolean emergency = A_AUDIO.equals(action);
        boolean camOk = false;
        try {
            Notification n = Notif.ongoing(this);
            boolean mic = AudioRec.allowed(this) && (emergency || micFg || AudioRec.wanted(this));
            boolean cam = emergency && PhotoCap.allowed(this);
            camOk = goForeground(n, mic, cam);
        } catch (Exception e) {
            Store.log(this, "No se pudo seguir en segundo plano: " + e.getMessage());
            Notif.info(this, "Abre RutaSegura", "Toca aquí para reanudar el seguimiento.", null);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (A_SOS.equals(action)) Trip.sos(this);

        if (!Trip.active(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        startListening();
        acquireWakeLock();
        registerSystem();
        if (emergency) {
            checkAudio();
            if (camOk) PhotoCap.takeAsync(this);   // fotos con la cámara frontal en el momento del código
        }
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 3000);
        return START_STICKY;
    }

    @SuppressWarnings("MissingPermission")
    private void startListening() {
        if (listening) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Store.log(this, "Sin permiso de ubicación: no se puede seguir la ruta.");
            Notif.info(this, "Falta permiso de ubicación", "Abre RutaSegura y concede la ubicación.", null);
            return;
        }
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                if (lm.getAllProviders().contains(p)) {
                    lm.requestLocationUpdates(p, 10000, 10f, this, Looper.getMainLooper());
                    listening = true;
                }
            } catch (Exception e) {
                Store.log(this, "Proveedor " + p + ": " + e.getMessage());
            }
        }
        Location last = Geo.lastKnown(this);
        if (last != null && System.currentTimeMillis() - last.getTime() < 120000) Trip.onLocation(this, last);
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rutasegura:seguimiento");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(12 * 60 * 60 * 1000L);
        } catch (Exception ignored) {}
    }

    private void registerSystem() {
        if (sysRx != null) return;
        sysRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                String a = i.getAction();
                if (Intent.ACTION_SHUTDOWN.equals(a)) Trip.shutdown(c);
                else if (LocationManager.PROVIDERS_CHANGED_ACTION.equals(a)) checkProviders();
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SHUTDOWN);
        f.addAction(LocationManager.PROVIDERS_CHANGED_ACTION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(sysRx, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(sysRx, f);
    }

    private void checkProviders() {
        boolean gps = false, net = false;
        try { gps = lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Exception ignored) {}
        try { net = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER); } catch (Exception ignored) {}
        if (!gps && !net) Trip.locationOff(this);
        else Trip.locationOn(this);
    }

    // ---- LocationListener (los 4 métodos, para Android 8-10) ----
    @Override public void onLocationChanged(Location location) {
        try { Trip.onLocation(this, location); } catch (Exception e) { Store.log(this, "Error ubicación: " + e); }
    }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) { checkProviders(); }
    @Override public void onProviderDisabled(String provider) { checkProviders(); }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        if (audio != null) audio.stop();
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        listening = false;
        if (sysRx != null) { try { unregisterReceiver(sysRx); } catch (Exception ignored) {} sysRx = null; }
        if (wakeLock != null && wakeLock.isHeld()) { try { wakeLock.release(); } catch (Exception ignored) {} }
        super.onDestroy();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        // Si el usuario desliza la app desde "recientes", el seguimiento sigue.
        if (Trip.active(this)) start(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
