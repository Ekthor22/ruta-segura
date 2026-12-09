package cl.ekthor.rutasegura;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.SmsManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;

/** Envío automático de SMS a los tutores (funciona sin internet, solo con señal celular). */
final class Sms {
    private Sms() {}

    /** Quita tildes y símbolos para que el SMS use el alfabeto GSM (más largo y más barato). */
    static String plain(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{Mn}+", "");
        n = n.replace("·", "-").replace("±", "+/-").replace("¿", "").replace("¡", "");
        return n.replaceAll("[^\\x09\\x0A\\x0D\\x20-\\x7E]", "");
    }

    static String cleanPhone(String p) {
        String x = p.replaceAll("[^0-9+]", "");
        if (x.startsWith("00")) x = "+" + x.substring(2);
        if (!x.startsWith("+")) {
            if (x.length() == 9 && x.startsWith("9")) x = "+56" + x;          // celular chileno
            else if (x.length() == 11 && x.startsWith("56")) x = "+" + x;
        }
        return x;
    }

    static boolean hasPerm(Context c) {
        return c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("deprecation")
    private static SmsManager manager(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            SmsManager m = c.getSystemService(SmsManager.class);
            if (m != null) return m;
        }
        return SmsManager.getDefault();
    }

    /** Envía el mensaje a todos los tutores. Devuelve cuántos envíos se lanzaron. */
    static int sendAll(Context c, String msg) {
        JSONArray t = Store.tutors(c);
        if (t.length() == 0) {
            Store.log(c, "No hay tutores configurados: no se envió el SMS.");
            return 0;
        }
        if (!hasPerm(c)) {
            Store.log(c, "Sin permiso de SMS: no se pudo avisar a los tutores.");
            return 0;
        }
        String m = plain(msg);
        int n = 0;
        try {
            SmsManager sm = manager(c);
            ArrayList<String> parts = sm.divideMessage(m);
            for (int k = 0; k < t.length(); k++) {
                JSONObject o = t.optJSONObject(k);
                if (o == null) continue;
                String phone = cleanPhone(o.optString("phone"));
                if (phone.length() < 6) continue;
                try {
                    if (parts.size() > 1) sm.sendMultipartTextMessage(phone, null, parts, null, null);
                    else sm.sendTextMessage(phone, null, m, null, null);
                    n++;
                } catch (Exception e) {
                    Store.log(c, "Error enviando SMS a " + o.optString("name") + ": " + e.getMessage());
                }
            }
        } catch (Exception e) {
            Store.log(c, "Error de SMS: " + e.getMessage());
        }
        return n;
    }
}
