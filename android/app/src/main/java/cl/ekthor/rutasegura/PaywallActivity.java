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
        root = Ui.page(this, "RutaSegura Premium", "Sal tranquilo, vuelve acompañado", true);
        LinearLayout hero = Ui.cardBox(this);
        hero.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        TextView star = new TextView(this);
        star.setText("⭐");
        star.setTextSize(40);
        star.setGravity(android.view.Gravity.CENTER);
        star.setBackground(Ui.round(Ui.BG_ORANGE, Ui.dp(this, 44)));
        hero.addView(star, new LinearLayout.LayoutParams(Ui.dp(this, 88), Ui.dp(this, 88)));
        Ui.pulse(star, 1.08f, 900);
        TextView ht = Ui.text(this, "Protección completa para ti y tu familia", 18, true);
        ht.setTextColor(Ui.NAVY);
        ht.setGravity(android.view.Gravity.CENTER);
        ht.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        hero.addView(ht);
        String[] items = {"🛣  Seguimiento con ruta por calles", "🔐  Código en cada desvío y alerta a tutores",
                "🤫  Código de coacción (alerta silenciosa)", "📲  Avisos por Telegram, WhatsApp y SMS",
                "🗺  Ubicación con Google Maps y Waze", "👪  Tus tutores no pagan ni instalan nada"};
        for (String it : items) {
            TextView r = Ui.text(this, it, 15, false);
            r.setTextColor(Ui.DARK);
            r.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
            hero.addView(r, new LinearLayout.LayoutParams(-1, -2));
        }
        root.addView(hero);
        if (!Billing.active(this)) {
            TextView fs = Ui.text(this, Billing.freeStatus(this), 15, true);
            Ui.card(fs, Billing.freeLeft(this) > 0 ? Ui.BG_GREEN : Ui.BG_ORANGE);
            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
            fl.topMargin = Ui.dp(this, 12);
            root.addView(fs, fl);
        }

        TextView free = Ui.text(this, "Siempre gratis, aunque no tengas suscripción: el botón SOS, "
                + "y confirmar o terminar una salida que ya está activa.", 14, false);
        Ui.card(free, Ui.BG_GREY);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 10);
        free.setLayoutParams(lp);
        root.addView(free);

        root.addView(Ui.title(this, "Precio"));
        priceView = Ui.text(this, "Consultando precio en Google Play…", 18, true);
        priceView.setTextColor(Ui.NAVY);
        Ui.card(priceView, Ui.BG_BLUE);
        root.addView(priceView);
        msg = Ui.text(this, "", 14, false);
        msg.setTextColor(Ui.RED);
        root.addView(msg);

        root.addView(Ui.btn(this, "⭐  Suscribirme", Ui.GREEN, v -> buy()));
        root.addView(Ui.btn(this, "Ya pagué: restaurar suscripción", Ui.BLUE, v -> restore()));
        root.addView(Ui.btn(this, "Administrar o cancelar en Google Play", Ui.GREY, v ->
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Billing.manageUrl(this))))));
        root.addView(Ui.hint(this, "\nSe cobra en tu cuenta de Google Play y se renueva sola cada mes. "
                + "Puedes cancelar cuando quieras desde Google Play; sigues usándola hasta el fin del período pagado."));
        Ui.animChildren(root);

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
