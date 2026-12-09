package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Configuración: nombre, tutores, códigos, casa, sensibilidad y permisos. */
public class SetupActivity extends Activity {

    private static final int REQ_CONTACT = 7;

    private EditText corrM;
    private CheckBox route;
    private EditText name, pin1, pin2, dur1, dur2, devM, arrM, stayM, confMin, stopMin, checkMin, alertMin;
    private CheckBox smsStart, smsArrive, batt, smsOn;
    private LinearLayout tutorsBox;
    private TextView homeView;
    private JSONArray tutors;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        tutors = Store.tutors(this);
        build();
    }

    private void build() {
        LinearLayout root = Ui.page(this);
        if (getIntent().getBooleanExtra("first", false)) {
            TextView w = Ui.text(this, "Bienvenido a RutaSegura.\nConfigura tu nombre, al menos un tutor (familiar, pareja o amigo) " +
                    "y tu código personal. Luego concede los permisos.", 15, false);
            Ui.card(w, Ui.BG_GREEN);
            root.addView(w);
        }

        root.addView(Ui.title(this, "Tu nombre"));
        name = Ui.edit(this, "Como te llamarán en los SMS", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setText(Store.s(this, Store.C_NAME, ""));
        root.addView(name);

        root.addView(Ui.title(this, "Tutores"));
        root.addView(Ui.hint(this, "Reciben tu código de cada salida y tu ubicación (Google Maps y Waze) cuando te desvías, " +
                "por WhatsApp y/o SMS. Hasta 5. Toca \"WhatsApp\" en cada tutor para activar el envío automático."));
        tutorsBox = Ui.col(this);
        root.addView(tutorsBox);
        renderTutors();
        root.addView(Ui.btn(this, "＋ Agregar desde contactos", Ui.BLUE, v -> pickContact()));
        root.addView(Ui.btn(this, "＋ Agregar manualmente", Ui.BLUE, v -> addManual()));
        root.addView(Ui.btn(this, "✉ Enviar aviso/prueba a tutores", Ui.GREY, v -> testSms()));
        smsOn = check(root, "Enviar también por SMS (si tu teléfono lo permite)", Store.C_SMS_ON);

        root.addView(Ui.title(this, "Código personal"));
        root.addView(Ui.hint(this, "4 a 6 dígitos. Solo tú lo sabes. Sirve para confirmar desvíos, cancelar alertas o SOS y terminar el seguimiento. " +
                (Store.s(this, Store.C_PERSONAL, "").isEmpty() ? "" : "Déjalo vacío para mantener el actual.")));
        pin1 = Ui.pin(this, "Código personal");
        pin2 = Ui.pin(this, "Repite el código");
        root.addView(pin1);
        root.addView(pin2);

        root.addView(Ui.title(this, "Código de coacción (opcional)"));
        root.addView(Ui.hint(this, "Si alguien te obliga a ingresar el código, usa este: la pantalla dirá que todo está bien, " +
                "pero tus tutores recibirán una EMERGENCIA SILENCIOSA y tu ubicación seguirá enviándose en secreto. " +
                (Store.s(this, Store.C_DURESS, "").isEmpty() ? "Sin código de coacción." : "Ya tienes uno; déjalo vacío para mantenerlo.")));
        dur1 = Ui.pin(this, "Código de coacción");
        dur2 = Ui.pin(this, "Repite el código de coacción");
        root.addView(dur1);
        root.addView(dur2);
        if (!Store.s(this, Store.C_DURESS, "").isEmpty()) {
            root.addView(Ui.btn(this, "Quitar código de coacción", Ui.GREY, v -> {
                Store.put(this, Store.C_DURESS, "");
                Ui.toast(this, "Código de coacción eliminado.");
                recreate();
            }));
        }

        root.addView(Ui.title(this, "Casa"));
        homeView = Ui.text(this, "", 15, false);
        root.addView(homeView);
        renderHome();
        DestPicker dp = new DestPicker(this, (n, lat, lng) -> {
            Store.putB(this, Store.C_HOME_HAS, true);
            Store.putD(this, Store.C_HOME_LAT, lat);
            Store.putD(this, Store.C_HOME_LNG, lng);
            Store.put(this, Store.C_HOME_NAME, "Casa");
            renderHome();
            Ui.toast(this, "Casa guardada.");
        });
        root.addView(Ui.btn(this, "📍 Estoy en casa: usar mi ubicación actual", Ui.TEAL, v -> dp.current("Casa")));
        root.addView(Ui.btn(this, "🔎 Buscar dirección de casa", Ui.TEAL, v -> dp.search()));
        root.addView(Ui.btn(this, "🔗 Pegar link de Maps de mi casa", Ui.TEAL, v -> dp.paste()));
        root.addView(Ui.btn(this, "Lugares frecuentes guardados", Ui.GREY, v -> managePlaces()));

        root.addView(Ui.title(this, "Ruta por calles (OSRM)"));
        route = check(root, "Trazar la ruta por calles al iniciar (OpenStreetMap, gratis; necesita internet al trazarla)", Store.C_ROUTE);
        corrM = field(root, "Corredor: metros que te puedes salir de la ruta antes de pedir código", Store.C_CORR_M, 150);

        root.addView(Ui.title(this, "Sensibilidad"));
        devM = field(root, "Sin ruta (sin internet): metros que te puedes alejar del destino antes de pedir código", Store.C_DEV_M, 400);
        arrM = field(root, "Llegada: radio (m) para dar por llegado al destino", Store.C_ARR_M, 150);
        stayM = field(root, "En el lugar: radio (m) que puedes moverte sin pedir código", Store.C_STAY_M, 200);
        confMin = field(root, "Minutos para ingresar el código antes de la ALERTA", Store.C_CONF_MIN, 3);
        stopMin = field(root, "Minutos detenido en el camino antes de pedir código (0 = no)", Store.C_STOP_MIN, 20);
        alertMin = field(root, "Durante una alerta, enviar ubicación cada (min)", Store.C_ALERT_MIN, 3);
        checkMin = field(root, "Enviar ubicación a tutores cada (min) aunque no haya desvío (0 = no)", Store.C_CHECK_MIN, 0);

        root.addView(Ui.title(this, "Avisos automáticos"));
        smsStart = check(root, "SMS a tutores al iniciar una salida (con el código)", Store.C_SMS_START);
        smsArrive = check(root, "SMS a tutores al llegar al destino", Store.C_SMS_ARRIVE);
        batt = check(root, "SMS con mi ubicación si la batería baja de 15%", Store.C_BATT);

        root.addView(Ui.title(this, "Permisos"));
        TextView pm = Ui.text(this, Perms.missing(this).isEmpty() ? "✔ Todos los permisos concedidos" : Perms.missing(this), 14, false);
        root.addView(pm);
        root.addView(Ui.btn(this, "Conceder permisos", Ui.ORANGE, v -> Perms.next(this)));
        root.addView(Ui.btn(this, "Abrir ajustes de la app", Ui.GREY, v -> Perms.openAppSettings(this)));
        root.addView(Ui.hint(this, "En Samsung: Ajustes › Batería › Límites de uso en segundo plano › quita RutaSegura de \"Apps en suspensión\"."));

        root.addView(Ui.btn(this, "💾  Guardar", Ui.GREEN, v -> save()));
    }

    private EditText field(LinearLayout root, String label, String key, int def) {
        root.addView(Ui.text(this, label, 14, false));
        EditText e = Ui.number(this, "", Store.i(this, key, def));
        root.addView(e);
        return e;
    }

    private CheckBox check(LinearLayout root, String label, String key) {
        CheckBox cb = new CheckBox(this);
        cb.setText(label);
        cb.setChecked(Store.b(this, key, true));
        root.addView(cb);
        return cb;
    }

    private void renderHome() {
        if (Store.b(this, Store.C_HOME_HAS, false)) {
            homeView.setText("🏠 Casa guardada: " + Geo.coord(Store.d(this, Store.C_HOME_LAT)) + ", " + Geo.coord(Store.d(this, Store.C_HOME_LNG)));
            Ui.card(homeView, Ui.BG_GREEN);
        } else {
            homeView.setText("Aún no guardas tu casa (sirve para \"Voy a casa\" en un toque).");
            Ui.card(homeView, Ui.BG_GREY);
        }
    }

    private void renderTutors() {
        tutorsBox.removeAllViews();
        if (tutors.length() == 0) {
            tutorsBox.addView(Ui.hint(this, "Sin tutores todavía."));
            return;
        }
        for (int k = 0; k < tutors.length(); k++) {
            final int idx = k;
            JSONObject o = tutors.optJSONObject(k);
            if (o == null) continue;
            LinearLayout row = Ui.row(this);
            TextView t = Ui.text(this, "👤 " + o.optString("name") + "\n" + o.optString("phone")
                    + (Sms.hasWhatsApp(o) ? "\n✔ WhatsApp automático" : "\n✖ WhatsApp sin activar"), 15, false);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            android.widget.Button wa = Ui.btn(this, "WhatsApp", 0xFF25D366, v -> setupWhatsApp(idx));
            row.addView(wa, new LinearLayout.LayoutParams(-2, -2));
            android.widget.Button del = Ui.btn(this, "Quitar", Ui.RED, v -> {
                JSONArray n = new JSONArray();
                for (int j = 0; j < tutors.length(); j++) if (j != idx) n.put(tutors.opt(j));
                tutors = n;
                renderTutors();
            });
            row.addView(del, new LinearLayout.LayoutParams(-2, -2));
            tutorsBox.addView(row);
        }
    }

    private void addTutor(String n, String phone) {
        if (tutors.length() >= 5) { Ui.toast(this, "Máximo 5 tutores."); return; }
        String p = Sms.cleanPhone(phone);
        if (p.replace("+", "").length() < 8) { Ui.toast(this, "Número no válido."); return; }
        try {
            JSONObject o = new JSONObject();
            o.put("name", n.isEmpty() ? p : n);
            o.put("phone", p);
            tutors.put(o);
        } catch (Exception ignored) {}
        renderTutors();
    }

    private void pickContact() {
        try {
            Intent i = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
            startActivityForResult(i, REQ_CONTACT);
        } catch (Exception e) {
            addManual();
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CONTACT || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try (Cursor c = getContentResolver().query(u, new String[]{
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
            if (c != null && c.moveToFirst()) addTutor(c.getString(0) == null ? "" : c.getString(0), c.getString(1) == null ? "" : c.getString(1));
        } catch (Exception e) {
            Ui.toast(this, "No se pudo leer el contacto. Agrégalo manualmente.");
        }
    }

    private void addManual() {
        LinearLayout box = Ui.col(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        EditText n = Ui.edit(this, "Nombre (ej: Mamá)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText ph = Ui.edit(this, "Celular (ej: +56 9 1234 5678)", InputType.TYPE_CLASS_PHONE);
        box.addView(n);
        box.addView(ph);
        new AlertDialog.Builder(this).setTitle("Nuevo tutor").setView(box)
                .setPositiveButton("Agregar", (d, w) -> addTutor(n.getText().toString().trim(), ph.getText().toString()))
                .setNegativeButton("Cancelar", null).show();
    }

    private void testSms() {
        if (tutors.length() == 0) { Ui.toast(this, "Agrega al menos un tutor."); return; }
        if (!Sms.hasPerm(this)) { Perms.next(this); return; }
        Store.saveTutors(this, tutors);
        String n = name.getText().toString().trim();
        if (!n.isEmpty()) Store.put(this, Store.C_NAME, n);
        new AlertDialog.Builder(this).setTitle("Enviar SMS a tus tutores")
                .setMessage("Se enviará un aviso (WhatsApp y/o SMS) a " + tutors.length() + " tutor(es) diciendo que los agregaste en RutaSegura. Revisa el resultado en la Bitácora.")
                .setPositiveButton("Enviar", (d, w) -> {
                    int k = Sms.sendAll(this, "RutaSegura: " + Store.name(this) + " te agrego como su tutor/a. "
                            + "Cuando salga recibiras su destino y un codigo de verificacion; si se desvia, su ubicacion "
                            + "para abrir en Google Maps o Waze. Si recibes una ALERTA o SOS, llamalo/a de inmediato.");
                    Store.log(this, "Aviso de prueba lanzado a " + k + " tutor(es).");
                    Ui.toast(this, "Aviso enviado a " + k + " tutor(es). Revisa la Bitácora en unos segundos.");
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Activa el WhatsApp automático (CallMeBot) de un tutor. */
    private void setupWhatsApp(int idx) {
        JSONObject o = tutors.optJSONObject(idx);
        if (o == null) return;
        String phone = Sms.cleanPhone(o.optString("phone"));
        LinearLayout box = Ui.col(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        box.addView(Ui.text(this,
                "Se hace UNA vez desde el WhatsApp de " + o.optString("name") + " (" + phone + "):\n\n" +
                "1. Agregar a sus contactos el número " + Sms.CALLMEBOT_PHONE + " (CallMeBot).\n" +
                "2. Enviarle por WhatsApp este mensaje exacto:\n   " + Sms.CALLMEBOT_MSG + "\n" +
                "3. El bot le responde con su APIKEY (un número). Si no llega en 2 min, reintentar en 24 h.\n" +
                "4. Pegar ese número aquí.\n\nServicio gratuito de uso personal; necesita internet en tu teléfono.", 14, false));
        EditText key = Ui.edit(this, "APIKEY de CallMeBot", InputType.TYPE_CLASS_NUMBER);
        key.setText(o.optString("wa"));
        box.addView(key);
        new AlertDialog.Builder(this).setTitle("WhatsApp de " + o.optString("name"))
                .setView(box)
                .setPositiveButton("Guardar y probar", (d, w) -> {
                    String k = key.getText().toString().trim();
                    try { o.put("wa", k); } catch (Exception ignored) {}
                    Store.saveTutors(this, tutors);
                    renderTutors();
                    if (k.isEmpty()) return;
                    Ui.toast(this, "Enviando WhatsApp de prueba…");
                    String n = name.getText().toString().trim();
                    new Thread(() -> {
                        String err = Sms.sendWhatsApp(phone, k, "✅ RutaSegura: " + (n.isEmpty() ? "tu contacto" : n)
                                + " activó los avisos por WhatsApp. Si se desvía de su ruta recibirás aquí su ubicación (Google Maps y Waze).");
                        runOnUiThread(() -> {
                            Store.log(this, err == null ? "WhatsApp de prueba enviado a " + o.optString("name") + "." : "WhatsApp de prueba falló: " + err);
                            Ui.toast(this, err == null ? "WhatsApp enviado ✓ (puede tardar unos segundos)" : "No se pudo: " + err);
                        });
                    }).start();
                })
                .setNeutralButton("Ver instrucciones", (d, w) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Sms.CALLMEBOT_HELP))))
                .setNegativeButton("Cancelar", null).show();
    }

    private void managePlaces() {
        JSONArray pl = Store.places(this);
        if (pl.length() == 0) { Ui.toast(this, "No hay lugares guardados. Se guardan al crear una salida."); return; }
        String[] items = new String[pl.length()];
        for (int k = 0; k < pl.length(); k++) {
            JSONObject o = pl.optJSONObject(k);
            items[k] = o == null ? "" : o.optString("n");
        }
        new AlertDialog.Builder(this).setTitle("Toca un lugar para borrarlo")
                .setItems(items, (d, w) -> {
                    Store.removePlace(this, w);
                    Ui.toast(this, "Lugar borrado.");
                })
                .setNegativeButton("Cerrar", null).show();
    }

    private void save() {
        String n = name.getText().toString().trim();
        if (n.isEmpty()) { Ui.toast(this, "Escribe tu nombre."); return; }
        if (tutors.length() == 0) { Ui.toast(this, "Agrega al menos un tutor."); return; }

        String p1 = pin1.getText().toString().trim(), p2 = pin2.getText().toString().trim();
        boolean hasPersonal = !Store.s(this, Store.C_PERSONAL, "").isEmpty();
        if (!p1.isEmpty() || !hasPersonal) {
            if (!p1.matches("\\d{4,6}")) { Ui.toast(this, "El código personal debe tener 4 a 6 dígitos."); return; }
            if (!p1.equals(p2)) { Ui.toast(this, "Los códigos personales no coinciden."); return; }
        }
        String d1 = dur1.getText().toString().trim(), d2 = dur2.getText().toString().trim();
        if (!d1.isEmpty()) {
            if (!d1.matches("\\d{4,6}")) { Ui.toast(this, "El código de coacción debe tener 4 a 6 dígitos."); return; }
            if (!d1.equals(d2)) { Ui.toast(this, "Los códigos de coacción no coinciden."); return; }
            String personalHash = !p1.isEmpty() ? Store.hash(p1) : Store.s(this, Store.C_PERSONAL, "");
            if (Store.hash(d1).equals(personalHash)) { Ui.toast(this, "El código de coacción debe ser distinto al personal."); return; }
        } else if (!p1.isEmpty() && Store.hash(p1).equals(Store.s(this, Store.C_DURESS, ""))) {
            Ui.toast(this, "El código personal no puede ser igual al de coacción."); return;
        }

        Store.put(this, Store.C_NAME, n);
        Store.saveTutors(this, tutors);
        if (!p1.isEmpty()) Store.put(this, Store.C_PERSONAL, Store.hash(p1));
        if (!d1.isEmpty()) Store.put(this, Store.C_DURESS, Store.hash(d1));
        Store.putI(this, Store.C_DEV_M, Ui.parseInt(devM, 400, 100, 5000));
        Store.putI(this, Store.C_CORR_M, Ui.parseInt(corrM, 150, 60, 2000));
        Store.putB(this, Store.C_ROUTE, route.isChecked());
        Store.putI(this, Store.C_ARR_M, Ui.parseInt(arrM, 150, 40, 1000));
        Store.putI(this, Store.C_STAY_M, Ui.parseInt(stayM, 200, 50, 3000));
        Store.putI(this, Store.C_CONF_MIN, Ui.parseInt(confMin, 3, 1, 30));
        Store.putI(this, Store.C_STOP_MIN, Ui.parseInt(stopMin, 20, 0, 240));
        Store.putI(this, Store.C_ALERT_MIN, Ui.parseInt(alertMin, 3, 1, 60));
        Store.putI(this, Store.C_CHECK_MIN, Ui.parseInt(checkMin, 0, 0, 240));
        Store.putB(this, Store.C_SMS_START, smsStart.isChecked());
        Store.putB(this, Store.C_SMS_ARRIVE, smsArrive.isChecked());
        Store.putB(this, Store.C_BATT, batt.isChecked());
        Store.putB(this, Store.C_SMS_ON, smsOn.isChecked());
        Store.log(this, "Configuración guardada (" + tutors.length() + " tutor(es)).");
        Ui.toast(this, "Configuración guardada.");
        if (!Perms.all(this)) Perms.next(this);
        else finish();
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == Perms.REQ_BASE && Perms.allBasic(this) && !Perms.background(this)) Perms.next(this);
    }
}
