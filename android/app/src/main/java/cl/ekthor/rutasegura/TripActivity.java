package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/** Nueva salida: tipo, destino, hora estimada, recordatorio de regreso y código. */
public class TripActivity extends Activity {

    private static final String[] TYPES = {"Volver a casa", "Fiesta", "Salida a comer", "Juntada con amigos",
            "Cita", "Trabajo / reunión", "Viaje en taxi o app", "Otro"};
    private static final String[] TYPE_LBL = {"🏠\nVolver a casa", "🎉\nFiesta", "🍽️\nSalida a comer", "👯\nAmigos",
            "❤️\nCita", "💼\nTrabajo", "🚕\nTaxi o app", "✨\nOtro"};
    private static final int[] ETA_MIN = {-1, 15, 30, 45, 60, 90, 120, 0};
    private static final String[] ETA_LBL = {"⚡ Auto", "15 min", "30 min", "45 min", "1 h", "1 h 30", "2 h", "Sin hora"};
    private static final int[] RET_H = {0, 1, 2, 3, 4, 6, 8};
    private static final String[] RET_LBL = {"No", "1 h", "2 h", "3 h", "4 h", "6 h", "8 h"};
    private static final String[] HOW_LBL = {"🚗\nAuto / app", "🚶\nA pie", "🚲\nBici", "🚌\nMicro"};
    private static final String[] HOW_PROF = {Route.CAR, Route.FOOT, Route.BIKE, Route.BUS};

