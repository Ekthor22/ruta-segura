package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Bitácora: inicios, desvíos, códigos, alertas y SMS enviados. */
public class LogActivity extends Activity {

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        render();
    }

    private void render() {
        LinearLayout root = Ui.page(this);
        root.addView(Ui.btn(this, "Compartir bitácora", Ui.BLUE, v -> share()));
        root.addView(Ui.btn(this, "Borrar bitácora", Ui.GREY, v -> {
            if (Trip.active(this)) { Ui.toast(this, "No se puede borrar durante un seguimiento."); return; }
            new AlertDialog.Builder(this).setTitle("¿Borrar la bitácora?")
                    .setPositiveButton("Borrar", (d, w) -> { Store.put(this, Store.LOG, "[]"); render(); })
                    .setNegativeButton("Cancelar", null).show();
        }));
        TextView t = Ui.text(this, text(), 14, false);
        t.setTextIsSelectable(true);
        root.addView(t);
    }

    private String text() {
        JSONArray a = Store.logs(this);
        if (a.length() == 0) return "\nSin registros.";
        StringBuilder sb = new StringBuilder("\n");
        for (int k = a.length() - 1; k >= 0; k--) {
            JSONObject o = a.optJSONObject(k);
            if (o == null) continue;
            sb.append(Ui.full(o.optLong("t"))).append("\n").append(o.optString("m")).append("\n\n");
        }
        return sb.toString();
    }

    private void share() {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Bitácora RutaSegura")
                .putExtra(Intent.EXTRA_TEXT, "Bitácora RutaSegura — " + Store.name(this) + text());
        startActivity(Intent.createChooser(i, "Compartir bitácora"));
    }
}
