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
    private static final long TICK_MS = 20000;

    private Handler handler;
    private LocationManager lm;
    private boolean listening;
    private PowerManager.WakeLock wakeLock;
    private BroadcastReceiver sysRx;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!Trip.active(TrackingService.this)) { stopSelf(); return; }
            try { Trip.onTick(TrackingService.this); } catch (Exception e) { Store.log(TrackingService.this, "Error: " + e); }
            if (!Trip.active(TrackingService.this)) { stopSelf(); return; }
            Notif.updateOngoing(TrackingService.this);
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

    @Override public void onCreate() {
        super.onCreate();
        Notif.channels(this);
        handler = new Handler(Looper.getMainLooper());
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Notification n = Notif.ongoing(this);
            if (Build.VERSION.SDK_INT >= 29) startForeground(Notif.ID_ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            else startForeground(Notif.ID_ONGOING, n);
        } catch (Exception e) {
            Store.log(this, "No se pudo seguir en segundo plano: " + e.getMessage());
            Notif.info(this, "Abre RutaSegura", "Toca aquí para reanudar el seguimiento.", null);
            stopSelf();
            return START_NOT_STICKY;
        }

        String action = intent != null ? intent.getAction() : null;
        if (A_SOS.equals(action)) Trip.sos(this);

        if (!Trip.active(this)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        startListening();
        acquireWakeLock();
        registerSystem();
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
