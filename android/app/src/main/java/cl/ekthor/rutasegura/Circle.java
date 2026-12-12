package cl.ekthor.rutasegura;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * "Mi círculo": tutores que usan la app. El usuario invita con un código de 6 dígitos;
 * el tutor lo ingresa en su app y desde ahí recibe los avisos como notificación
 * (al instante con Firebase; si no, la app consulta cada 15 min y al abrirla).
 * Cualquiera puede ser usuario y tutor a la vez.
 */
final class Circle {
    private Circle() {}

    static final String K_JSON = "circle_json", K_LAST = "circle_inboxLast", K_INIT = "circle_init", K_APP_TUTORS = "circle_appTutors";
    private static final int JOB_ID = 7301;

    interface Cb { void done(JSONObject r); }

    private static void ui(Cb cb, JSONObject r) {
        if (cb != null) new Handler(Looper.getMainLooper()).post(() -> cb.done(r));
    }

    static JSONObject cached(Context c) {
        try { return new JSONObject(Store.s(c, K_JSON, "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    static JSONArray watching(Context c) {
        JSONArray a = cached(c).optJSONArray("watching");
        return a == null ? new JSONArray() : a;
    }

    static JSONArray appTutors(Context c) {
        JSONArray a = cached(c).optJSONArray("tutors");
        return a == null ? new JSONArray() : a;
    }

    static int appTutorCount(Context c) { return Store.i(c, K_APP_TUTORS, 0); }

    static JSONObject person(Context c, String id) {
        JSONArray w = watching(c);
        for (int k = 0; k < w.length(); k++) {
            JSONObject o = w.optJSONObject(k);
            if (o != null && o.optString("id").equals(id)) return o;
        }
        return null;
    }

    /** Actualiza la lista (bloqueante) y muestra los avisos nuevos. */
    static JSONObject sync(Context ctx) {
        Context c = ctx.getApplicationContext();
        if (!Server.enabled()) return null;
        try {
            JSONObject r = Server.post(c, "/api/pair/list", new JSONObject());
            if (r == null || !r.optBoolean("ok")) return null;
            Store.put(c, K_JSON, r.toString());
            JSONArray t = r.optJSONArray("tutors");
            Store.putI(c, K_APP_TUTORS, t == null ? 0 : t.length());
            long last = r.optLong("lastAlert", 0);
            if (!Store.b(c, K_INIT, false)) {               // primera vez: no muestra avisos antiguos
                Store.putL(c, K_LAST, last);
                Store.putB(c, K_INIT, true);
            } else if (last > Store.l(c, K_LAST, 0)) {
                pollInbox(c);
            }
            schedule(c);
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    static void syncAsync(Context ctx, Cb cb) {
        Context c = ctx.getApplicationContext();
        Server.bg(() -> ui(cb, sync(c)));
    }

    /** Trae los avisos nuevos y los muestra como notificación. */
    static synchronized void pollInbox(Context c) {
        try {
            long since = Store.l(c, K_LAST, 0);
            JSONObject r = Server.post(c, "/api/inbox", new JSONObject().put("since", since));
            if (r == null || !r.optBoolean("ok")) return;
            JSONArray items = r.optJSONArray("items");
            if (items == null) return;
            long max = since;
            for (int k = items.length() - 1; k >= 0; k--) {          // del más antiguo al más nuevo
                JSONObject it = items.optJSONObject(k);
                if (it == null) continue;
                long id = it.optLong("id");
                max = Math.max(max, id);
                show(c, it.optString("user_name"), it.optString("text"), it.optString("level"), it.optString("user_device"), (int) id);
            }
            Store.putL(c, K_LAST, max);
        } catch (Exception ignored) {}
    }

    static void show(Context c, String name, String text, String level, String user, int id) {
        String title = "alert".equals(level) ? "🚨 " + name + ": ALERTA" : "warn".equals(level) ? "⚠ " + name : name + " · RutaSegura";
        String body = text.replaceFirst("^RutaSegura:\\s*", "");
        Notif.tutor(c, title, body, level, user, id);
    }

    static void invite(Context ctx, Cb cb) {
        Context c = ctx.getApplicationContext();
        Server.bg(() -> ui(cb, Server.post(c, "/api/pair/invite", new JSONObject())));
    }

    static void join(Context ctx, String code, Cb cb) {
        Context c = ctx.getApplicationContext();
        Server.bg(() -> {
            JSONObject r = null;
            try { r = Server.post(c, "/api/pair/join", new JSONObject().put("code", code).put("name", Store.name(c))); } catch (Exception ignored) {}
            if (r != null && r.optBoolean("ok")) sync(c);
            ui(cb, r);
        });
    }

    static void remove(Context ctx, String other, Cb cb) {
        Context c = ctx.getApplicationContext();
        Server.bg(() -> {
            JSONObject r = null;
            try { r = Server.post(c, "/api/pair/remove", new JSONObject().put("other", other)); } catch (Exception ignored) {}
            sync(c);
            ui(cb, r);
        });
    }

    /** Revisión periódica (respaldo cuando no hay Firebase). Solo si acompaña a alguien. */
    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        if (watching(c).length() == 0) { js.cancel(JOB_ID); return; }
        if (js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, CircleJob.class))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(false)
                .build());
    }

    /** Texto y color del estado de una persona acompañada. */
    static String stateLabel(JSONObject trip) {
        if (trip == null) return "Sin salida activa";
        String s = trip.optString("state");
        if (trip.optBoolean("dead")) return "Su teléfono dejó de reportar";
        if ("SILENT".equals(s)) return "EMERGENCIA SILENCIOSA";
        if ("ALERT".equals(s)) return "ALERTA activa";
        if ("VERIFY".equals(s)) return "Se desvió: debe ingresar su código";
        return "En ruta segura";
    }

    static int stateColor(JSONObject trip) {
        if (trip == null) return Ui.GREY;
        String s = trip.optString("state");
        if ("SILENT".equals(s) || "ALERT".equals(s) || trip.optBoolean("dead")) return Ui.RED;
        if ("VERIFY".equals(s)) return Ui.ORANGE;
        return Ui.GREEN;
    }
}
