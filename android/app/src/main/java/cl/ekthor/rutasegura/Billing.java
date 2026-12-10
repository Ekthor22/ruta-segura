package cl.ekthor.rutasegura;

import android.app.Activity;
import android.content.Context;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Suscripción con Google Play.
 *  Producto:   rutasegura_premium  (suscripción)
 *  Plan base:  mensual             ($1.990 / mes, renovación automática)
 *  Oferta:     bienvenida          (6 meses a $1.000, solo nuevos suscriptores)
 *  Antes de pagar: 10 salidas gratis desde la descarga.
 *
 * Reglas de seguridad: la suscripción solo se exige para INICIAR una salida.
 * Nunca se corta una salida activa, ni el SOS, ni confirmar/terminar con el código.
 */
final class Billing {
    private Billing() {}

    static final String PRODUCT_ID = "rutasegura_premium";
    static final String BASE_PLAN = "mensual";
    static final String WELCOME_OFFER = "bienvenida";

    static final String K_ACTIVE = "sub_active";
    static final String K_CHECKED = "sub_checked";
    private static final long OFFLINE_GRACE_MS = 10L * 24 * 60 * 60 * 1000;   // 10 días sin poder verificar

    interface Done { void run(boolean ok, String msg); }
    interface DetailsCb { void onDetails(ProductDetails pd, String error); }

    private static BillingClient client;
    private static Done pendingPurchaseCb;

    /** La versión de GitHub (testers) no exige suscripción; la de Play sí. */
    static boolean required() { return BuildConfig.REQUIRE_SUB; }

    static boolean active(Context c) {
        if (!required()) return true;
        if (!Store.b(c, K_ACTIVE, false)) return false;
        long checked = Store.l(c, K_CHECKED, 0);
        return System.currentTimeMillis() - checked < OFFLINE_GRACE_MS;
    }

    static final int FREE_TRIPS = 10;
    static final String K_FREE_USED = "free_trips_used";

    /** Salidas gratis que le quedan (10 desde la descarga). */
    static int freeLeft(Context c) {
        int used = Math.max(Store.i(c, K_FREE_USED, 0), Store.i(c, Server.K_FREE, 0));   // el servidor recuerda aunque reinstale
        return Math.max(0, FREE_TRIPS - used);
    }

    /** ¿Puede iniciar una salida nueva? Con suscripción, o mientras le queden salidas gratis.
     *  Las salidas activas y el SOS nunca se bloquean. */
    static boolean canStartTrip(Context c) { return active(c) || freeLeft(c) > 0; }

    /** Descuenta una salida gratis (solo si no tiene suscripción). */
    static void countTrip(Context c) {
        if (required() && !active(c)) {
            Store.putI(c, K_FREE_USED, Math.max(Store.i(c, K_FREE_USED, 0), Store.i(c, Server.K_FREE, 0)) + 1);
            Server.useFreeAsync(c);
        }
    }

    /** Texto de estado para mostrar en pantalla. */
    static String freeStatus(Context c) {
        int left = freeLeft(c);
        if (left > 0) return "Te quedan " + left + " de " + FREE_TRIPS + " salidas gratis. "
                + "Desde la salida " + (FREE_TRIPS + 1) + ": $1.000 al mes por 6 meses.";
        return "Usaste tus " + FREE_TRIPS + " salidas gratis. Suscríbete para seguir iniciando salidas: "
                + "$1.000 al mes por 6 meses. El SOS funciona siempre.";
    }

    private static synchronized BillingClient client(Context ctx) {
        if (client == null) {
            final Context app = ctx.getApplicationContext();
            client = BillingClient.newBuilder(app)
                    .setListener((result, purchases) -> {
                        boolean ok = false;
                        String msg;
                        if (result.getResponseCode() == BillingClient.BillingResponseCode.OK && purchases != null) {
                            for (Purchase p : purchases) ok |= handle(app, p);
                            msg = ok ? "¡Suscripción activa! Gracias." : "La compra quedó pendiente de pago.";
                        } else if (result.getResponseCode() == BillingClient.BillingResponseCode.USER_CANCELED) {
                            msg = "Compra cancelada.";
                        } else if (result.getResponseCode() == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
                            Store.putB(app, K_ACTIVE, true);
                            Store.putL(app, K_CHECKED, System.currentTimeMillis());
                            ok = true;
                            msg = "Ya tienes la suscripción activa.";
                        } else {
                            msg = "No se pudo completar la compra (" + result.getDebugMessage() + ").";
                        }
                        Done cb = pendingPurchaseCb;
                        pendingPurchaseCb = null;
                        if (cb != null) cb.run(ok, msg);
                    })
                    .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                    .enableAutoServiceReconnection()
                    .build();
        }
        return client;
    }

