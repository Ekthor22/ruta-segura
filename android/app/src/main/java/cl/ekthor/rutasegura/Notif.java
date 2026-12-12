package cl.ekthor.rutasegura;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;

/** Notificaciones: la fija del seguimiento, la de "ingresa tu código" y avisos. */
final class Notif {
    private Notif() {}

    static final String CH_TRACK = "seguimiento";
    static final String CH_ALERT = "alertas";
    static final String CH_INFO = "avisos";
    static final String CH_TUTOR = "tutor_alertas";
    static final String CH_TUTOR_INFO = "tutor_avisos";
    static final int ID_ONGOING = 1;
    static final int ID_VERIFY = 2;
    static final int ID_INFO = 3;

    static NotificationManager nm(Context c) {
        return c.getSystemService(NotificationManager.class);
    }

    static void channels(Context c) {
        NotificationManager nm = nm(c);
        NotificationChannel t = new NotificationChannel(CH_TRACK, "Seguimiento activo", NotificationManager.IMPORTANCE_LOW);
        t.setShowBadge(false);
        nm.createNotificationChannel(t);

        NotificationChannel a = new NotificationChannel(CH_ALERT, "Confirmar código / alertas", NotificationManager.IMPORTANCE_HIGH);
        a.enableVibration(true);
        a.setVibrationPattern(new long[]{0, 600, 300, 600, 300, 600});
        a.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        a.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(a);

        NotificationChannel i = new NotificationChannel(CH_INFO, "Avisos", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(i);

        NotificationChannel ta = new NotificationChannel(CH_TUTOR, "Alertas de quienes acompaño", NotificationManager.IMPORTANCE_HIGH);
        ta.setDescription("Desvíos, alertas y SOS de las personas que acompañas");
        ta.enableVibration(true);
        ta.setVibrationPattern(new long[]{0, 600, 300, 600, 300, 900});
        ta.setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM),
                new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
        ta.setBypassDnd(true);
        nm.createNotificationChannel(ta);
        NotificationChannel ti = new NotificationChannel(CH_TUTOR_INFO, "Avisos de quienes acompaño", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(ti);
    }

    private static PendingIntent activity(Context c, Class<?> cls, int req, String mode) {
        Intent i = new Intent(c, cls);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (mode != null) i.putExtra("mode", mode);
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static Notification ongoing(Context c) {
        boolean discreet = Trip.discreet(c);
        Notification.Builder b = new Notification.Builder(c, CH_TRACK)
                .setSmallIcon(R.drawable.ic_notif)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(activity(c, MainActivity.class, 10, null));
        if (discreet) {
            b.setContentTitle("Servicio activo").setContentText("Sincronizando");
        } else {
            b.setContentTitle("RutaSegura · seguimiento activo")
                    .setContentText(Trip.shortStatus(c))
                    .setStyle(new Notification.BigTextStyle().bigText(Trip.shortStatus(c)));
            Intent sos = new Intent(c, TrackingService.class).setAction(TrackingService.A_SOS);
            PendingIntent psos = PendingIntent.getForegroundService(c, 11, sos,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(null, "🆘 Enviar SOS", psos).build());
            b.addAction(new Notification.Action.Builder(null, "Ingresar código",
                    activity(c, VerifyActivity.class, 12, VerifyActivity.M_CONFIRM)).build());
        }
        return b.build();
    }

    static void updateOngoing(Context c) {
        try { nm(c).notify(ID_ONGOING, ongoing(c)); } catch (Exception ignored) {}
    }

    /** Pide el código con alarma y pantalla completa (sale incluso con el teléfono bloqueado). */
    static void verify(Context c, String reason) {
        PendingIntent pi = activity(c, VerifyActivity.class, 20, VerifyActivity.M_CONFIRM);
        Notification n = new Notification.Builder(c, CH_ALERT)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("⚠ Te desviaste: ingresa tu código")
                .setContentText(reason)
                .setStyle(new Notification.BigTextStyle().bigText(reason +
                        "\nSi no ingresas tu código a tiempo, tus tutores recibirán una alerta."))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true)
                .build();
        nm(c).notify(ID_VERIFY, n);
    }

    static void alert(Context c, String text) {
        PendingIntent pi = activity(c, VerifyActivity.class, 21, VerifyActivity.M_CONFIRM);
        Notification n = new Notification.Builder(c, CH_ALERT)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("🚨 Alerta enviada a tus tutores")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
        nm(c).notify(ID_VERIFY, n);
    }

    static void cancelVerify(Context c) {
        nm(c).cancel(ID_VERIFY);
    }

    static void info(Context c, String title, String text, String mainAction) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (mainAction != null) i.putExtra("action", mainAction);
        PendingIntent pi = PendingIntent.getActivity(c, 30, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CH_INFO)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm(c).notify(ID_INFO, n);
    }

    /** Aviso para el tutor: llega de una persona que acompaña. */
    static void tutor(Context c, String title, String text, String level, String userDevice, int id) {
        channels(c);
        Intent i = new Intent(c, PersonActivity.class).putExtra("user", userDevice);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 4000 + (userDevice == null ? 0 : Math.abs(userDevice.hashCode() % 1000)), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean alarm = "alert".equals(level) || "warn".equals(level);
        Notification.Builder b = new Notification.Builder(c, alarm ? CH_TUTOR : CH_TUTOR_INFO)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi);
        if ("alert".equals(level)) b.setCategory(Notification.CATEGORY_ALARM).setColor(0xFFDC2626);
        nm(c).notify(5000 + id % 100000, b.build());
    }

    static void cancelAll(Context c) {
        nm(c).cancel(ID_VERIFY);
        nm(c).cancel(ID_ONGOING);
    }
}
