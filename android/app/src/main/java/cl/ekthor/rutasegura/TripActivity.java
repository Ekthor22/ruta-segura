package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;

import java.security.SecureRandom;

/** Nueva salida: tipo, destino, hora estimada, recordatorio de regreso y código. */
public class TripActivity extends Activity {

    private static final String[] TYPES = {"Volver a casa", "Fiesta", "Salida a comer", "Juntada con amigos",
            "Cita", "Trabajo / reunión", "Viaje en taxi o app", "Otro"};
    private static final int[] ETA_MIN = {-1, 0, 15, 30, 45, 60, 90, 120, 180, 240};
    private static final String[] ETA_LBL = {"Automática según la ruta (recomendado)", "Sin hora estimada", "15 min", "30 min", "45 min", "1 hora", "1 h 30 min", "2 horas", "3 horas", "4 horas"};
    private static final int[] RET_H = {0, 1, 2, 3, 4, 5, 6, 8};
    private static final String[] RET_LBL = {"Sin recordatorio", "En 1 hora", "En 2 horas", "En 3 horas", "En 4 horas", "En 5 horas", "En 6 horas", "En 8 horas"};

    private RadioGroup types;
    private TextView destView;
    private CheckBox stayBox;
    private Spinner etaSp, retSp, howSp;
    private static final String[] HOW_LBL = {"Auto / taxi / app de transporte", "A pie", "Bicicleta", "Micro / bus"};
    private static final String[] HOW_PROF = {Route.CAR, Route.FOOT, Route.BIKE, Route.BUS};
    private EditText code1, code2;

