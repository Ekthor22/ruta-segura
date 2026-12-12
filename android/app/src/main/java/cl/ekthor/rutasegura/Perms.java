package cl.ekthor.rutasegura;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/** Permisos necesarios para seguir la ruta en segundo plano y avisar por SMS. */
final class Perms {
    private Perms() {}

    static final int REQ_BASE = 41;
    static final int REQ_BG = 42;
    static final int REQ_MIC = 43;

    static String[] base() {
        List<String> l = new ArrayList<>();
        l.add(Manifest.permission.ACCESS_FINE_LOCATION);
        l.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        l.add(Manifest.permission.SEND_SMS);
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS);
        return l.toArray(new String[0]);
    }

    static boolean granted(Context c, String p) {
        return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean location(Context c) { return granted(c, Manifest.permission.ACCESS_FINE_LOCATION); }
    static boolean sms(Context c) { return !Sms.smsOn(c) || granted(c, Manifest.permission.SEND_SMS); }

    static boolean notifications(Context c) {
        return Build.VERSION.SDK_INT < 33 || granted(c, Manifest.permission.POST_NOTIFICATIONS);
    }

    static boolean background(Context c) {
        return Build.VERSION.SDK_INT < 29 || granted(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION);
    }

    /** Micrófono y cámara: solo hacen falta si hay código de coacción (audio y fotos de emergencia para los tutores). */
    static boolean mic(Context c) {
        return Store.s(c, Store.C_DURESS, "").isEmpty() || !Server.enabled()
                || (granted(c, Manifest.permission.RECORD_AUDIO) && granted(c, Manifest.permission.CAMERA));
    }

    static boolean battery(Context c) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return pm == null || pm.isIgnoringBatteryOptimizations(c.getPackageName());
    }

    static boolean fullScreen(Context c) {
        if (Build.VERSION.SDK_INT < 34) return true;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return nm == null || nm.canUseFullScreenIntent();
    }

    static boolean allBasic(Context c) {
        return location(c) && sms(c) && notifications(c);
    }

    static boolean all(Context c) {
        return allBasic(c) && background(c) && battery(c) && fullScreen(c) && mic(c);
    }

    /** Texto con lo que falta (vacío si está todo). */
    static String missing(Context c) {
        StringBuilder sb = new StringBuilder();
        if (!location(c)) sb.append("• Ubicación precisa\n");
        if (!background(c)) sb.append("• Ubicación \"Permitir todo el tiempo\"\n");
        if (!sms(c)) sb.append("• Enviar SMS (o desactiva SMS y usa solo WhatsApp en Configuración)\n");
        if (!notifications(c)) sb.append("• Notificaciones\n");
        if (!battery(c)) sb.append("• Sin restricción de batería (para que no se cierre)\n");
        if (!fullScreen(c)) sb.append("• Alertas a pantalla completa\n");
        if (!mic(c)) sb.append("• Micrófono y cámara (audio y fotos de emergencia con el código de coacción)\n");
        return sb.toString().trim();
    }

    /** Pide el siguiente permiso que falte, uno a la vez. */
    static void next(Activity a) {
        if (!allBasic(a)) {
            a.requestPermissions(base(), REQ_BASE);
            return;
        }
        if (!background(a)) {
            new AlertDialog.Builder(a)
                    .setTitle("Ubicación en segundo plano")
                    .setMessage("Para seguir tu ruta con la pantalla apagada, en la siguiente pantalla elige " +
                            "\"Permitir todo el tiempo\".")
                    .setPositiveButton("Continuar", (d, w) ->
                            a.requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, REQ_BG))
                    .setNegativeButton("Después", null)
                    .show();
            return;
        }
        if (!mic(a)) {
            new AlertDialog.Builder(a)
                    .setTitle("Audio y fotos de emergencia")
                    .setMessage("Si ingresas tu código de coacción, RutaSegura tomará fotos con la cámara frontal y grabará " +
                            "el audio para que tus tutores vean y escuchen qué está pasando. Permite el micrófono y la cámara " +
                            "en las siguientes pantallas.")
                    .setPositiveButton("Continuar", (d, w) ->
                            a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA}, REQ_MIC))
                    .setNegativeButton("Después", null)
                    .show();
            return;
        }
        if (!battery(a)) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
            } catch (Exception e) {
                a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
            return;
        }
        if (!fullScreen(a) && Build.VERSION.SDK_INT >= 34) {
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Exception ignored) {}
            return;
        }
        Ui.toast(a, "Todos los permisos están listos ✓");
    }

    /** Ajustes de la app (por si el usuario negó un permiso de forma permanente). */
    static void openAppSettings(Activity a) {
        a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + a.getPackageName())));
    }
}
