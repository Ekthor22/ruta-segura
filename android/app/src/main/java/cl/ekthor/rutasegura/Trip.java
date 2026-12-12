package cl.ekthor.rutasegura;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.location.Location;
import android.os.BatteryManager;

/**
 * Lógica del seguimiento. Todo el estado vive en Store (claves "t_") para sobrevivir
 * a reinicios del servicio o del teléfono.
 *
 * Modos:  RUTA  = en camino al destino (detecta alejamiento, detención y atraso)
 *         PERM  = en el lugar (fiesta, comida…): detecta si sale del lugar
 *         LIBRE = sin destino (SOS sin viaje)
 * Estados: NORMAL, VERIFY (esperando código), ALERT (tutores alertados)
 */
final class Trip {
    private Trip() {}

    static final String RUTA = "RUTA", PERM = "PERM", LIBRE = "LIBRE";
    static final String NORMAL = "NORMAL", VERIFY = "VERIFY", ALERT = "ALERT";

    static final int R_OK = 0, R_DURESS = 1, R_WRONG = 2;

    // Claves del viaje
    static final String ACTIVE = "t_active", TYPE = "t_type", DEST = "t_dest", HAS_DEST = "t_hasDest",
            DLAT = "t_dlat", DLNG = "t_dlng", IS_HOME = "t_isHome", MODE = "t_mode", CODE = "t_codeHash",
            START = "t_start", ETA = "t_eta", ETA_WARNED = "t_etaWarned", RETURN_AT = "t_returnAt",
            MIN_DIST = "t_minDist", LAT = "t_lat", LNG = "t_lng", ACC = "t_acc", FIX = "t_fix",
            MLAT = "t_mlat", MLNG = "t_mlng", MTIME = "t_mtime", STATE = "t_state", DEADLINE = "t_deadline",
            REASON = "t_reason", ATTEMPTS = "t_attempts", SILENT = "t_silent", HIDDEN = "t_hidden", SOS = "t_sos",
            DEVS = "t_devs", LAST_CHECKIN = "t_lastCheckin", LAST_ALERT = "t_lastAlert", LOW_BAT = "t_lowBat",
            NO_GPS = "t_noGps", LOC_OFF = "t_locOff", ETA_AUTO = "t_etaAuto", D0 = "t_d0", CHK_MIN = "t_chkMin";

    // ---- Consultas ----
    static boolean active(Context c) { return Store.b(c, ACTIVE, false); }
    static String state(Context c) { return Store.s(c, STATE, NORMAL); }
    static boolean silent(Context c) { return Store.b(c, SILENT, false); }
    static boolean hidden(Context c) { return Store.b(c, HIDDEN, false); }
    static boolean discreet(Context c) { return silent(c) || hidden(c); }
    /** Lo que ve el usuario (o quien tenga el teléfono): bajo coacción parece todo normal / terminado. */
    static boolean visibleActive(Context c) { return active(c) && !hidden(c); }
    static String visibleState(Context c) { return silent(c) ? NORMAL : state(c); }
    static String mode(Context c) { return Store.s(c, MODE, LIBRE); }
    static boolean hasDest(Context c) { return Store.b(c, HAS_DEST, false); }
    static String dest(Context c) { return Store.s(c, DEST, ""); }
    static int devM(Context c) { return Store.i(c, Store.C_DEV_M, 400); }
    static int arrM(Context c) { return Store.i(c, Store.C_ARR_M, 150); }
    static int stayM(Context c) { return Store.i(c, Store.C_STAY_M, 200); }
    static int confMin(Context c) { return Store.i(c, Store.C_CONF_MIN, 3); }
    static int stopMin(Context c) { return Store.i(c, Store.C_STOP_MIN, 20); }
    static int checkMin(Context c) {
        int t = Store.i(c, CHK_MIN, -1);     // la salida automática fija su propio intervalo
        return t >= 0 ? t : Store.i(c, Store.C_CHECK_MIN, 0);
    }
    static int alertMin(Context c) { return Math.max(1, Store.i(c, Store.C_ALERT_MIN, 3)); }

    static boolean hasFix(Context c) { return Store.l(c, FIX, 0) > 0; }