    private String dName;
    private double dLat, dLng;
    private boolean dHas, dIsHome;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Store.configured(this)) {
            Ui.toast(this, "Primero configura tu nombre, tus tutores y tu código.");
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        if (!Billing.canStartTrip(this)) {
            startActivity(new Intent(this, PaywallActivity.class));
            finish();
            return;
        }
        if (Trip.visibleActive(this)) {
            Ui.toast(this, "Ya hay un seguimiento activo. Para cambiar el destino usa \"Cambiar destino\".");
            finish();
            return;
        }
        build();
        Intent in = getIntent();
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            String shared = in.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null) new DestPicker(this, this::setDest).fromText(shared);
        } else if (in.getBooleanExtra("quickHome", false)) {
            ((RadioButton) types.getChildAt(0)).setChecked(true);
        }
    }

    private void build() {
        LinearLayout root = Ui.page(this);

        root.addView(Ui.title(this, "1. ¿A dónde vas?"));
        types = new RadioGroup(this);
        for (int k = 0; k < TYPES.length; k++) {
            RadioButton r = new RadioButton(this);
            r.setText(TYPES[k]);
            r.setTextSize(16);
            r.setId(1000 + k);
            types.addView(r);
        }
        types.setOnCheckedChangeListener((g, id) -> {
            int k = id - 1000;
            if (k == 0 && Store.b(this, Store.C_HOME_HAS, false)) {
                setDest(Store.s(this, Store.C_HOME_NAME, "Casa"), Store.d(this, Store.C_HOME_LAT), Store.d(this, Store.C_HOME_LNG));
                dIsHome = true;
                stayBox.setChecked(false);
            }
        });
        root.addView(types);

        root.addView(Ui.title(this, "2. Destino"));
        destView = Ui.text(this, "Sin destino elegido", 16, true);
        Ui.card(destView, Ui.BG_GREY);
        root.addView(destView);
        DestPicker dp = new DestPicker(this, this::setDest);
        root.addView(Ui.btn(this, "🏠  Casa / lugares guardados", Ui.BLUE, v -> dp.saved()));
        root.addView(Ui.btn(this, "🔎  Buscar dirección", Ui.BLUE, v -> dp.search()));
        root.addView(Ui.btn(this, "🔗  Pegar link de Google Maps / Waze", Ui.BLUE, v -> dp.paste()));
        root.addView(Ui.btn(this, "📍  Estoy aquí (ubicación actual)", Ui.BLUE, v -> {
            dp.current("Aquí (" + Ui.hhmm(System.currentTimeMillis()) + ")");
            stayBox.setChecked(true);
        }));
        root.addView(Ui.btn(this, "🗺  Ver destino en el mapa", Ui.GREY, v -> {
            if (!dHas) { Ui.toast(this, "Primero elige un destino."); return; }
            DestPicker.showOnMap(this, dName, dLat, dLng);
        }));
        root.addView(Ui.btn(this, "⭐  Guardar destino como frecuente", Ui.GREY, v -> savePlace()));
        root.addView(Ui.hint(this, "Tip: en Google Maps o Waze toca \"Compartir\" y elige RutaSegura."));

        root.addView(Ui.title(this, "¿Cómo vas?"));
        howSp = spinner(HOW_LBL);
        root.addView(howSp);
        root.addView(Ui.hint(this, Route.enabled(this)
                ? "Se traza la ruta por calles (OpenStreetMap). Si te sales de ella más de " + Store.i(this, Store.C_CORR_M, 150)
                  + " m, se te pide el código. En micro/bus el margen es el doble."
                : "Ruta por calles desactivada en Configuración: se vigila la distancia al destino."));

        stayBox = new CheckBox(this);
        stayBox.setText("Ya estoy en el lugar: avisar si salgo de aquí");
        stayBox.setTextSize(15);
        root.addView(stayBox);

        root.addView(Ui.title(this, "3. Horarios"));
        root.addView(Ui.text(this, "¿En cuánto llegas? (si no llegas a esa hora + 15 min, se te pide el código). " +
                "La automática usa el tiempo de la ruta + 30 % + 10 min.", 14, false));
        etaSp = spinner(ETA_LBL);
        root.addView(etaSp);
        root.addView(Ui.text(this, "Recordarme volver a casa:", 14, false));
        retSp = spinner(RET_LBL);
        root.addView(retSp);

        root.addView(Ui.title(this, "4. Código de esta salida"));
        root.addView(Ui.hint(this, "Lo ingresarás cada vez que te desvíes. Se envía por SMS a tus tutores. " +
                "Puedes usar tu código personal o uno nuevo (4 a 6 dígitos). Tu código personal también sirve siempre."));
        code1 = Ui.pin(this, "Código");
        code2 = Ui.pin(this, "Repite el código");
        root.addView(code1);
        root.addView(code2);
        root.addView(Ui.btn(this, "🎲  Generar uno al azar", Ui.GREY, v -> {
            String c = String.format("%04d", new SecureRandom().nextInt(10000));
            new AlertDialog.Builder(this).setTitle("Memoriza tu código")
                    .setMessage("Tu código para esta salida es:\n\n" + c + "\n\nNo lo anotes en el teléfono.")
                    .setPositiveButton("Usar", (d, w) -> { code1.setText(c); code2.setText(c); })
                    .setNegativeButton("Otro", null).show();
        }));

        TextView sum = Ui.hint(this, "\nAl activar: tus tutores reciben un SMS con tu destino y el código. " +
                "Si te sales de la ruta, te alejas del destino, te detienes mucho rato, sales del lugar, apagas la ubicación o no llegas a tiempo, " +
                "se les envía tu ubicación (Google Maps y Waze) y se te pide el código. Si no lo ingresas en " +
                Trip.confMin(this) + " min, se activa la alerta.");
        root.addView(sum);
        root.addView(Ui.btn(this, "✔  Activar seguimiento", Ui.GREEN, v -> activate()));
    }

    private Spinner spinner(String[] items) {
        Spinner s = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(ad);
        return s;
    }

    private void setDest(String name, double lat, double lng) {
        dName = name;
        dLat = lat;
        dLng = lng;
        dHas = true;
        dIsHome = Store.b(this, Store.C_HOME_HAS, false)
                && Geo.dist(lat, lng, Store.d(this, Store.C_HOME_LAT), Store.d(this, Store.C_HOME_LNG)) < 60;
        destView.setText("📍 " + name + "\n" + Geo.coord(lat) + ", " + Geo.coord(lng));
        Ui.card(destView, Ui.BG_GREEN);
    }

    private void savePlace() {
        if (!dHas) { Ui.toast(this, "Primero elige un destino."); return; }
        EditText e = Ui.edit(this, "Nombre", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(dName);
        new AlertDialog.Builder(this).setTitle("Guardar lugar frecuente").setView(DestPicker.pad(e))
                .setPositiveButton("Guardar", (d, w) -> {
                    String n = e.getText().toString().trim();
                    Store.addPlace(this, n.isEmpty() ? dName : n, dLat, dLng);
                    Ui.toast(this, "Lugar guardado.");
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void activate() {
        int t = types.getCheckedRadioButtonId() - 1000;
        if (t < 0 || t >= TYPES.length) { Ui.toast(this, "Elige a dónde vas."); return; }
        if (!dHas) { Ui.toast(this, "Elige el destino."); return; }
        String c1 = code1.getText().toString().trim(), c2 = code2.getText().toString().trim();
        if (!c1.matches("\\d{4,6}")) { Ui.toast(this, "El código debe tener entre 4 y 6 dígitos."); return; }
        if (!c1.equals(c2)) { Ui.toast(this, "Los códigos no coinciden."); return; }
        String duress = Store.s(this, Store.C_DURESS, "");
        if (!duress.isEmpty() && Store.hash(c1).equals(duress)) {
            Ui.toast(this, "Ese es tu código de coacción. Usa otro código."); return;
        }
        if (!Perms.allBasic(this)) {
            Ui.toast(this, "Faltan permisos de ubicación, SMS o notificaciones.");
            Perms.next(this);
            return;
        }
        boolean stay = stayBox.isChecked() && !dIsHome;
        int etaM = ETA_MIN[Math.max(0, etaSp.getSelectedItemPosition())];
        int retH = RET_H[Math.max(0, retSp.getSelectedItemPosition())];
        long now = System.currentTimeMillis();
        boolean etaAuto = etaM < 0;
        long eta = (!stay && etaM > 0) ? now + etaM * 60000L : 0;
        String profile = HOW_PROF[Math.max(0, howSp.getSelectedItemPosition())];
        long ret = retH > 0 ? now + retH * 3600000L : 0;
        String type = TYPES[t];
        String missing = Perms.missing(this);
        Runnable go = () -> {
            Billing.countTrip(this);
            Trip.start(this, type, dName, true, dLat, dLng, dIsHome, stay, eta, ret, c1, profile, etaAuto);
            Ui.toast(this, "Seguimiento activo. Tus tutores fueron avisados.");
            finish();
        };
        if (!missing.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Atención")
                    .setMessage("Sin estos permisos el seguimiento puede detenerse con la pantalla apagada:\n\n" + missing)
                    .setPositiveButton("Activar igual", (d, w) -> go.run())
                    .setNegativeButton("Conceder", (d, w) -> Perms.next(this)).show();
        } else {
            go.run();
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
    }
}
