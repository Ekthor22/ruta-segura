package cl.ekthor.rutasegura;

import android.Manifest;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import com.google.android.gms.location.Geofence;
import com.google.android.gms.location.GeofenceStatusCodes;
import com.google.android.gms.location.GeofencingClient;
import com.google.android.gms.location.GeofencingEvent;
import com.google.android.gms.location.GeofencingRequest;
import com.google.android.gms.location.LocationServices;

import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * Ruta Segura Go: geocerca alrededor de Casa. Al salir del perímetro, según el modo elegido:
 *   OFF  = no hace nada
 *   ASK  = pregunta "¿Deseas activar Ruta Segura Go?" (jóvenes y adultos autónomos)
 *   AUTO = activa sola el seguimiento y avisa a los tutores (niños, adultos mayores con demencia)
 * En AUTO, si sale en horario nocturno (por defecto 22:00–07:00) el aviso a tutores es URGENTE.
 * La geocerca la vigila el sistema (Google Play services): funciona con la app cerrada y gasta poca batería.
 */
public class HomeFence extends BroadcastReceiver {

    static final String OFF = "OFF", ASK = "ASK", AUTO = "AUTO";
    static final String[] MODES = {OFF, ASK, AUTO};
    static final String[] LABELS = {"Apagado", "Preguntar", "Automático"};

    static final String A_FENCE = "cl.ekthor.rutasegura.HOME_FENCE";
    static final String A_DISMISS = "cl.ekthor.rutasegura.HOME_FENCE_DISMISS";
    private static final String FENCE_ID = "casa";
    static final int ID_ASK = 6;
    /** Marca del viaje iniciado automáticamente por la geocerca (termina solo al volver a casa). */
    static final String T_AUTO = "t_autoFence";

    static String mode(Context c) { return Store.s(c, Store.C_FENCE_MODE, OFF); }
    static int radius(Context c) { return Store.i(c, Store.C_FENCE_M, 150); }
    static int nightFrom(Context c) { return Store.i(c, Store.C_NIGHT_FROM, 22); }
    static int nightTo(Context c) { return Store.i(c, Store.C_NIGHT_TO, 7); }
    static boolean nightOn(Context c) { return Store.b(c, Store.C_NIGHT_ON, true); }

    static int modeIndex(Context c) {
        String m = mode(c);
        for (int k = 0; k < MODES.length; k++) if (MODES[k].equals(m)) return k;
        return 0;
    }

