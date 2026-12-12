package cl.ekthor.rutasegura;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Vuelve a registrar la geocerca de casa y reanuda el seguimiento si el teléfono se reinicia o la app se actualiza durante una salida. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        // Android borra las geocercas al reiniciar o al apagar/prender la ubicación: se vuelve a registrar la de casa
        HomeFence.sync(c);
        if (android.location.LocationManager.PROVIDERS_CHANGED_ACTION.equals(i.getAction())) return;
        if (!Trip.active(c)) return;
        String a = i.getAction();
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) Trip.rebooted(c);
        Notif.channels(c);
        Circle.schedule(c);
        TrackingService.start(c);
    }
}
