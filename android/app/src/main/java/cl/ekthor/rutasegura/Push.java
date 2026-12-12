package cl.ekthor.rutasegura;

import android.content.Context;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;

import org.json.JSONObject;

/** Firebase Cloud Messaging, inicializado sin google-services.json (valores desde BuildConfig). */
final class Push {
    private Push() {}

    static boolean configured() {
        return !BuildConfig.FB_APP_ID.isEmpty() && !BuildConfig.FB_API_KEY.isEmpty()
                && !BuildConfig.FB_PROJECT.isEmpty() && !BuildConfig.FB_SENDER.isEmpty();
    }

    static boolean init(Context ctx) {
        if (!configured()) return false;
        try {
            Context c = ctx.getApplicationContext();
            if (FirebaseApp.getApps(c).isEmpty()) {
                FirebaseApp.initializeApp(c, new FirebaseOptions.Builder()
                        .setApiKey(BuildConfig.FB_API_KEY)
                        .setApplicationId(BuildConfig.FB_APP_ID)
                        .setProjectId(BuildConfig.FB_PROJECT)
                        .setGcmSenderId(BuildConfig.FB_SENDER)
                        .build());
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Registra el token de este teléfono en el servidor. */
    static void registerAsync(Context ctx) {
        Context c = ctx.getApplicationContext();
        if (!Server.enabled() || !init(c)) return;
        try {
            FirebaseMessaging.getInstance().getToken().addOnSuccessListener(t -> sendToken(c, t));
        } catch (Exception ignored) {}
    }

    static void sendToken(Context c, String token) {
        if (token == null || token.isEmpty()) return;
        if (token.equals(Store.s(c, "push_token", "")) && Store.b(c, "push_sent", false)) return;
        Store.put(c, "push_token", token);
        Store.putB(c, "push_sent", false);
        Server.bg(() -> {
            try {
                JSONObject r = Server.post(c, "/api/push/token", new JSONObject().put("token", token));
                if (r != null && r.optBoolean("ok")) Store.putB(c, "push_sent", true);
            } catch (Exception ignored) {}
        });
    }
}