    static boolean isNight(Context c, long t) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(t);
        int h = cal.get(Calendar.HOUR_OF_DAY), from = nightFrom(c), to = nightTo(c);
        if (from == to) return false;
        return from < to ? (h >= from && h < to) : (h >= from || h < to);
    }

    private static PendingIntent fencePi(Context c) {
        Intent i = new Intent(c, HomeFence.class).setAction(A_FENCE);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        return PendingIntent.getBroadcast(c, 60, i, fl);
    }

    /** Registra (o quita) la geocerca según la configuración. Se llama al guardar, al abrir la app y al reiniciar. */
    @SuppressWarnings("MissingPermission")
    static void sync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        GeofencingClient gc;
        try { gc = LocationServices.getGeofencingClient(c); } catch (Exception e) { return; }
        if (OFF.equals(mode(c)) || !Store.b(c, Store.C_HOME_HAS, false)) {
            try { gc.removeGeofences(Collections.singletonList(FENCE_ID)); } catch (Exception ignored) {}
            return;
        }
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                || !Perms.background(c)) {
            Store.log(c, "Ruta Segura Go: falta ubicación \"Permitir todo el tiempo\" para vigilar la salida de casa.");
            return;
        }
        Geofence g = new Geofence.Builder()
                .setRequestId(FENCE_ID)
                .setCircularRegion(Store.d(c, Store.C_HOME_LAT), Store.d(c, Store.C_HOME_LNG), radius(c))
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT | Geofence.GEOFENCE_TRANSITION_ENTER)
                .setNotificationResponsiveness(30000)
                .build();
        // Sin disparo inicial: si se registra estando fuera de casa no avisa; solo al cruzar el perímetro.
        GeofencingRequest req = new GeofencingRequest.Builder().setInitialTrigger(0).addGeofence(g).build();
        try {
            gc.addGeofences(req, fencePi(c))
                    .addOnSuccessListener(v -> Store.putB(c, Store.C_FENCE_OK, true))
                    .addOnFailureListener(e -> {
                        Store.putB(c, Store.C_FENCE_OK, false);
                        Store.log(c, "Ruta Segura Go: no se pudo activar la geocerca (" + e.getMessage() + ").");
                    });
        } catch (Exception e) {
            Store.log(c, "Ruta Segura Go: " + e.getMessage());
        }
    }

    @Override public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (A_DISMISS.equals(a)) {
            Notif.nm(c).cancel(ID_ASK);
            return;
        }
        if (!A_FENCE.equals(a)) return;
        GeofencingEvent ev = GeofencingEvent.fromIntent(i);
        if (ev == null) return;
        if (ev.hasError()) {
            int code = ev.getErrorCode();
            Store.log(c, "Ruta Segura Go: error de geocerca " + GeofenceStatusCodes.getStatusCodeString(code));
            // Si el usuario apagó y prendió la ubicación, Android borra las geocercas: se vuelven a registrar.
            if (code == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) Store.putB(c, Store.C_FENCE_OK, false);
            return;
        }
        List<Geofence> gs = ev.getTriggeringGeofences();
        if (gs == null) return;
        boolean ours = false;
        for (Geofence g : gs) if (FENCE_ID.equals(g.getRequestId())) ours = true;
        if (!ours) return;
        int tr = ev.getGeofenceTransition();
        if (tr == Geofence.GEOFENCE_TRANSITION_EXIT) onExit(c);
        else if (tr == Geofence.GEOFENCE_TRANSITION_ENTER) onEnter(c);
    }

    // ---- Salida del perímetro de casa ----
    static void onExit(Context c) {
        String m = mode(c);
        if (OFF.equals(m) || !Store.configured(c)) return;
        if (Trip.active(c)) return;   // ya hay una salida en curso
        Notif.channels(c);
        Store.log(c, "Ruta Segura Go: salió del perímetro de casa (" + radius(c) + " m).");
        if (AUTO.equals(m)) startAuto(c);
        else ask(c);
    }

    /** Pregunta al usuario si quiere activar el seguimiento (modo "Preguntar"). */
    static void ask(Context c) {
        Intent open = new Intent(c, MainActivity.class).putExtra("action", "go")
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pOpen = PendingIntent.getActivity(c, 61, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pNo = PendingIntent.getBroadcast(c, 62, new Intent(c, HomeFence.class).setAction(A_DISMISS),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, Notif.CH_INFO)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("Saliste de casa · ¿Deseas activar Ruta Segura Go?")
                .setContentText("Toca para elegir tu destino entre tus lugares frecuentes.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Saliste de casa. Toca para elegir tu destino (colegio, gimnasio, casa de un familiar…) y tus tutores te acompañarán."))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setTimeoutAfter(30 * 60000L)
                .setContentIntent(pOpen)
                .addAction(new Notification.Action.Builder(null, "✅ Activar", pOpen).build())
                .addAction(new Notification.Action.Builder(null, "Ahora no", pNo).build())
                .build();
        Notif.nm(c).notify(ID_ASK, n);
    }

    /** Activa sola la salida (modo "Automático"): niños o adultos mayores que salen sin avisar. */
    static void startAuto(Context c) {
        long now = System.currentTimeMillis();
        boolean night = nightOn(c) && isNight(c, now);
        String type = night ? "Salida nocturna sin aviso" : "Salió de casa";
        Trip.startAuto(c, type, night);
    }

    // ---- Vuelta a casa ----
    static void onEnter(Context c) {
        Notif.nm(c).cancel(ID_ASK);
        if (Trip.active(c) && Store.b(c, T_AUTO, false)) Trip.autoBackHome(c);
    }
}
