package cl.ekthor.rutasegura;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

/** Recibe los avisos instantáneos del servidor (Firebase). */
public class PushService extends FirebaseMessagingService {
    @Override public void onNewToken(String token) {
        Push.sendToken(this, token);
    }

    @Override public void onMessageReceived(RemoteMessage m) {
        Map<String, String> d = m.getData();
        String kind = d.get("kind");
        if ("alert".equals(kind)) {
            // Muestra al instante y luego sincroniza (la bandeja evita duplicados)
            Circle.pollInbox(this);
            Circle.sync(this);
        } else {
            Notif.tutor(this, nz(d.get("title")), nz(d.get("text")), "info", d.get("user"), (int) (System.currentTimeMillis() % 100000));
            Circle.sync(this);
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