    private static void connect(Context c, Runnable onReady, Done onFail) {
        BillingClient bc = client(c);
        if (bc.isReady()) { onReady.run(); return; }
        bc.startConnection(new BillingClientStateListener() {
            @Override public void onBillingSetupFinished(BillingResult r) {
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) onReady.run();
                else onFail.run(false, "Google Play no está disponible (" + r.getResponseCode() + ").");
            }
            @Override public void onBillingServiceDisconnected() {}
        });
    }

    /** Marca la suscripción activa y la confirma ante Google (obligatorio dentro de 3 días). */
    private static boolean handle(Context c, Purchase p) {
        if (!p.getProducts().contains(PRODUCT_ID)) return false;
        if (p.getPurchaseState() != Purchase.PurchaseState.PURCHASED) return false;
        Store.putB(c, K_ACTIVE, true);
        Store.putL(c, K_CHECKED, System.currentTimeMillis());
        if (!p.isAcknowledged()) {
            client(c).acknowledgePurchase(AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(p.getPurchaseToken()).build(), r -> {});
        }
        return true;
    }

    /** Revisa con Google Play si la suscripción sigue vigente (al abrir la app). */
    static void refresh(Context c, Done cb) {
        if (!required()) { if (cb != null) cb.run(true, ""); return; }
        connect(c, () -> client(c).queryPurchasesAsync(
                QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build(),
                (r, purchases) -> {
                    if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) {
                        if (cb != null) cb.run(active(c), "");
                        return;
                    }
                    boolean any = false;
                    for (Purchase p : purchases) any |= handle(c, p);
                    if (!any) Store.putB(c, K_ACTIVE, false);
                    Store.putL(c, K_CHECKED, System.currentTimeMillis());
                    if (cb != null) cb.run(any, "");
                }), (ok, msg) -> { if (cb != null) cb.run(active(c), msg); });
    }

    static void details(Context c, DetailsCb cb) {
        connect(c, () -> {
            QueryProductDetailsParams params = QueryProductDetailsParams.newBuilder()
                    .setProductList(Collections.singletonList(QueryProductDetailsParams.Product.newBuilder()
                            .setProductId(PRODUCT_ID).setProductType(BillingClient.ProductType.SUBS).build()))
                    .build();
            client(c).queryProductDetailsAsync(params, (r, result) -> {
                List<ProductDetails> list = result == null ? null : result.getProductDetailsList();
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK && list != null && !list.isEmpty()) {
                    cb.onDetails(list.get(0), null);
                } else {
                    cb.onDetails(null, "No se encontró la suscripción en Google Play (" + r.getDebugMessage() + ").");
                }
            });
        }, (ok, msg) -> cb.onDetails(null, msg));
    }

    /** Elige la oferta de bienvenida si el usuario la tiene disponible; si no, el plan base. */
    static ProductDetails.SubscriptionOfferDetails bestOffer(ProductDetails pd) {
        List<ProductDetails.SubscriptionOfferDetails> offers = pd.getSubscriptionOfferDetails();
        if (offers == null || offers.isEmpty()) return null;
        ProductDetails.SubscriptionOfferDetails base = null;
        for (ProductDetails.SubscriptionOfferDetails o : offers) {
            if (WELCOME_OFFER.equals(o.getOfferId())) return o;
            if (o.getOfferId() == null && BASE_PLAN.equals(o.getBasePlanId())) base = o;
        }
        return base != null ? base : offers.get(0);
    }

    /** Describe las fases de precio: "7 días gratis · luego $1.000 al mes por 6 meses · después $1.990 al mes". */
    static String describe(ProductDetails.SubscriptionOfferDetails o) {
        List<String> parts = new ArrayList<>();
        for (ProductDetails.PricingPhase ph : o.getPricingPhases().getPricingPhaseList()) {
            String period = period(ph.getBillingPeriod());
            if (ph.getPriceAmountMicros() == 0) {
                parts.add(periodLong(ph.getBillingPeriod(), Math.max(1, ph.getBillingCycleCount())) + " gratis");
            } else if (ph.getRecurrenceMode() == ProductDetails.RecurrenceMode.INFINITE_RECURRING) {
                parts.add(ph.getFormattedPrice() + " " + period + " hasta que canceles");
            } else {
                parts.add(ph.getFormattedPrice() + " " + period + " por " + periodLong(ph.getBillingPeriod(), ph.getBillingCycleCount()));
            }
        }
        return String.join("\nluego ", parts);
    }

    private static String period(String iso) {
        if (iso == null) return "";
        if (iso.endsWith("M") && iso.equals("P1M")) return "al mes";
        if (iso.equals("P1Y")) return "al año";
        if (iso.equals("P1W")) return "a la semana";
        return "cada " + periodLong(iso, 1);
    }

    /** P1M x 6 → "6 meses", P7D → "7 días", P1W → "1 semana". */
    private static String periodLong(String iso, int cycles) {
        if (iso == null || iso.length() < 3) return "";
        int n;
        try { n = Integer.parseInt(iso.substring(1, iso.length() - 1)) * Math.max(1, cycles); } catch (Exception e) { return iso; }
        char u = iso.charAt(iso.length() - 1);
        switch (u) {
            case 'D': return n + (n == 1 ? " día" : " días");
            case 'W': return n + (n == 1 ? " semana" : " semanas");
            case 'M': return n + (n == 1 ? " mes" : " meses");
            case 'Y': return n + (n == 1 ? " año" : " años");
            default: return String.format(Locale.US, "%s", iso);
        }
    }

    static void purchase(Activity a, ProductDetails pd, ProductDetails.SubscriptionOfferDetails offer, Done cb) {
        pendingPurchaseCb = cb;
        BillingFlowParams.ProductDetailsParams pdp = BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(pd).setOfferToken(offer.getOfferToken()).build();
        BillingFlowParams fp = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(Collections.singletonList(pdp)).build();
        BillingResult r = client(a).launchBillingFlow(a, fp);
        if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) {
            pendingPurchaseCb = null;
            cb.run(false, "No se pudo abrir el pago (" + r.getDebugMessage() + ").");
        }
    }

    static String manageUrl(Context c) {
        return "https://play.google.com/store/account/subscriptions?sku=" + PRODUCT_ID + "&package=" + c.getPackageName();
    }
}