    private int selType = -1, selEta = 0, selRet = 0, selHow = 0;
    private LinearLayout typeChips;
    private TextView destView;
    private CheckBox stayBox;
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
            Ui.selectChip(typeChips, 0);
        }
    }

    private void build() {
        LinearLayout root = Ui.page(this, "Nueva salida", "Tu familia te acompaña en el camino", true);

        root.addView(Ui.step(this, 1, "¿A dónde vas?"));
        typeChips = Ui.chips(this, TYPE_LBL, -1, 4, k -> {
            selType = k;
            if (k == 0 && Store.b(this, Store.C_HOME_HAS, false)) {
                setDest(Store.s(this, Store.C_HOME_NAME, "Casa"), Store.d(this, Store.C_HOME_LAT), Store.d(this, Store.C_HOME_LNG));
                dIsHome = true;
                stayBox.setChecked(false);
            }
        });
        root.addView(typeChips);

        root.addView(Ui.step(this, 2, "Destino"));
        destView = Ui.text(this, "📍  Aún no eliges destino", 16, true);
        destView.setTextColor(Ui.MUTED);
        Ui.card(destView, Ui.BG_GREY);
        root.addView(destView);
        DestPicker dp = new DestPicker(this, this::setDest);
        List<View> t = new ArrayList<>();
        t.add(Ui.tile(this, "⭐", "Casa y guardados", Ui.BG_ORANGE, v -> dp.saved()));
        t.add(Ui.tile(this, "🔎", "Buscar dirección", Ui.BG_BLUE, v -> dp.search()));
        t.add(Ui.tile(this, "🔗", "Pegar link Maps / Waze", Ui.BG_GREEN, v -> dp.paste()));
        t.add(Ui.tile(this, "📍", "Estoy aquí", Ui.BG_RED, v -> {
            dp.current("Aquí (" + Ui.hhmm(System.currentTimeMillis()) + ")");
            stayBox.setChecked(true);
        }));
        root.addView(Ui.grid(this, t));
        LinearLayout two = Ui.row(this);
        View map = Ui.btn(this, "🗺  Ver en mapa", Ui.GREY, v -> {
            if (!dHas) { Ui.toast(this, "Primero elige un destino."); return; }
            DestPicker.showOnMap(this, dName, dLat, dLng);
        });
        View save = Ui.btn(this, "💾  Guardar lugar", Ui.GREY, v -> savePlace());
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, -2, 1f);
        a.rightMargin = Ui.dp(this, 5);
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(0, -2, 1f);
        bb.leftMargin = Ui.dp(this, 5);
        two.addView(map, a);
        two.addView(save, bb);
        root.addView(two);
        root.addView(Ui.hint(this, "💡 En Google Maps o Waze toca \"Compartir\" y elige RutaSegura."));

        stayBox = new CheckBox(this);
        stayBox.setText("Ya estoy en el lugar: avisar si salgo de aquí");
        stayBox.setTextSize(15);
        stayBox.setTextColor(Ui.NAVY);
        stayBox.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.BLUE));
        root.addView(stayBox);

        root.addView(Ui.step(this, 3, "¿Cómo vas?"));
        root.addView(Ui.chips(this, HOW_LBL, 0, 4, k -> selHow = k));
        root.addView(Ui.hint(this, Route.enabled(this)
                ? "Trazamos tu ruta por calles. Si te sales más de " + Store.i(this, Store.C_CORR_M, 150)
                  + " m, te pedimos tu código (en micro, el doble)."
                : "Ruta por calles desactivada: se vigila la distancia al destino."));

        root.addView(Ui.step(this, 4, "Horarios"));
        root.addView(Ui.text(this, "¿En cuánto llegas?", 15, true));
        root.addView(Ui.chips(this, ETA_LBL, 0, 4, k -> selEta = k));
        root.addView(Ui.hint(this, "⚡ Auto calcula la hora según tu ruta. Si no llegas a tiempo, te pedimos el código."));
        TextView rt = Ui.text(this, "Recordarme volver a casa", 15, true);
        rt.setPadding(0, Ui.dp(this, 12), 0, 0);
        root.addView(rt);
        root.addView(Ui.chips(this, RET_LBL, 0, 7, k -> selRet = k));

        root.addView(Ui.step(this, 5, "Tu código de esta salida"));
        root.addView(Ui.hint(this, "Lo ingresarás si te desvías. Tus tutores también lo reciben. 4 a 6 dígitos; tu código personal sirve siempre."));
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

        LinearLayout sum = Ui.col(this);
        Ui.card(sum, Ui.BG_BLUE);
        sum.addView(Ui.text(this, "🛡️  Qué pasa al activar", 15, true));
        sum.addView(Ui.hint(this, "Tus tutores reciben tu destino y tu código. Si te sales de la ruta, te detienes mucho, " +
                "apagas la ubicación o no llegas a tiempo, reciben tu ubicación (Google Maps y Waze) y te pedimos el código. " +
                "Si no lo ingresas en " + Trip.confMin(this) + " min, se activa la alerta."));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = Ui.dp(this, 18);
        root.addView(sum, sl);
        View go = Ui.btn(this, "🛡️   Activar seguimiento", Ui.GREEN, v -> activate());
        root.addView(go);
        Ui.animChildren(root);
    }

    private void setDest(String name, double lat, double lng) {
        dName = name;
        dLat = lat;
        dLng = lng;
        dHas = true;
        dIsHome = Store.b(this, Store.C_HOME_HAS, false)
                && Geo.dist(lat, lng, Store.d(this, Store.C_HOME_LAT), Store.d(this, Store.C_HOME_LNG)) < 60;
        destView.setText("✅  " + name + "\n" + Geo.coord(lat) + ", " + Geo.coord(lng));
        destView.setTextColor(0xFF15803D);
        Ui.card(destView, Ui.BG_GREEN);
        destView.setScaleX(0.96f); destView.setScaleY(0.96f);
        destView.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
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
        int t = selType;
        if (t < 0 || t >= TYPES.length) { Ui.toast(this, "Elige a dónde vas."); Ui.shake(typeChips); return; }
        if (!dHas) { Ui.toast(this, "Elige el destino."); Ui.shake(destView); return; }
        String c1 = code1.getText().toString().trim(), c2 = code2.getText().toString().trim();
        if (!c1.matches("\\d{4,6}")) { Ui.toast(this, "El código debe tener entre 4 y 6 dígitos."); Ui.shake(code1); return; }
        if (!c1.equals(c2)) { Ui.toast(this, "Los códigos no coinciden."); Ui.shake(code2); return; }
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
        int etaM = ETA_MIN[selEta];
        int retH = RET_H[selRet];
        long now = System.currentTimeMillis();
        boolean etaAuto = etaM < 0;
        long eta = (!stay && etaM > 0) ? now + etaM * 60000L : 0;
        String profile = HOW_PROF[selHow];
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
