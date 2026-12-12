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
    private EditText fenceM, nightFrom, nightTo;
    private CheckBox nightOn;
    private int fenceMode;
    private LinearLayout tutorsBox;
    private TextView homeView, tgStatus;
    private LinearLayout tgPersonal;
    private JSONArray tutors;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        tutors = Store.tutors(this);
        build();
        // Consulta al servidor si hay bot central de Telegram y actualiza la pantalla
        if (Server.enabled()) {
            Server.bg(() -> {
                Server.register(this);
                runOnUiThread(() -> { renderTg(); renderTutors(); });
            });
        }
    }

    /**
     * Configuración en dos niveles: lo esencial en 5 pasos a la vista, y el resto plegado
     * en "Opciones avanzadas" para quien quiera personalizar. Los valores por defecto ya funcionan.
     */
    private void build() {
        LinearLayout root = Ui.page(this);
        TextView w = Ui.text(this, getIntent().getBooleanExtra("first", false)
                ? "Bienvenido a Ruta Segura Go 👋\nSolo 5 pasos y quedas acompañado. Todo lo demás ya viene listo."
                : "Lo esencial está aquí. Para ajustar distancias, tiempos y avisos, abre \"Opciones avanzadas\" al final.", 15, false);
        Ui.card(w, Ui.BG_GREEN);
        root.addView(w);

        // ---- 1. Nombre ----
        root.addView(Ui.step(this, 1, "¿Cómo te llamas?"));
        name = Ui.edit(this, "Tu nombre (así te verán tus tutores)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setText(Store.s(this, Store.C_NAME, ""));
        root.addView(name);

        // ---- 2. Tutores ----
        root.addView(Ui.step(this, 2, "¿Quién te acompaña?"));
        root.addView(Ui.hint(this, "Familia, pareja o amigos que recibirán tus avisos. Hasta 5."));
        if (Server.enabled()) {
            LinearLayout circ = Ui.col(this);
            Ui.card(circ, Ui.BG_GREEN);
            int n = Circle.appTutorCount(this);
            circ.addView(Ui.text(this, "👥  " + (n == 0 ? "Aún no tienes tutores con la app" : n + " tutor(es) con la app"), 15, true));
            circ.addView(Ui.hint(this, "Recomendado: tu tutor instala Ruta Segura Go y recibe tus avisos al instante."));
            circ.addView(Ui.btn(this, "🔗  Invitar con un código", Ui.GREEN,
                    v -> startActivity(new Intent(this, CircleActivity.class).putExtra("invite", true))));
            root.addView(circ);
        }
        tutorsBox = Ui.col(this);
        root.addView(tutorsBox);
        renderTutors();
        root.addView(Ui.btn(this, "＋ Agregar desde mis contactos", Ui.BLUE, v -> pickContact()));

        // ---- 3. Código personal (+ coacción, opcional y plegado) ----
        root.addView(Ui.step(this, 3, "Tu código secreto"));
        root.addView(Ui.hint(this, "4 a 6 dígitos que solo tú sabes. Lo usas para decir \"estoy bien\" y para terminar el seguimiento." +
                (Store.s(this, Store.C_PERSONAL, "").isEmpty() ? "" : " Déjalo vacío para mantener el actual.")));
        pin1 = Ui.pin(this, "Código");
        pin2 = Ui.pin(this, "Repite el código");
        root.addView(pin1);
        root.addView(pin2);
        boolean hasDuress = !Store.s(this, Store.C_DURESS, "").isEmpty();
        LinearLayout duressBox = fold(root, hasDuress ? "🕵  Código de coacción: activo" : "🕵  Agregar código de coacción (opcional)", false);
        duressBox.addView(Ui.hint(this, "Si alguien te obliga a apagar la app, escribe este código: la pantalla dirá que todo está bien, " +
                "pero tus tutores recibirán una emergencia silenciosa con tu ubicación, fotos y audio."));
        dur1 = Ui.pin(this, "Código de coacción");
        dur2 = Ui.pin(this, "Repite el código de coacción");
        duressBox.addView(dur1);
        duressBox.addView(dur2);
        if (hasDuress) {
            duressBox.addView(Ui.btn(this, "Quitar código de coacción", Ui.GREY, v -> {
                Store.put(this, Store.C_DURESS, "");
                Ui.toast(this, "Código de coacción eliminado.");
                recreate();
            }));
        }

        // ---- 4. Casa + Ruta Segura Go ----
        root.addView(Ui.step(this, 4, "Tu casa"));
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
        root.addView(Ui.btn(this, "📍 Estoy en casa: guardar aquí", Ui.TEAL, v -> dp.current("Casa")));
        LinearLayout homeMore = fold(root, "Otra forma: buscar la dirección o pegar un link", false);
        homeMore.addView(Ui.btn(this, "🔎 Buscar dirección", Ui.TEAL, v -> dp.search()));
        homeMore.addView(Ui.btn(this, "🔗 Pegar link de Google Maps", Ui.TEAL, v -> dp.paste()));

        root.addView(Ui.text(this, "Al salir de casa…", 16, true));
        fenceMode = HomeFence.modeIndex(this);
        root.addView(Ui.chips(this, HomeFence.LABELS, fenceMode, 3, idx -> fenceMode = idx));
        root.addView(Ui.hint(this, "Preguntar: te ofrece activar el seguimiento (jóvenes y adultos).\n" +
                "Automático: se activa solo y avisa a tus tutores (niños o adultos mayores). Termina solo al volver."));

        // ---- 5. Permisos ----
        root.addView(Ui.step(this, 5, "Permisos"));
        String miss = Perms.missing(this);
        TextView pm = Ui.text(this, miss.isEmpty() ? "✔ Todo listo" : "Falta:\n" + miss, 14, false);
        Ui.card(pm, miss.isEmpty() ? Ui.BG_GREEN : Ui.BG_GREY);
        root.addView(pm);
        if (!miss.isEmpty()) root.addView(Ui.btn(this, "Conceder permisos", Ui.ORANGE, v -> Perms.next(this)));

        root.addView(Ui.btn(this, "💾  Guardar", Ui.GREEN, v -> save()));

        // ================= Opciones avanzadas (plegadas) =================
        LinearLayout adv = fold(root, "⚙  Opciones avanzadas", false);

        adv.addView(Ui.title(this, "Lugares frecuentes"));
        adv.addView(Ui.hint(this, "Colegio, gimnasio, casa de los abuelos… para elegir el destino en un toque."));
        adv.addView(Ui.btn(this, "Ver y editar lugares", Ui.GREY, v -> managePlaces()));

        adv.addView(Ui.title(this, "Tutores por mensaje"));
        adv.addView(Ui.btn(this, "＋ Agregar tutor manualmente", Ui.BLUE, v -> addManual()));
        adv.addView(Ui.btn(this, "✉ Enviar un aviso de prueba", Ui.GREY, v -> testSms()));
        smsOn = check(adv, "Enviar también por SMS (si tu teléfono lo permite)", Store.C_SMS_ON);

        adv.addView(Ui.title(this, "Telegram"));
        tgStatus = Ui.text(this, "", 14, false);
        adv.addView(tgStatus);
        tgPersonal = Ui.col(this);
        adv.addView(tgPersonal);
        tgPersonal.addView(Ui.hint(this, "Una sola vez: 1) Toca \"Abrir BotFather\" en Telegram, envía /newbot, ponle un nombre " +
                "(ej: RutaSegura Héctor) y un usuario terminado en bot (ej: rutasegura_hector_bot). 2) BotFather te da un TOKEN: " +
                "cópialo y toca \"Pegar token\"."));
        tgPersonal.addView(Ui.btn(this, "1. Abrir BotFather en Telegram", 0xFF229ED9, v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Telegram.BOTFATHER))); }
            catch (Exception e) { Ui.toast(this, "Instala Telegram primero."); }
        }));
        tgPersonal.addView(Ui.btn(this, "2. Pegar token del bot", 0xFF229ED9, v -> pasteToken()));
        renderTg();

        adv.addView(Ui.title(this, "Al salir de casa"));
        fenceM = field(adv, "Tamaño del perímetro de casa (m, 100–500). Más grande = menos falsas alarmas", Store.C_FENCE_M, 150);
        nightOn = check(adv, "Modo automático: aviso URGENTE si sale de noche (suena aunque el tutor esté en silencio)", Store.C_NIGHT_ON);
        nightFrom = field(adv, "Noche desde (hora, 0–23)", Store.C_NIGHT_FROM, 22);
        nightTo = field(adv, "Noche hasta (hora, 0–23)", Store.C_NIGHT_TO, 7);

        adv.addView(Ui.title(this, "Ruta y desvíos"));
        route = check(adv, "Trazar la ruta por calles al iniciar (necesita internet)", Store.C_ROUTE);
        corrM = field(adv, "Cuánto puedes salirte de la ruta antes de pedir tu código (m)", Store.C_CORR_M, 150);
        devM = field(adv, "Sin internet: cuánto puedes alejarte del destino (m)", Store.C_DEV_M, 400);
        arrM = field(adv, "Distancia para dar por llegado al destino (m)", Store.C_ARR_M, 150);
        stayM = field(adv, "En el lugar: cuánto puedes moverte sin pedir código (m)", Store.C_STAY_M, 200);
        stopMin = field(adv, "Minutos detenido en el camino antes de pedir código (0 = nunca)", Store.C_STOP_MIN, 20);

        adv.addView(Ui.title(this, "Tiempos y alertas"));
        confMin = field(adv, "Minutos para escribir tu código antes de la ALERTA", Store.C_CONF_MIN, 3);
        alertMin = field(adv, "Durante una alerta, enviar ubicación cada (min)", Store.C_ALERT_MIN, 3);
        checkMin = field(adv, "Enviar ubicación cada (min) aunque no haya desvío (0 = no)", Store.C_CHECK_MIN, 0);

        adv.addView(Ui.title(this, "Avisos automáticos"));
        smsStart = check(adv, "Avisar al iniciar una salida (con el código)", Store.C_SMS_START);
        smsArrive = check(adv, "Avisar al llegar al destino", Store.C_SMS_ARRIVE);
        batt = check(adv, "Avisar con mi ubicación si la batería baja de 15%", Store.C_BATT);

        adv.addView(Ui.title(this, "Que no te apaguen el teléfono"));
        adv.addView(Ui.hint(this, "Activa tú mismo el PIN para apagar (ninguna app puede hacerlo por ti): en Samsung, " +
                "Ajustes › Seguridad y privacidad › Protección antirrobo; en otros Android 15, Ajustes › Seguridad › Protección antirrobo."));
        adv.addView(Ui.hint(this, "En Samsung, además: Ajustes › Batería › Límites de uso en segundo plano › quita Ruta Segura Go de \"Apps en suspensión\"."));
        adv.addView(Ui.btn(this, "Abrir ajustes de la app", Ui.GREY, v -> Perms.openAppSettings(this)));
        adv.addView(Ui.btn(this, "💾  Guardar", Ui.GREEN, v -> save()));
    }

    /** Sección plegable: un botón que muestra u oculta su contenido. Devuelve el contenedor del contenido. */
    private LinearLayout fold(LinearLayout parent, String label, boolean open) {
        LinearLayout box = Ui.col(this);
        box.setVisibility(open ? android.view.View.VISIBLE : android.view.View.GONE);
        android.widget.Button b = Ui.btn(this, (open ? "▾  " : "▸  ") + label, Ui.GREY, null);
        b.setOnClickListener(v -> {
            boolean show = box.getVisibility() != android.view.View.VISIBLE;
            box.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
            b.setText((show ? "▾  " : "▸  ") + label);
        });
        parent.addView(b);
        parent.addView(box);
        return box;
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
            TextView t = Ui.text(this, "👤 " + o.optString("name") + " · " + o.optString("phone")
                    + (Telegram.has(o) || !o.optString("tgc").isEmpty() ? "\n✔ Telegram activo" : "\n✖ Telegram sin activar")
                    + (Sms.hasWhatsApp(o) ? " · ✔ WhatsApp" : ""), 15, false);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
            tl.topMargin = Ui.dp(this, 10);
            tutorsBox.addView(t, tl);
            LinearLayout row = Ui.row(this);
            android.widget.Button tgb = Ui.btn(this, "Telegram", 0xFF229ED9, v -> setupTelegram(idx));
            row.addView(tgb, new LinearLayout.LayoutParams(0, -2, 1f));
            if (!BuildConfig.REQUIRE_SUB) {   // WhatsApp por CallMeBot: solo en la versión de pruebas
                android.widget.Button wa = Ui.btn(this, "WhatsApp", 0xFF25D366, v -> setupWhatsApp(idx));
                row.addView(wa, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            android.widget.Button del = Ui.btn(this, "Quitar", Ui.RED, v -> {
                JSONArray n = new JSONArray();
                for (int j = 0; j < tutors.length(); j++) if (j != idx) n.put(tutors.opt(j));
                tutors = n;
                renderTutors();
            });
            row.addView(del, new LinearLayout.LayoutParams(0, -2, 1f));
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
        if (tutors.length() == 0 && Circle.appTutorCount(this) == 0) {
            Ui.toast(this, "Agrega al menos un tutor, o invita a uno con la app desde \"Mi círculo\".");
            return;
        }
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

    private void renderTg() {
        if (tgStatus == null) return;
        boolean central = Server.centralTelegram(this);
        if (tgPersonal != null) tgPersonal.setVisibility(central ? android.view.View.GONE : android.view.View.VISIBLE);
        if (central) {
            tgStatus.setText("✔ Bot oficial de RutaSegura: @" + Server.bot(this) + "\nNo necesitas crear un bot: "
                    + "tus tutores solo tocan un link (botón Telegram en cada tutor).");
            Ui.card(tgStatus, Ui.BG_GREEN);
        } else if (Telegram.enabled(this)) {
            tgStatus.setText("✔ Bot conectado: @" + Telegram.user(this));
            Ui.card(tgStatus, Ui.BG_GREEN);
        } else {
            tgStatus.setText("Sin bot de Telegram. Créalo en 1 minuto con los botones de abajo.");
            Ui.card(tgStatus, Ui.BG_ORANGE);
        }
    }

    private String clipText() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) return "";
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            return cs == null ? "" : cs.toString();
        } catch (Exception e) { return ""; }
    }

    /** Pega el token de BotFather (lo busca dentro del mensaje copiado) y lo valida con getMe. */
    private void pasteToken() {
        EditText e = Ui.edit(this, "123456789:AA...", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d{6,12}:[A-Za-z0-9_-]{30,}").matcher(clipText());
        if (m.find()) e.setText(m.group());
        else e.setText(Telegram.token(this));
        new AlertDialog.Builder(this).setTitle("Token del bot de Telegram")
                .setMessage("Copia el mensaje de BotFather (\"Use this token to access the HTTP API\") y pégalo aquí.")
                .setView(DestPicker.pad(e))
                .setPositiveButton("Verificar", (d, w) -> {
                    java.util.regex.Matcher m2 = java.util.regex.Pattern.compile("\\d{6,12}:[A-Za-z0-9_-]{30,}").matcher(e.getText().toString());
                    if (!m2.find()) { Ui.toast(this, "No parece un token válido."); return; }
                    String tok = m2.group();
                    Ui.toast(this, "Verificando bot…");
                    new Thread(() -> {
                        String user = Telegram.getMe(tok);
                        runOnUiThread(() -> {
                            if (user == null) { Ui.toast(this, "Token no válido o sin internet."); return; }
                            Store.put(this, Store.C_TG_TOKEN, tok);
                            Store.put(this, Store.C_TG_USER, user);
                            Store.putL(this, Store.C_TG_OFFSET, 0);
                            Store.log(this, "Bot de Telegram conectado: @" + user);
                            renderTg();
                            renderTutors();
                            Ui.toast(this, "Bot conectado: @" + user + ". Ahora invita a tus tutores (botón Telegram).");
                        });
                    }).start();
                })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Invita a un tutor al bot de Telegram y detecta cuando toca "Iniciar". */
    private void setupTelegram(int idx) {
        final boolean central = Server.centralTelegram(this);
        if (!central && !Telegram.enabled(this)) { Ui.toast(this, "Primero conecta tu bot de Telegram (arriba)."); return; }
        JSONObject o = tutors.optJSONObject(idx);
        if (o == null) return;
        if (o.optString("tgcode").isEmpty()) { try { o.put("tgcode", Telegram.newCode()); } catch (Exception ignored) {} }
        Store.saveTutors(this, tutors);
        String tName = o.optString("name");
        String link = central ? "https://t.me/" + Server.bot(this) + "?start=" + o.optString("tgcode")
                : Telegram.startLink(this, o.optString("tgcode"));
        String me = name.getText().toString().trim();
        String text = "Hola " + tName + ", te agregué como tutor/a en RutaSegura" + (me.isEmpty() ? "" : " (" + me + ")")
                + ". Si me desvío de mi ruta te llegará mi ubicación por Telegram.\n\nPara activarlo toca este link y luego \"Iniciar\":\n" + link;
        LinearLayout box = Ui.col(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        boolean active = central ? !o.optString("tgc").isEmpty() : Telegram.has(o);
        box.addView(Ui.text(this, (active ? "✔ " + tName + " ya está activo en Telegram.\n\n" : "") +
                "1) Envía la invitación a " + tName + " (necesita Telegram instalado).\n" +
                "2) " + tName + " toca el link y luego \"Iniciar\".\n3) Toca \"Comprobar\".", 14, false));
        String digits = Sms.cleanPhone(o.optString("phone")).replaceAll("\\D", "");
        box.addView(Ui.btn(this, "📨 Invitar por WhatsApp", 0xFF25D366, v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + digits + "?text=" + Uri.encode(text)))); }
            catch (Exception e) { Ui.toast(this, "WhatsApp no disponible."); }
        }));
        box.addView(Ui.btn(this, "↗ Compartir invitación por otra app", Ui.GREY, v -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Enviar invitación"))));
        new AlertDialog.Builder(this).setTitle("Telegram · " + tName).setView(box)
                .setPositiveButton("Comprobar", (d, w) -> {
                    if (central) checkCentral(o.optString("tgcode"), tName);
                    else checkTelegram(o.optString("tgcode"), tName);
                })
                .setNegativeButton("Cerrar", null).show();
    }

    /** Bot central: pregunta al servidor si el tutor ya tocó "Iniciar". */
    private void checkCentral(String code, String tName) {
        Ui.toast(this, "Comprobando…");
        Server.bg(() -> {
            String chat = Server.checkLink(this, code);
            runOnUiThread(() -> {
                if (chat == null) { Ui.toast(this, tName + " aún no toca \"Iniciar\" en el bot. Intenta en un momento."); return; }
                for (int k = 0; k < tutors.length(); k++) {
                    JSONObject t = tutors.optJSONObject(k);
                    if (t != null && code.equals(t.optString("tgcode"))) { try { t.put("tgc", chat); } catch (Exception ignored) {} }
                }
                Store.saveTutors(this, tutors);
                Store.log(this, "Telegram (bot oficial): " + tName + " quedó registrado/a.");
                renderTutors();
                Ui.toast(this, "✔ " + tName + " activo en Telegram. Le llegó un mensaje de bienvenida.");
            });
        });
    }

    private void checkTelegram(String code, String tName) {
        Ui.toast(this, "Comprobando…");
        new Thread(() -> {
            Telegram.poll(this);
            JSONArray fresh = Store.tutors(this);
            String chat = null;
            for (int k = 0; k < fresh.length(); k++) {
                JSONObject t = fresh.optJSONObject(k);
                if (t != null && code.equals(t.optString("tgcode")) && Telegram.has(t)) chat = t.optString("tg");
            }
            final String ch = chat;
            runOnUiThread(() -> {
                tutors = Store.tutors(this);
                renderTutors();
                if (ch == null) Ui.toast(this, tName + " aún no toca \"Iniciar\" en el bot. Intenta en un momento.");
                else Ui.toast(this, "✔ " + tName + " activo en Telegram. Le llegó un mensaje de bienvenida.");
            });
        }).start();
    }

    /** Activa el WhatsApp automático (CallMeBot) de un tutor: invitación en un toque + APIKEY desde el portapapeles. */
    private void setupWhatsApp(int idx) {
        JSONObject o = tutors.optJSONObject(idx);
        if (o == null) return;
        String phone = Sms.cleanPhone(o.optString("phone"));
        String tName = o.optString("name");
        LinearLayout box = Ui.col(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        box.addView(Ui.text(this, "Número del bot CallMeBot (si responde \"Bot is full\", copia el número nuevo de callmebot.com):", 13, false));
        EditText bot = Ui.edit(this, Sms.CALLMEBOT_PHONE, InputType.TYPE_CLASS_PHONE);
        bot.setText(Sms.botPhone(this));
        box.addView(bot);
        bot.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) { Store.put(SetupActivity.this, Store.C_BOT, e.toString().trim()); }
        });
        box.addView(Ui.text(this, "\nPaso 1 · Toca el botón: se abre WhatsApp con " + tName +
                " y un mensaje listo con el link de activación. Solo envíalo.", 14, false));
        box.addView(Ui.btn(this, "📨 Invitar a " + tName + " por WhatsApp", 0xFF25D366, v -> inviteTutor(phone, tName)));
        box.addView(Ui.text(this, "\nPaso 2 · " + tName + " toca el link, envía el mensaje al bot y te reenvía la respuesta " +
                "(\"…Your APIKEY is 123456\"). Copia ese mensaje y toca Pegar.", 14, false));
        EditText key = Ui.edit(this, "APIKEY", InputType.TYPE_CLASS_NUMBER);
        key.setText(o.optString("wa"));
        if (key.getText().length() == 0) {
            String fromClip = apikeyFromClipboard();
            if (fromClip != null) key.setText(fromClip);
        }
        box.addView(key);
        box.addView(Ui.btn(this, "📋 Pegar APIKEY copiada", Ui.GREY, v -> {
            String k = apikeyFromClipboard();
            if (k != null) key.setText(k); else Ui.toast(this, "No encontré una APIKEY en lo copiado.");
        }));
        new AlertDialog.Builder(this).setTitle("WhatsApp automático · " + tName)
                .setView(box)
                .setPositiveButton("Guardar y probar", (d, w) -> {
                    String k = key.getText().toString().replaceAll("\\D", "");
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
                            Store.log(this, err == null ? "WhatsApp de prueba enviado a " + tName + "." : "WhatsApp de prueba falló: " + err);
                            Ui.toast(this, err == null ? "WhatsApp enviado ✓ (puede tardar unos segundos)" : "No se pudo: " + err);
                        });
                    }).start();
                })
                .setNeutralButton("Ayuda", (d, w) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Sms.CALLMEBOT_HELP))))
                .setNegativeButton("Cerrar", null).show();
    }

    /** Abre el chat de WhatsApp del tutor con la invitación y el link que abre el bot con el mensaje ya escrito. */
    private void inviteTutor(String phone, String tName) {
        String me = name.getText().toString().trim();
        String botLink = "https://wa.me/" + Sms.botPhone(this).replaceAll("\\D", "") + "?text=" + Uri.encode(Sms.CALLMEBOT_MSG);
        String text = "Hola " + tName + ", te agregué como tutor/a en RutaSegura" + (me.isEmpty() ? "" : " (" + me + ")") +
                ": si me desvío de mi ruta te llegará mi ubicación por WhatsApp.\n\n" +
                "Para activarlo (una sola vez):\n1) Toca este link y envía el mensaje que aparece:\n" + botLink +
                "\n2) El bot te responderá \"API Activated… Your APIKEY is …\". Reenvíame ese mensaje. ¡Gracias!";
        String digits = phone.replaceAll("\\D", "");
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + digits + "?text=" + Uri.encode(text)));
        try {
            startActivity(i);
        } catch (Exception e) {
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text), "Enviar invitación"));
        }
    }

    /** Busca la APIKEY en lo copiado ("...Your APIKEY is 123456" o solo el número). */
    private String apikeyFromClipboard() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) return null;
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (cs == null) return null;
            String t = cs.toString();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)api\\s*key[^0-9]{0,15}(\\d{4,12})").matcher(t);
            if (m.find()) return m.group(1);
            String only = t.trim();
            if (only.matches("\\d{4,12}")) return only;
        } catch (Exception ignored) {}
        return null;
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
        if (tutors.length() == 0 && Circle.appTutorCount(this) == 0) {
            Ui.toast(this, "Agrega al menos un tutor, o invita a uno con la app desde \"Mi círculo\".");
            return;
        }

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
        // Conserva los registros de Telegram que llegaron mientras esta pantalla estaba abierta
        JSONArray stored = Store.tutors(this);
        for (int k = 0; k < tutors.length(); k++) {
            JSONObject t = tutors.optJSONObject(k);
            if (t == null || Telegram.has(t)) continue;
            for (int j = 0; j < stored.length(); j++) {
                JSONObject s2 = stored.optJSONObject(j);
                if (s2 != null && Telegram.has(s2) && s2.optString("tgcode").equals(t.optString("tgcode"))) {
                    try { t.put("tg", s2.optString("tg")); } catch (Exception ignored) {}
                }
            }
        }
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
        saveFence();
        Store.log(this, "Configuración guardada (" + tutors.length() + " tutor(es)).");
        Ui.toast(this, "Configuración guardada.");
        if (!Perms.all(this)) Perms.next(this);
        else finish();
    }

    /** Guarda Ruta Segura Go y registra/quita la geocerca. Si se apaga el modo automático, avisa a los tutores. */
    private void saveFence() {
        String before = HomeFence.mode(this);
        String now = HomeFence.MODES[Math.max(0, Math.min(fenceMode, HomeFence.MODES.length - 1))];
        Store.put(this, Store.C_FENCE_MODE, now);
        Store.putI(this, Store.C_FENCE_M, Ui.parseInt(fenceM, 150, 100, 500));
        Store.putB(this, Store.C_NIGHT_ON, nightOn.isChecked());
        Store.putI(this, Store.C_NIGHT_FROM, Ui.parseInt(nightFrom, 22, 0, 23));
        Store.putI(this, Store.C_NIGHT_TO, Ui.parseInt(nightTo, 7, 0, 23));
        if (!now.equals(before)) {
            Store.log(this, "Ruta Segura Go: modo " + HomeFence.LABELS[HomeFence.modeIndex(this)] + ".");
            if (HomeFence.AUTO.equals(before)) {
                Sms.sendAll(this, "RutaSegura Go: " + Store.name(this) + " desactivo la activacion automatica al salir de casa.");
            } else if (HomeFence.AUTO.equals(now)) {
                Sms.sendAll(this, "RutaSegura Go: desde ahora, si " + Store.name(this)
                        + " sale de casa, el seguimiento se activara solo y te avisaremos.");
            }
        }
        if (!HomeFence.OFF.equals(now) && !Store.b(this, Store.C_HOME_HAS, false)) {
            Ui.toast(this, "Ruta Segura Go necesita que guardes tu casa.");
        }
        HomeFence.sync(this);
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == Perms.REQ_BASE && Perms.allBasic(this) && !Perms.background(this)) Perms.next(this);
    }
}
