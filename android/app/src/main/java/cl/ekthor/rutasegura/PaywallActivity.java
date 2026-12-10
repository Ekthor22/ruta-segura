package cl.ekthor.rutasegura;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.billingclient.api.ProductDetails;

/** Pantalla de suscripción (Google Play). */
public class PaywallActivity extends Activity {

    private LinearLayout root;
    private TextView priceView, msg;
    private ProductDetails details;
    private ProductDetails.SubscriptionOfferDetails offer;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = Ui.page(this);
        TextView t = Ui.text(this, "RutaSegura Premium", 26, true);
        t.setTextColor(Ui.BLUE);
        root.addView(t);
        root.addView(Ui.text(this, "Sal tranquilo, vuelve acompañado.", 17, false));
        if (!Billing.active(this)) {
            TextView fs = Ui.text(this, Billing.freeStatus(this), 15, true);
            Ui.card(fs, Billing.freeLeft(this) > 0 ? Ui.BG_GREEN : Ui.BG_ORANGE);
            root.addView(fs);
        }

        TextView inc = Ui.text(this,
                "Incluye:\n" +
                "✔ Seguimiento en segundo plano con ruta por calles\n" +
                "✔ Código en cada desvío y alerta a tus tutores\n" +
                "✔ Código de coacción (alerta silenciosa)\n" +
                "✔ Avisos por Telegram, WhatsApp y SMS con Google Maps y Waze\n" +
                "✔ Tus tutores no necesitan pagar ni instalar nada", 15, false);
        Ui.card(inc, Ui.BG_GREEN);
        root.addView(inc);

        TextView free = Ui.text(this, "Siempre gratis, aunque no tengas suscripción: el botón SOS, "
                + "y confirmar o terminar una salida que ya está activa.", 14, false);
        Ui.card(free, Ui.BG_GREY);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 10);
        free.setLayoutParams(lp);
        root.addView(free);

        root.addView(Ui.title(this, "Precio"));
        priceView = Ui.text(this, "Consultando precio en Google Play…", 17, true);
        root.addView(priceView);
        msg = Ui.text(this, "", 14, false);
        msg.setTextColor(Ui.RED);
        root.addView(msg);

        root.addView(Ui.btn(this, "Suscribirme", Ui.GREEN, v -> buy()));
        root.addView(Ui.btn(this, "Ya pagué: restaurar suscripción", Ui.BLUE, v -> restore()));
        root.addView(Ui.btn(this, "Administrar o cancelar en Google Play", Ui.GREY, v ->
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Billing.manageUrl(this))))));
        root.addView(Ui.hint(this, "\nSe cobra en tu cuenta de Google Play y se renueva sola cada mes. "
                + "Puedes cancelar cuando quieras desde Google Play; sigues usándola hasta el fin del período pagado."));

        Billing.details(this, (pd, err) -> runOnUiThread(() -> {
            if (pd == null) { priceView.setText("Precio no disponible"); msg.setText(err); return; }
            details = pd;
            offer = Billing.bestOffer(pd);
            priceView.setText(offer == null ? "Precio no disponible" : Billing.describe(offer));
        }));
    }

    private void buy() {
        if (details == null || offer == null) { Ui.toast(this, "Espera a que cargue el precio."); return; }
        Billing.purchase(this, details, offer, (ok, m) -> runOnUiThread(() -> {
            Ui.toast(this, m);
            if (ok) finish();
            else msg.setText(m);
        }));
    }

    private void restore() {
        Ui.toast(this, "Revisando tu suscripción…");
        Billing.refresh(this, (ok, m) -> runOnUiThread(() -> {
            if (ok) { Ui.toast(this, "Suscripción activa ✓"); finish(); }
            else msg.setText("No encontramos una suscripción activa en esta cuenta de Google." + (m.isEmpty() ? "" : " " + m));
        }));
    }
}