    static float distToDest(Context c) {
        if (!hasDest(c) || !hasFix(c)) return -1;
        return Geo.dist(Store.d(c, LAT), Store.d(c, LNG), Store.d(c, DLAT), Store.d(c, DLNG));
    }

    static int battery(Context c) {
        try {
            Intent b = c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return -1;
            int lv = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            return lv < 0 ? -1 : Math.round(lv * 100f / sc);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Bloque de ubicación para SMS: links de Google Maps y Waze + precisión, hora y batería. */
    static String locBlock(Context c) {
        double lat, lng;
        long fix = Store.l(c, FIX, 0);
        float acc = Store.f(c, ACC, 0);
        if (fix > 0) {
            lat = Store.d(c, LAT);
            lng = Store.d(c, LNG);
        } else {
            Location l = Geo.lastKnown(c);
            if (l == null) return "\nUbicacion: aun sin senal GPS." + batLine(c);
            lat = l.getLatitude(); lng = l.getLongitude(); fix = l.getTime(); acc = l.getAccuracy();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("\nGoogle Maps: ").append(Geo.maps(lat, lng));
        sb.append("\nWaze: ").append(Geo.waze(lat, lng));
        sb.append("\nPrecision ").append(Math.round(acc)).append(" m, ").append(Ui.hhmm(fix));
        float d = distToDest(c);
        if (d >= 0) sb.append(", a ").append(Geo.fmt(d)).append(" de ").append(dest(c));
        sb.append(batLine(c));
        sb.append(Server.viewLine(c));
        return sb.toString();
    }

    private static String batLine(Context c) {
        int b = battery(c);
        return b >= 0 ? ", bateria " + b + "%" : "";
    }

    static String modeLabel(Context c) {
        switch (mode(c)) {
            case RUTA: return "En camino";
            case PERM: return "En el lugar (vigilando que no salga)";
            default: return "Sin destino";
        }
    }

    static String shortStatus(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append(Store.s(c, TYPE, "Salida"));
        if (hasDest(c)) sb.append(" → ").append(dest(c));
        float d = distToDest(c);
        if (d >= 0) sb.append(" · ").append(Geo.fmt(d));
        sb.append(" · ").append(PERM.equals(mode(c)) ? "en el lugar" : RUTA.equals(mode(c)) ? "en camino" : "libre");
        if (RUTA.equals(mode(c)) && Route.has(c)) {
            float off = Store.f(c, Route.OFF_D, -1f);
            sb.append(off >= 0 && off > Route.corridor(c) ? " · FUERA DE RUTA" : " · en ruta");
        }
        String st = visibleState(c);
        if (VERIFY.equals(st)) sb.append(" · ESPERANDO TU CÓDIGO");
        if (ALERT.equals(st)) sb.append(" · ALERTA ENVIADA");
        return sb.toString();
    }

    // ---- Inicio ----
    static void start(Context c, String type, String destName, boolean hasDest, double lat, double lng,
                      boolean isHome, boolean stay, long eta, long returnAt, String code,
                      String profile, boolean etaAuto) {
        Store.clearPrefix(c, "t_");
        long now = System.currentTimeMillis();
        android.content.SharedPreferences.Editor e = Store.sp(c).edit();
        e.putBoolean(ACTIVE, true)
                .putString(TYPE, type)
                .putString(DEST, destName)
                .putBoolean(HAS_DEST, hasDest)
                .putLong(DLAT, Double.doubleToRawLongBits(lat))
                .putLong(DLNG, Double.doubleToRawLongBits(lng))
                .putBoolean(IS_HOME, isHome)
                .putString(MODE, hasDest ? (stay ? PERM : RUTA) : LIBRE)
                .putString(CODE, code == null || code.isEmpty() ? "" : Store.hash(code))
                .putLong(START, now)
                .putLong(ETA, eta)
                .putLong(RETURN_AT, returnAt)
                .putFloat(MIN_DIST, -1f)
                .putLong(MTIME, now)
                .putString(STATE, NORMAL)
                .putLong(LAST_CHECKIN, now)
                .putString(Route.PROFILE, profile == null ? Route.CAR : profile)
                .putBoolean(ETA_AUTO, etaAuto && !stay)
                .commit();

        String name = Store.name(c);
        StringBuilder m = new StringBuilder("RutaSegura: ").append(name).append(" activo seguimiento");
        if (hasDest) {
            if (stay) m.append(". Esta en ").append(destName).append(" (").append(type).append("); te avisaremos si sale del lugar.");
            else m.append(" (").append(type).append(") hacia ").append(destName).append(".");
            if (eta > 0) m.append(" Llegada aprox. ").append(Ui.hhmm(eta)).append(".");
            if (!stay) m.append(" Va ").append(Route.label(profile)).append(".");
        } else {
            m.append(".");
        }
        if (code != null && !code.isEmpty()) m.append("\nCodigo de verificacion de esta salida: ").append(code)
                .append(" (pideselo si lo llamas para confirmar que es el/ella).");
        m.append("\nSi se desvia recibiras su ubicacion para abrir en Google Maps o Waze.");
        if (hasDest) {
            Location from = Geo.lastKnown(c);
            if (!stay && from != null && now - from.getTime() < 10 * 60000L) {
                m.append("\nRuta esperada: ").append(Geo.mapsRoute(from.getLatitude(), from.getLongitude(), lat, lng,
                        Route.travelMode(profile)));
            } else {
                m.append("\nDestino: ").append(Geo.maps(lat, lng));
            }
        }
        final String startMsg = m.toString();
        final String what = type + (hasDest ? " → " + destName : "");
        final boolean notify = Store.b(c, Store.C_SMS_START, true);
        // Primero se registra la salida en el servidor (si hay), para incluir el link del mapa en vivo
        Server.tripStartAsync(c, () -> {
            if (notify) {
                int n = Sms.sendAll(c, startMsg + Server.viewLine(c));
                Store.log(c, "Inicio: " + what + ". Aviso a " + n + " tutor(es).");
            } else {
                Store.log(c, "Inicio: " + what + " (sin aviso de inicio).");
            }
        });
        TrackingService.start(c);
    }

    // ---- Ruta Segura Go: salida automática al dejar el perímetro de casa ----
    static void startAuto(Context c, String type, boolean night) {
        Store.clearPrefix(c, "t_");
        long now = System.currentTimeMillis();
        Store.sp(c).edit()
                .putBoolean(ACTIVE, true)
                .putString(TYPE, type)
                .putString(DEST, "")
                .putBoolean(HAS_DEST, false)
                .putString(MODE, LIBRE)
                .putString(CODE, "")
                .putLong(START, now)
                .putFloat(MIN_DIST, -1f)
                .putLong(MTIME, now)
                .putString(STATE, NORMAL)
                .putLong(LAST_CHECKIN, now)
                .putBoolean(HomeFence.T_AUTO, true)
                .putInt(CHK_MIN, night ? 5 : 10)
                .commit();
        String name = Store.name(c);
        String hora = Ui.hhmm(now);
        final String msg = night
                ? "🚨 ALERTA RutaSegura Go: " + name + " SALIO DE CASA en horario nocturno (" + hora + ") sin avisar. "
                    + "Se activo solo el seguimiento. Llamalo/a o acude." + locBlock(c)
                    + "\nSe enviara su ubicacion cada 5 min hasta que vuelva a casa."
                : "RutaSegura Go: " + name + " salio de casa (" + hora + "). Se activo solo el seguimiento." + locBlock(c)
                    + "\nSe enviara su ubicacion cada 10 min y te avisaremos cuando vuelva a casa.";
        Server.tripStartAsync(c, () -> {
            int n = Sms.sendAll(c, msg + Server.viewLine(c));
            Store.log(c, "Ruta Segura Go: seguimiento automático" + (night ? " (nocturno, URGENTE)" : "")
                    + ". Aviso a " + n + " tutor(es).");
        });
        Notif.info(c, "Ruta Segura Go activado", "Saliste de casa: tus tutores te acompañan. Termina solo al volver a casa.", null);
        TrackingService.start(c);
    }

    /** Fin de la salida automática al volver a casa. */
    static void autoBackHome(Context c) {
        if (!active(c) || !Store.b(c, HomeFence.T_AUTO, false)) return;
        if (!NORMAL.equals(state(c)) || discreet(c)) return;   // con alerta/SOS sigue hasta ingresar el código
        Sms.sendAll(c, "RutaSegura Go: ✅ " + Store.name(c) + " volvio a casa (" + Ui.hhmm(System.currentTimeMillis())
                + "). Seguimiento automatico terminado.");
        Store.log(c, "Ruta Segura Go: volvió a casa. Seguimiento terminado.");
        Notif.info(c, "De vuelta en casa ✓", "Avisamos a tus tutores. Seguimiento terminado.", null);
        end(c);
    }

    // ---- Ubicación ----
    static void onLocation(Context c, Location loc) {
        if (!active(c) || loc == null) return;
        long now = System.currentTimeMillis();
        float acc = loc.hasAccuracy() ? loc.getAccuracy() : 999f;
        long lastFix = Store.l(c, FIX, 0);
        float lastAcc = Store.f(c, ACC, 999f);
        // Descarta lecturas malas si hay una buena reciente
        if (acc > 150 && now - lastFix < 120000) return;
        if (lastFix > 0 && now - lastFix < 20000 && acc > lastAcc + 30) return;

        double lat = loc.getLatitude(), lng = loc.getLongitude();
        android.content.SharedPreferences.Editor e = Store.sp(c).edit();
        e.putLong(LAT, Double.doubleToRawLongBits(lat)).putLong(LNG, Double.doubleToRawLongBits(lng))
                .putFloat(ACC, acc).putLong(FIX, now).putBoolean(NO_GPS, false);
        double mlat = Store.d(c, MLAT), mlng = Store.d(c, MLNG);
        if ((mlat == 0 && mlng == 0) || Geo.dist(lat, lng, mlat, mlng) > Math.max(60f, acc)) {
            e.putLong(MLAT, Double.doubleToRawLongBits(lat)).putLong(MLNG, Double.doubleToRawLongBits(lng)).putLong(MTIME, now);
        }
        e.commit();

        // Ruta Segura Go: respaldo por GPS de la vuelta a casa (por si la geocerca tarda)
        if (Store.b(c, HomeFence.T_AUTO, false) && acc <= 80 && Store.b(c, Store.C_HOME_HAS, false)
                && now - Store.l(c, START, now) > 3 * 60000L
                && Geo.dist(lat, lng, Store.d(c, Store.C_HOME_LAT), Store.d(c, Store.C_HOME_LNG))
                   <= Math.max(50f, HomeFence.radius(c) * 0.6f)) {
            autoBackHome(c);
            return;
        }

        if (!hasDest(c) || acc > 80) return;
        if (!NORMAL.equals(state(c))) return;

        float d = Geo.dist(lat, lng, Store.d(c, DLAT), Store.d(c, DLNG));
        String mode = mode(c);
        if (RUTA.equals(mode)) {
            if (Store.f(c, D0, -1f) < 0) Store.putF(c, D0, d);
            if (d <= arrM(c)) { arrive(c); return; }
            if (Route.has(c)) {
                // Ruta por calles: vigilar el corredor (2 lecturas seguidas fuera, para evitar saltos del GPS)
                float off = Route.distTo(c, lat, lng);
                Store.putF(c, Route.OFF_D, off);
                if (off >= 0 && off > Route.corridor(c) + acc) {
                    int n = Store.i(c, Route.OFF, 0) + 1;
                    Store.putI(c, Route.OFF, n);
                    if (n >= 2) {
                        Store.putI(c, Route.OFF, 0);
                        triggerVerify(c, "se salio de la ruta trazada hacia " + dest(c) + " (esta a " + Geo.fmt(off) + " de la ruta)");
                    }
                } else {
                    Store.putI(c, Route.OFF, 0);
                }
            } else {
                Route.recalcAsync(c);
                float min = Store.f(c, MIN_DIST, -1f);
                if (min < 0 || d < min) {
                    Store.putF(c, MIN_DIST, d);
                } else if (d - min > devM(c) + acc) {
                    triggerVerify(c, "se aleja de " + dest(c) + " (" + Geo.fmt(d - min) + " mas lejos que su punto mas cercano)");
                }
            }
        } else if (PERM.equals(mode)) {
            if (d > stayM(c) + Math.max(acc, 30f)) {
                triggerVerify(c, "salio de " + dest(c) + " (esta a " + Geo.fmt(d) + ")");
            }
        }
    }

    private static void arrive(Context c) {
        String name = Store.name(c);
        if (Store.b(c, IS_HOME, false)) {
            Sms.sendAll(c, "RutaSegura: " + name + " llego bien a casa (" + Ui.hhmm(System.currentTimeMillis()) + "). Seguimiento terminado.");
            Store.log(c, "Llegó a casa. Seguimiento terminado.");
            Notif.info(c, "Llegaste a casa ✓", "Avisamos a tus tutores. Seguimiento terminado.", null);
            end(c);
            return;
        }
        Store.put(c, MODE, PERM);
        if (Store.b(c, Store.C_SMS_ARRIVE, true)) {
            Sms.sendAll(c, "RutaSegura: " + name + " llego a " + dest(c) + " (" + Ui.hhmm(System.currentTimeMillis())
                    + "). Ahora se vigila que no salga del lugar sin confirmar.");
        }
        Store.log(c, "Llegó a " + dest(c) + ". Modo: en el lugar.");
        Notif.info(c, "Llegaste a " + dest(c), "Si sales del lugar se te pedirá tu código. " +
                "Cuando vuelvas, usa \"Ir a casa\".", null);
    }

    // ---- Revisión periódica (cada ~20 s desde el servicio) ----
    static void onTick(Context c) {
        if (!active(c)) return;
        long now = System.currentTimeMillis();
        String st = state(c);
        String mode = mode(c);
        String name = Store.name(c);

        if (VERIFY.equals(st) && now > Store.l(c, DEADLINE, Long.MAX_VALUE)) {
            toAlert(c, "NO confirmo su codigo dentro de " + confMin(c) + " min tras desviarse (" + Store.s(c, REASON, "") + ")");
            st = ALERT;
        } else if (ALERT.equals(st) && now - Store.l(c, LAST_ALERT, 0) >= alertMin(c) * 60000L) {
            Store.putL(c, LAST_ALERT, now);
            String head = silent(c)
                    ? "EMERGENCIA SILENCIOSA (continua): ubicacion actual de " + name + "."
                    : (Store.b(c, SOS, false) ? "SOS (continua): ubicacion actual de " + name + "."
                    : "ALERTA (continua): " + name + " aun no confirma. Ubicacion actual:");
            Sms.sendAll(c, "RutaSegura " + head + locBlock(c));
            Store.log(c, "Ubicación de alerta reenviada a tutores.");
        }

        if (RUTA.equals(mode) && hasDest(c) && !Route.has(c)) Route.recalcAsync(c);

        if (NORMAL.equals(st) && RUTA.equals(mode) && hasDest(c)) {
            int stop = stopMin(c);
            if (stop > 0 && hasFix(c) && now - Store.l(c, MTIME, now) > stop * 60000L) {
                Store.putL(c, MTIME, now);
                triggerVerify(c, "lleva " + stop + " min detenido/a sin avanzar hacia " + dest(c));
                st = state(c);
            }
            long eta = Store.l(c, ETA, 0);
            if (NORMAL.equals(st) && eta > 0 && !Store.b(c, ETA_WARNED, false) && now > eta + 15 * 60000L) {
                Store.putB(c, ETA_WARNED, true);
                triggerVerify(c, "no ha llegado a " + dest(c) + " a la hora estimada (" + Ui.hhmm(eta) + ")");
            }
        }

        // Reporte periódico opcional
        int chk = checkMin(c);
        if (chk > 0 && NORMAL.equals(state(c)) && now - Store.l(c, LAST_CHECKIN, now) >= chk * 60000L) {
            Store.putL(c, LAST_CHECKIN, now);
            Sms.sendAll(c, "RutaSegura: reporte de " + name + " (" + modeLabel(c) + ")." + locBlock(c));
            Store.log(c, "Reporte periódico enviado.");
        }

        // Recordatorio de regreso
        long ret = Store.l(c, RETURN_AT, 0);
        if (ret > 0 && now > ret) {
            Store.putL(c, RETURN_AT, 0);
            Notif.info(c, "¿Hora de volver?", "Toca para cambiar el destino a Casa (te pedirá tu código).", "home");
        }

        // Batería baja
        if (Store.b(c, Store.C_BATT, true) && !Store.b(c, LOW_BAT, false)) {
            int b = battery(c);
            if (b >= 0 && b <= 15) {
                Store.putB(c, LOW_BAT, true);
                Sms.sendAll(c, "RutaSegura: a " + name + " le queda " + b + "% de bateria. Ultima ubicacion:" + locBlock(c));
                Store.log(c, "Batería baja (" + b + "%): ubicación enviada a tutores.");
            }
        }

        // Sin señal de ubicación
        long ref = Math.max(Store.l(c, FIX, 0), Store.l(c, START, now));
        if (now - ref > 10 * 60000L && !Store.b(c, NO_GPS, false)) {
            Store.putB(c, NO_GPS, true);
            Store.log(c, "Sin señal de ubicación hace 10 min.");
        }
    }

    // ---- Desvío ----
    static void triggerVerify(Context c, String reason) {
        if (!active(c) || !NORMAL.equals(state(c))) return;
        long now = System.currentTimeMillis();
        Store.sp(c).edit()
                .putString(STATE, VERIFY)
                .putLong(DEADLINE, now + confMin(c) * 60000L)
                .putString(REASON, reason)
                .putInt(ATTEMPTS, 0)
                .putInt(DEVS, Store.i(c, DEVS, 0) + 1)
                .commit();
        Store.log(c, "Desvío: " + reason);
        int n = Sms.sendAll(c, "RutaSegura: " + Store.name(c) + " " + reason + ". Se le pidio confirmar con su codigo (" + confMin(c) + " min)." + locBlock(c));
        Store.log(c, "Ubicación enviada a " + n + " tutor(es). Esperando código.");
        Notif.verify(c, Store.name(c) + ": " + reason);
    }

    static void toAlert(Context c, String reason) {
        long now = System.currentTimeMillis();
        Store.sp(c).edit().putString(STATE, ALERT).putLong(LAST_ALERT, now).commit();
        Sms.sendAll(c, "ALERTA RutaSegura: " + Store.name(c) + " " + reason + "." + locBlock(c)
                + "\nSe enviara su ubicacion cada " + alertMin(c) + " min hasta que confirme. Intenta llamarlo/a.");
        Store.log(c, "ALERTA a tutores: " + reason);
        Notif.alert(c, "Tus tutores recibieron tu ubicación. Si estás bien, ingresa tu código.");
    }

    /** Ubicación de "Ubicación ahora" (sin cambiar el estado). */
    static void sendNow(Context c) {
        Sms.sendAll(c, "RutaSegura: " + Store.name(c) + " te comparte su ubicacion." + locBlock(c));
        Store.log(c, "Ubicación enviada manualmente a tutores.");
    }

    static void locationOff(Context c) {
        if (!active(c) || Store.b(c, LOC_OFF, false)) return;
        Store.putB(c, LOC_OFF, true);
        Store.log(c, "Se desactivó la ubicación del teléfono.");
        if (NORMAL.equals(state(c))) triggerVerify(c, "desactivo la ubicacion del telefono");
        else Sms.sendAll(c, "RutaSegura: el telefono de " + Store.name(c) + " desactivo la ubicacion. Ultima posicion:" + locBlock(c));
    }

    static void locationOn(Context c) {
        if (Store.b(c, LOC_OFF, false)) {
            Store.putB(c, LOC_OFF, false);
            Store.log(c, "Ubicación del teléfono activada nuevamente.");
        }
    }

    static void shutdown(Context c) {
        if (!active(c)) return;
        Store.log(c, "El teléfono se está apagando.");
        Sms.sendAll(c, "RutaSegura: el telefono de " + Store.name(c) + " se esta APAGANDO. Ultima ubicacion:" + locBlock(c));
    }

    static void rebooted(Context c) {
        if (!active(c)) return;
        Store.log(c, "Teléfono reiniciado: seguimiento reanudado.");
        Sms.sendAll(c, "RutaSegura: el telefono de " + Store.name(c) + " se reinicio. El seguimiento continua." + locBlock(c));
    }

    // ---- SOS ----
    static void sos(Context c) {
        boolean wasActive = active(c);
        if (!wasActive) {
            // SOS sin salida activa: se arma un seguimiento sin destino (se cancela con el código personal)
            Store.clearPrefix(c, "t_");
            long now = System.currentTimeMillis();
            Store.sp(c).edit().putBoolean(ACTIVE, true).putString(TYPE, "SOS").putBoolean(HAS_DEST, false)
                    .putString(MODE, LIBRE).putString(CODE, "").putLong(START, now).putLong(MTIME, now)
                    .putFloat(MIN_DIST, -1f).putString(STATE, NORMAL).commit();
        }
        long now = System.currentTimeMillis();
        Store.sp(c).edit().putString(STATE, ALERT).putBoolean(SOS, true).putBoolean(HIDDEN, false)
                .putLong(LAST_ALERT, now).commit();
        int n = Sms.sendAll(c, "SOS RutaSegura: " + Store.name(c) + " PIDE AYUDA. Llamalo/a o acude." + locBlock(c)
                + "\nSe enviara su ubicacion cada " + alertMin(c) + " min.");
        Store.log(c, "SOS enviado a " + n + " tutor(es).");
        Notif.alert(c, "SOS enviado. Para cancelarlo ingresa tu código.");
        if (!wasActive) {
            Server.tripStartAsync(c, null);
            TrackingService.start(c);
        }
    }

    // ---- Código ----
    static int attemptsLeft(Context c) { return Math.max(0, 3 - Store.i(c, ATTEMPTS, 0)); }

    /** Verifica el código. R_DURESS se muestra en pantalla igual que R_OK. */
    static int submitCode(Context c, String code) {
        String h = Store.hash(code);
        String trip = Store.s(c, CODE, "");
        String personal = Store.s(c, Store.C_PERSONAL, "");
        String duress = Store.s(c, Store.C_DURESS, "");
        String name = Store.name(c);
        String st = state(c);

        if ((!trip.isEmpty() && h.equals(trip)) || (!personal.isEmpty() && h.equals(personal))) {
            boolean wasSilent = silent(c);
            String reason = Store.s(c, REASON, "");
            long now = System.currentTimeMillis();
            android.content.SharedPreferences.Editor e = Store.sp(c).edit();
            e.putString(STATE, NORMAL).putBoolean(SILENT, false).putBoolean(SOS, false).putInt(ATTEMPTS, 0)
                    .putFloat(MIN_DIST, -1f).putLong(MTIME, now).putBoolean(HIDDEN, false);
            // Si salió del lugar y confirmó, ahora va "en camino" de vuelta al lugar hasta que elija otro destino
            if (PERM.equals(mode(c)) && VERIFY.equals(st)) e.putString(MODE, RUTA);
            e.commit();
            // Tras confirmar, la ruta se vuelve a trazar desde donde está ahora
            if (VERIFY.equals(st) || ALERT.equals(st)) Route.reset(c);
            if (active(c)) {
                if (VERIFY.equals(st)) {
                    Sms.sendAll(c, "RutaSegura: " + name + " confirmo con su codigo que esta bien (" + reason + ").");
                    Store.log(c, "Código correcto: desvío justificado.");
                } else if (ALERT.equals(st)) {
                    Sms.sendAll(c, "RutaSegura: " + name + (wasSilent ? " cancelo la emergencia" : " cancelo la alerta")
                            + " con su codigo. Esta bien.");
                    Store.log(c, "Código correcto: alerta cancelada.");
                } else {
                    Store.log(c, "Código correcto.");
                }
                Notif.cancelVerify(c);
                Notif.updateOngoing(c);
            }
            return R_OK;
        }

        if (!duress.isEmpty() && h.equals(duress)) {
            long now = System.currentTimeMillis();
            Store.sp(c).edit().putString(STATE, ALERT).putBoolean(SILENT, true).putInt(ATTEMPTS, 0)
                    .putLong(LAST_ALERT, now).putBoolean(AudioRec.T_ON, true).commit();
            Notif.cancelVerify(c);
            // Audio de emergencia: empieza ahora, mientras la app está en pantalla (Android lo exige)
            if (active(c) && (AudioRec.allowed(c) || PhotoCap.allowed(c))) TrackingService.startAudio(c);
            if (active(c)) {
                Sms.sendAll(c, "EMERGENCIA SILENCIOSA RutaSegura: " + name + " ingreso su CODIGO DE COACCION. "
                        + "Puede estar en peligro y alguien lo/la obliga. Su telefono muestra que todo esta bien. "
                        + "No le escribas; llama a Carabineros (133) si no puedes ubicarlo/a." + locBlock(c)
                        + (AudioRec.allowed(c) ? "\nSe esta grabando el audio: escuchalo casi en vivo en el mapa." : "")
                        + (PhotoCap.allowed(c) ? "\nSe tomaron fotos con la camara frontal: las veras en el mapa." : "")
                        + "\nSe enviara su ubicacion cada " + alertMin(c) + " min.");
                Store.log(c, "Código de coacción ingresado (alerta silenciosa).");
                Notif.updateOngoing(c);
            }
            return R_DURESS;
        }

        int att = Store.i(c, ATTEMPTS, 0) + 1;
        Store.putI(c, ATTEMPTS, att);
        Store.log(c, "Código incorrecto (intento " + att + ").");
        if (att >= 3 && active(c) && !ALERT.equals(st)) {
            toAlert(c, "ingreso 3 veces un codigo incorrecto");
        }
        return R_WRONG;
    }

    // ---- Cambios después de confirmar ----
    static void changeDest(Context c, String name, double lat, double lng, boolean isHome) {
        Store.sp(c).edit().putString(DEST, name).putBoolean(HAS_DEST, true)
                .putLong(DLAT, Double.doubleToRawLongBits(lat)).putLong(DLNG, Double.doubleToRawLongBits(lng))
                .putBoolean(IS_HOME, isHome).putString(MODE, RUTA).putFloat(MIN_DIST, -1f)
                .putLong(MTIME, System.currentTimeMillis()).putLong(ETA, 0).putBoolean(ETA_WARNED, false)
                .putBoolean(ETA_AUTO, true).putFloat(D0, -1f).commit();
        Route.reset(c);
        Sms.sendAll(c, "RutaSegura: " + Store.name(c) + " cambio su destino a " + name + "." + locBlock(c));
        Store.log(c, "Nuevo destino: " + name);
        Notif.updateOngoing(c);
    }

    static boolean goHome(Context c) {
        if (!Store.b(c, Store.C_HOME_HAS, false)) return false;
        changeDest(c, Store.s(c, Store.C_HOME_NAME, "Casa"), Store.d(c, Store.C_HOME_LAT), Store.d(c, Store.C_HOME_LNG), true);
        return true;
    }

    /** Termina el seguimiento. Si fue con código de coacción, solo aparenta terminar. */
    static void finish(Context c, boolean underDuress) {
        if (underDuress || silent(c)) {
            Store.sp(c).edit().putBoolean(HIDDEN, true).putBoolean(SILENT, true).putString(STATE, ALERT).commit();
            Store.log(c, "Terminación aparente bajo coacción: el seguimiento continúa oculto.");
            Sms.sendAll(c, "RutaSegura: " + Store.name(c) + " fue obligado/a a terminar el seguimiento con su codigo de coaccion. "
                    + "Se sigue enviando su ubicacion en secreto." + locBlock(c));
            Notif.cancelVerify(c);
            Notif.updateOngoing(c);
            return;
        }
        Sms.sendAll(c, "RutaSegura: " + Store.name(c) + " termino el seguimiento con su codigo ("
                + Ui.hhmm(System.currentTimeMillis()) + "). Esta bien.");
        Store.log(c, "Seguimiento terminado por el usuario.");
        end(c);
    }

    private static void end(Context c) {
        Server.tripEndAsync(c, Store.s(c, Server.T_TRIP, ""));
        Store.clearPrefix(c, "t_");
        Store.sp(c).edit().putBoolean(ACTIVE, false).commit();
        Notif.cancelAll(c);
        c.stopService(new Intent(c, TrackingService.class));
    }
}
