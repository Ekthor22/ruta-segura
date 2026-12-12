// RutaSegura · servidor en Cloudflare Workers + D1
// - Avisos por el bot central de Telegram (y SMS por Twilio si está configurado)
// - Revisión cada minuto: si un teléfono deja de reportar en plena salida, avisa a los tutores
//   (a los 12 min en salida normal; a los 3 min si hay emergencia silenciosa o alerta, con mensaje de emergencia)
// - Mapa en vivo para el tutor (link privado que vence al terminar la salida)
// - Contador de salidas gratis por dispositivo
// La app funciona igual sin este servidor; esto es una capa extra.

const DEAD_MIN = 12;            // minutos sin reportes para avisar "dejó de reportar" (salida normal)
const DEAD_MIN_ALERT = 3;       // minutos sin reportes si hay EMERGENCIA SILENCIOSA o ALERTA activa (el teléfono reporta cada 30 s)
const MAX_TRIP_HOURS = 18;      // una salida sin terminar se cierra sola después de esto
const KEEP_HOURS = 24;          // datos de una salida terminada se borran después de esto
const RATE_PER_HOUR = 60;       // máximo de avisos por dispositivo por hora
const INVITE_MIN = 30;          // un código de invitación de tutor vale 30 minutos
const INBOX_DAYS = 7;           // avisos guardados para el tutor con la app
const MAX_TUTORS = 10;
const AUDIO_MAX_CHUNKS = 400;   // ~66 min de audio de emergencia por salida (trozos de ~10 s)
const AUDIO_MAX_BYTES = 400000; // tamaño máximo de un trozo
const PHOTO_MAX = 30;            // fotos de emergencia por salida
const PHOTO_MAX_BYTES = 900000;

export default {
  async fetch(req, env, ctx) {
    try {
      return await route(req, env, ctx);
    } catch (e) {
      return json({ ok: false, error: String(e && e.message || e) }, 500);
    }
  },
  async scheduled(event, env, ctx) {
    ctx.waitUntil(cron(env));
  },
};

// ---------- utilidades ----------
function json(o, status = 200) {
  return new Response(JSON.stringify(o), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "access-control-allow-origin": "*" },
  });
}

async function sha256(s) {
  const b = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

function rand(n = 24) {
  const abc = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const a = new Uint8Array(n);
  crypto.getRandomValues(a);
  return [...a].map((x) => abc[x % abc.length]).join("");
}

function coord(v) { return Number(v).toFixed(6); }
function maps(lat, lng) { return `https://maps.google.com/?q=${coord(lat)},${coord(lng)}`; }
function waze(lat, lng) { return `https://waze.com/ul?ll=${coord(lat)},${coord(lng)}&navigate=yes`; }
function hhmm(ms) {
  return new Date(ms).toLocaleTimeString("es-CL", { hour: "2-digit", minute: "2-digit", timeZone: "America/Santiago" });
}
function esc(s) {
  return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

async function body(req) {
  try { return await req.json(); } catch { return {}; }
}

async function auth(env, b) {
  if (!b.device || !b.key) return null;
  const d = await env.DB.prepare("SELECT * FROM devices WHERE id = ?").bind(String(b.device)).first();
  if (!d) return null;
  if (d.key_hash !== (await sha256("rs|" + b.key))) return null;
  return d;
}

async function rateOk(env, d) {
  const hour = Math.floor(Date.now() / 3600000);
  if (d.rl_hour !== hour) {
    await env.DB.prepare("UPDATE devices SET rl_hour = ?, rl_count = 1 WHERE id = ?").bind(hour, d.id).run();
    return true;
  }
  if (d.rl_count >= RATE_PER_HOUR) return false;
  await env.DB.prepare("UPDATE devices SET rl_count = rl_count + 1 WHERE id = ?").bind(d.id).run();
  return true;
}

// ---------- Telegram ----------
async function hookSecret(env) {
  return (await sha256(env.TELEGRAM_BOT_TOKEN || "")).slice(0, 32);
}

async function tg(env, method, params) {
  if (!env.TELEGRAM_BOT_TOKEN) return null;
  const r = await fetch(`https://api.telegram.org/bot${env.TELEGRAM_BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(params),
  });
  try { return await r.json(); } catch { return null; }
}

let botUserCache = null;
async function botUser(env) {
  if (botUserCache) return botUserCache;
  const r = await tg(env, "getMe", {});
  if (r && r.ok) botUserCache = r.result.username;
  return botUserCache;
}

async function sendTelegram(env, chats, text, lat, lng) {
  let n = 0;
  for (const chat of chats) {
    const r = await tg(env, "sendMessage", { chat_id: chat, text, disable_web_page_preview: true });
    if (r && r.ok) {
      n++;
      if (lat != null && lng != null) await tg(env, "sendLocation", { chat_id: chat, latitude: Number(lat), longitude: Number(lng) });
    }
  }
  return n;
}

async function tgPhoto(env, chat, bytes, caption) {
  if (!env.TELEGRAM_BOT_TOKEN) return null;
  try {
    const fd = new FormData();
    fd.append("chat_id", String(chat));
    fd.append("caption", caption);
    fd.append("photo", new Blob([bytes], { type: "image/jpeg" }), "foto.jpg");
    const r = await fetch(`https://api.telegram.org/bot${env.TELEGRAM_BOT_TOKEN}/sendPhoto`, { method: "POST", body: fd });
    return await r.json();
  } catch { return null; }
}

// ---------- SMS (Twilio, opcional) ----------
function smsEnabled(env) {
  return !!(env.TWILIO_SID && env.TWILIO_TOKEN && env.TWILIO_FROM);
}

async function sendSms(env, phones, text) {
  if (!smsEnabled(env)) return 0;
  let n = 0;
  for (const to of phones.slice(0, 5)) {
    const form = new URLSearchParams({ To: to, From: env.TWILIO_FROM, Body: text.slice(0, 1500) });
    const r = await fetch(`https://api.twilio.com/2010-04-01/Accounts/${env.TWILIO_SID}/Messages.json`, {
      method: "POST",
      headers: { authorization: "Basic " + btoa(env.TWILIO_SID + ":" + env.TWILIO_TOKEN), "content-type": "application/x-www-form-urlencoded" },
      body: form,
    });
    if (r.ok) n++;
  }
  return n;
}

// Solo se aceptan chats vinculados a este dispositivo
async function ownChats(env, device, chats) {
  const rows = await env.DB.prepare("SELECT chat_id FROM links WHERE device = ?").bind(device).all();
  const mine = new Set((rows.results || []).map((r) => String(r.chat_id)));
  return [...new Set((chats || []).map(String))].filter((c) => mine.has(c));
}

// ---------- rutas ----------
async function route(req, env) {
  const url = new URL(req.url);
  const p = url.pathname;
  const origin = url.origin;

  if (req.method === "OPTIONS") return json({ ok: true });
  if (p === "/" || p === "") return new Response("RutaSegura OK", { headers: { "content-type": "text/plain; charset=utf-8" } });

  if (p === "/privacidad" || p === "/privacy") return privacyPage(env);

  if (p === "/api/config") {
    return json({ ok: true, bot: await botUser(env), sms: smsEnabled(env), deadMin: DEAD_MIN });
  }

  if (p === "/tg/hook" && req.method === "POST") return telegramHook(req, env, origin);

  let m = p.match(/^\/v\/([A-Za-z0-9]{10,40})\/a\/(\d{1,6})$/);
  if (m) return audioChunk(env, m[1], Number(m[2]));
  m = p.match(/^\/v\/([A-Za-z0-9]{10,40})\/f\/(\d{1,4})$/);
  if (m) return photoFile(env, m[1], Number(m[2]));
  m = p.match(/^\/v\/([A-Za-z0-9]{10,40})(\/data)?$/);
  if (m) return m[2] ? viewData(env, m[1]) : viewPage(m[1]);

  if (req.method !== "POST" || !p.startsWith("/api/")) return json({ ok: false, error: "no encontrado" }, 404);
  const b = await body(req);

  if (p === "/api/register") {
    if (!b.device || !b.key || String(b.device).length < 8 || String(b.key).length < 16) return json({ ok: false, error: "datos" }, 400);
    const kh = await sha256("rs|" + b.key);
    const d = await env.DB.prepare("SELECT * FROM devices WHERE id = ?").bind(String(b.device)).first();
    if (!d) {
      await env.DB.prepare("INSERT INTO devices (id, key_hash, name, created) VALUES (?, ?, ?, ?)")
        .bind(String(b.device), kh, String(b.name || "").slice(0, 60), Date.now()).run();
      return json({ ok: true, freeUsed: 0 });
    }
    // Reinstalación en el mismo teléfono: se renueva la llave y se mantiene el contador
    await env.DB.prepare("UPDATE devices SET key_hash = ?, name = ? WHERE id = ?")
      .bind(kh, String(b.name || d.name || "").slice(0, 60), d.id).run();
    return json({ ok: true, freeUsed: d.free_used });
  }

  const d = await auth(env, b);
  if (!d) return json({ ok: false, error: "no autorizado" }, 401);

  if (p === "/api/free") {
    if (b.use) await env.DB.prepare("UPDATE devices SET free_used = free_used + 1 WHERE id = ?").bind(d.id).run();
    const r = await env.DB.prepare("SELECT free_used FROM devices WHERE id = ?").bind(d.id).first();
    return json({ ok: true, freeUsed: r ? r.free_used : 0 });
  }

  if (p === "/api/tg/check") {
    const code = String(b.code || "");
    const l = await env.DB.prepare("SELECT * FROM links WHERE code = ?").bind(code).first();
    if (!l) return json({ ok: true, chat: null });
    if (l.device && l.device !== d.id) return json({ ok: false, error: "código usado por otro teléfono" }, 409);
    if (!l.device) await env.DB.prepare("UPDATE links SET device = ? WHERE code = ?").bind(d.id, code).run();
    await tg(env, "sendMessage", {
      chat_id: l.chat_id,
      text: `✅ Listo. Quedaste como tutor/a de ${d.name || "tu contacto"} en RutaSegura.\n\nRecibirás aquí sus avisos de salida, desvíos, alertas y SOS con su ubicación (Google Maps y Waze) y un mapa en vivo.\n\nDurante una salida puedes escribir "ubicación" y te respondo dónde está.`,
    });
    return json({ ok: true, chat: String(l.chat_id), name: l.tutor_name });
  }

  if (p === "/api/notify") {
    if (!(await rateOk(env, d))) return json({ ok: false, error: "demasiados avisos" }, 429);
    const chats = await ownChats(env, d.id, b.chats);
    const text = String(b.text || "").slice(0, 3500);
    const tgN = await sendTelegram(env, chats, text, b.lat, b.lng);
    const smsN = await sendSms(env, (b.phones || []).map(String), text);
    const appN = await notifyApp(env, d.id, d.name, text, b.lat, b.lng);
    return json({ ok: true, tg: tgN, sms: smsN, app: appN });
  }

  // ----- Círculo: tutores con la app -----
  if (p === "/api/push/token") {
    const tok = String(b.token || "").slice(0, 400);
    if (tok) await env.DB.prepare(`INSERT INTO push (device, token, updated) VALUES (?, ?, ?)
                                   ON CONFLICT(device) DO UPDATE SET token = excluded.token, updated = excluded.updated`)
      .bind(d.id, tok, Date.now()).run();
    else await env.DB.prepare("DELETE FROM push WHERE device = ?").bind(d.id).run();
    return json({ ok: true, fcm: fcmEnabled(env) });
  }

  if (p === "/api/pair/invite") {
    await env.DB.prepare("DELETE FROM invites WHERE device = ?").bind(d.id).run();
    let code = "";
    for (let i = 0; i < 6; i++) {
      code = String(100000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000));
      const ex = await env.DB.prepare("SELECT code FROM invites WHERE code = ?").bind(code).first();
      if (!ex) break;
    }
    await env.DB.prepare("INSERT INTO invites (code, device, created) VALUES (?, ?, ?)").bind(code, d.id, Date.now()).run();
    return json({ ok: true, code, minutes: INVITE_MIN });
  }

  if (p === "/api/pair/join") {
    const code = String(b.code || "").replace(/\D/g, "");
    const inv = await env.DB.prepare("SELECT * FROM invites WHERE code = ? AND created > ?")
      .bind(code, Date.now() - INVITE_MIN * 60000).first();
    if (!inv) return json({ ok: false, error: "Código incorrecto o vencido. Pide uno nuevo." }, 404);
    if (inv.device === d.id) return json({ ok: false, error: "Ese es tu propio código: compártelo con tu tutor." }, 400);
    const n = await env.DB.prepare("SELECT COUNT(*) AS n FROM pairs WHERE user_device = ?").bind(inv.device).first();
    if (n && n.n >= MAX_TUTORS) return json({ ok: false, error: "Esa persona ya tiene el máximo de tutores." }, 409);
    if (b.name) await env.DB.prepare("UPDATE devices SET name = ? WHERE id = ?").bind(String(b.name).slice(0, 60), d.id).run();
    await env.DB.prepare("INSERT OR IGNORE INTO pairs (user_device, tutor_device, created) VALUES (?, ?, ?)").bind(inv.device, d.id, Date.now()).run();
    await env.DB.prepare("DELETE FROM invites WHERE code = ?").bind(code).run();
    const u = await env.DB.prepare("SELECT name FROM devices WHERE id = ?").bind(inv.device).first();
    const tutorName = String(b.name || d.name || "Tu tutor");
    await pushTo(env, [inv.device], "👥 Nuevo tutor en tu círculo", `${tutorName} ahora te acompaña en RutaSegura.`, { kind: "pair" });
    return json({ ok: true, name: u ? u.name : "" });
  }

  if (p === "/api/pair/list") {
    const tut = await env.DB.prepare(`SELECT p.tutor_device AS id, dv.name AS name, (ps.device IS NOT NULL) AS push
                                       FROM pairs p LEFT JOIN devices dv ON dv.id = p.tutor_device
                                       LEFT JOIN push ps ON ps.device = p.tutor_device WHERE p.user_device = ?`).bind(d.id).all();
    const wat = await env.DB.prepare(`SELECT p.user_device AS id, dv.name AS name FROM pairs p
                                       LEFT JOIN devices dv ON dv.id = p.user_device WHERE p.tutor_device = ?`).bind(d.id).all();
    const watching = [];
    for (const w of wat.results || []) {
      const t = await env.DB.prepare("SELECT * FROM trips WHERE device = ? AND ended = 0 ORDER BY started DESC LIMIT 1").bind(w.id).first();
      watching.push({
        id: w.id, name: w.name || "Sin nombre",
        trip: t ? {
          state: t.silent ? "SILENT" : (t.state || "NORMAL"), reason: t.reason, dest: t.dest_name, mode: t.mode,
          lat: t.lat, lng: t.lng, bat: t.bat, last: t.last_ping, started: t.started, dead: !!t.dead_alerted,
          view: `${origin}/v/${t.view}`,
        } : null,
      });
    }
    const last = await env.DB.prepare("SELECT MAX(id) AS m FROM inbox WHERE tutor_device = ?").bind(d.id).first();
    return json({ ok: true, tutors: tut.results || [], watching, lastAlert: last && last.m ? last.m : 0, fcm: fcmEnabled(env) });
  }

  if (p === "/api/pair/remove") {
    const other = String(b.other || "");
    await env.DB.prepare("DELETE FROM pairs WHERE (user_device = ? AND tutor_device = ?) OR (user_device = ? AND tutor_device = ?)")
      .bind(d.id, other, other, d.id).run();
    return json({ ok: true });
  }

  if (p === "/api/inbox") {
    const since = Number(b.since || 0);
    const rows = await env.DB.prepare("SELECT * FROM inbox WHERE tutor_device = ? AND id > ? ORDER BY id DESC LIMIT 40")
      .bind(d.id, since).all();
    return json({ ok: true, items: rows.results || [] });
  }

  if (p === "/api/trip/start") {
    const id = rand(16), view = rand(24), now = Date.now();
    const chats = await ownChats(env, d.id, b.chats);
    const dest = b.dest || {};
    await env.DB.prepare(`INSERT INTO trips (id, device, view, name, dest_name, dlat, dlng, mode, chats, phones, started, last_ping, state)
                          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'NORMAL')`)
      .bind(id, d.id, view, String(b.name || d.name || "").slice(0, 60), String(dest.name || "").slice(0, 80),
        dest.lat ?? null, dest.lng ?? null, String(b.mode || ""), JSON.stringify(chats),
        JSON.stringify((b.phones || []).map(String).slice(0, 5)), now, now).run();
    if (b.name) await env.DB.prepare("UPDATE devices SET name = ? WHERE id = ?").bind(String(b.name).slice(0, 60), d.id).run();
    return json({ ok: true, tripId: id, view: `${origin}/v/${view}` });
  }

  if (p === "/api/trip/ping") {
    const t = await env.DB.prepare("SELECT * FROM trips WHERE id = ? AND device = ?").bind(String(b.tripId || ""), d.id).first();
    if (!t) return json({ ok: false, error: "salida no existe" }, 404);
    const now = Date.now();
    const has = b.lat != null && b.lng != null;
    await env.DB.prepare(`UPDATE trips SET last_ping = ?, lat = COALESCE(?, lat), lng = COALESCE(?, lng), acc = COALESCE(?, acc),
                          bat = COALESCE(?, bat), state = ?, silent = ?, reason = ?, mode = COALESCE(?, mode),
                          dest_name = COALESCE(?, dest_name), dlat = COALESCE(?, dlat), dlng = COALESCE(?, dlng),
                          dead_alerted = 0 WHERE id = ?`)
      .bind(now, has ? b.lat : null, has ? b.lng : null, b.acc ?? null, b.bat ?? null, String(b.state || "NORMAL"),
        b.silent ? 1 : 0, String(b.reason || "").slice(0, 200), b.mode ?? null,
        b.dest ? String(b.dest.name || "").slice(0, 80) : null, b.dest ? b.dest.lat ?? null : null, b.dest ? b.dest.lng ?? null : null, t.id).run();
    if (has) await env.DB.prepare("INSERT INTO points (trip, t, lat, lng) VALUES (?, ?, ?, ?)").bind(t.id, now, b.lat, b.lng).run();
    if (t.dead_alerted) {
      const chats = JSON.parse(t.chats || "[]");
      const back = `✅ RutaSegura: el teléfono de ${t.name} volvió a reportar (${hhmm(now)}).\nMapa en vivo: ${origin}/v/${t.view}`;
      await sendTelegram(env, chats, back);
      await notifyApp(env, t.device, t.name, back);
    }
    return json({ ok: true });
  }

  // Audio de emergencia: el teléfono sube trozos de ~10 s mientras está activo el código de coacción
  if (p === "/api/trip/audio") {
    const t = await env.DB.prepare("SELECT id, ended FROM trips WHERE id = ? AND device = ?").bind(String(b.tripId || ""), d.id).first();
    if (!t) return json({ ok: false, error: "salida no existe" }, 404);
    const seq = Math.floor(Number(b.seq));
    if (!(seq >= 0 && seq < 1000000)) return json({ ok: false, error: "seq" }, 400);
    let bytes;
    try {
      const bin = atob(String(b.data || ""));
      bytes = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    } catch { return json({ ok: false, error: "audio" }, 400); }
    if (!bytes.length || bytes.length > AUDIO_MAX_BYTES) return json({ ok: false, error: "tamaño" }, 413);
    const n = await env.DB.prepare("SELECT COUNT(*) AS n FROM audio WHERE trip = ?").bind(t.id).first();
    if (n && n.n >= AUDIO_MAX_CHUNKS) return json({ ok: true, full: true });   // límite: se acepta y se descarta
    const mime = /^audio\/[a-z0-9.+-]{2,20}$/.test(String(b.mime || "")) ? String(b.mime) : "audio/mp4";
    await env.DB.prepare("INSERT OR REPLACE INTO audio (trip, seq, t, mime, data) VALUES (?, ?, ?, ?, ?)")
      .bind(t.id, seq, Number(b.t) || Date.now(), mime, bytes).run();
    return json({ ok: true });
  }

  // Fotos de emergencia (cámara frontal) al ingresar el código de coacción
  if (p === "/api/trip/photo") {
    const t = await env.DB.prepare("SELECT id, name, chats, device FROM trips WHERE id = ? AND device = ?").bind(String(b.tripId || ""), d.id).first();
    if (!t) return json({ ok: false, error: "salida no existe" }, 404);
    const seq = Math.floor(Number(b.seq));
    if (!(seq >= 0 && seq < 10000)) return json({ ok: false, error: "seq" }, 400);
    let bytes;
    try {
      const bin = atob(String(b.data || ""));
      bytes = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    } catch { return json({ ok: false, error: "foto" }, 400); }
    if (!bytes.length || bytes.length > PHOTO_MAX_BYTES || bytes[0] !== 0xff || bytes[1] !== 0xd8) return json({ ok: false, error: "foto" }, 400);
    const n = await env.DB.prepare("SELECT COUNT(*) AS n FROM photos WHERE trip = ?").bind(t.id).first();
    if (n && n.n >= PHOTO_MAX) return json({ ok: true, full: true });
    const ex = await env.DB.prepare("SELECT seq FROM photos WHERE trip = ? AND seq = ?").bind(t.id, seq).first();
    await env.DB.prepare("INSERT OR REPLACE INTO photos (trip, seq, t, data) VALUES (?, ?, ?, ?)")
      .bind(t.id, seq, Number(b.t) || Date.now(), bytes).run();
    // Los tutores de Telegram reciben la foto directamente (solo la primera vez que llega)
    if (!ex) {
      const caption = `📷 Foto de emergencia de ${t.name || "tu contacto"} (${hhmm(Number(b.t) || Date.now())}). Cámara frontal del teléfono.`;
      for (const chat of JSON.parse(t.chats || "[]")) await tgPhoto(env, chat, bytes, caption);
    }
    return json({ ok: true });
  }

  if (p === "/api/trip/end") {
    await env.DB.prepare("UPDATE trips SET ended = ? WHERE id = ? AND device = ?").bind(Date.now(), String(b.tripId || ""), d.id).run();
    return json({ ok: true });
  }

  return json({ ok: false, error: "no encontrado" }, 404);
}

// ---------- Telegram: mensajes de los tutores ----------
async function telegramHook(req, env, origin) {
  if (req.headers.get("x-telegram-bot-api-secret-token") !== (await hookSecret(env))) return json({ ok: false }, 403);
  const u = await body(req);
  const msg = u.message;
  if (!msg || !msg.chat) return json({ ok: true });
  const chat = String(msg.chat.id);
  const text = String(msg.text || "").trim();
  const low = text.normalize("NFD").replace(/[̀-ͯ]/g, "").toLowerCase();

  if (low.startsWith("/start")) {
    const code = text.slice(6).trim();
    if (!code) {
      await tg(env, "sendMessage", { chat_id: chat, text: "Hola. Este es el bot de RutaSegura. Pide a tu contacto que te envíe su link de invitación desde la app." });
      return json({ ok: true });
    }
    await env.DB.prepare(`INSERT INTO links (code, chat_id, tutor_name, created) VALUES (?, ?, ?, ?)
                          ON CONFLICT(code) DO UPDATE SET chat_id = excluded.chat_id, tutor_name = excluded.tutor_name`)
      .bind(code.slice(0, 40), chat, String(msg.chat.first_name || "").slice(0, 60), Date.now()).run();
    await tg(env, "sendMessage", { chat_id: chat, text: "👍 Recibido. En un momento tu contacto confirmará en su app y te llegará un mensaje de bienvenida." });
    return json({ ok: true });
  }

  if (low.includes("ubic") || low.includes("donde") || low.includes("where")) {
    const rows = await env.DB.prepare("SELECT * FROM trips WHERE ended = 0 AND chats LIKE ? ORDER BY last_ping DESC LIMIT 3")
      .bind(`%"${chat}"%`).all();
    const trips = rows.results || [];
    if (!trips.length) {
      await tg(env, "sendMessage", { chat_id: chat, text: "No hay ninguna salida activa ahora. Te avisaré cuando inicie una." });
      return json({ ok: true });
    }
    for (const t of trips) {
      if (t.lat == null) {
        await tg(env, "sendMessage", { chat_id: chat, text: `${t.name} tiene una salida activa, pero aún no hay ubicación.\nMapa en vivo: ${origin}/v/${t.view}` });
        continue;
      }
      const head = t.silent ? "🚨 EMERGENCIA SILENCIOSA activa" : t.state === "ALERT" ? "🚨 ALERTA activa" : t.state === "VERIFY" ? "⚠ Se desvió y debe confirmar" : "Salida en curso";
      await tg(env, "sendMessage", {
        chat_id: chat,
        disable_web_page_preview: true,
        text: `📍 ${t.name} · ${head}${t.dest_name ? " · hacia " + t.dest_name : ""}\nÚltimo reporte: ${hhmm(t.last_ping)}${t.bat != null ? " · batería " + t.bat + "%" : ""}\nGoogle Maps: ${maps(t.lat, t.lng)}\nWaze: ${waze(t.lat, t.lng)}\nMapa en vivo: ${origin}/v/${t.view}`,
      });
      await tg(env, "sendLocation", { chat_id: chat, latitude: t.lat, longitude: t.lng });
    }
    return json({ ok: true });
  }

  await tg(env, "sendMessage", { chat_id: chat, text: 'Escribe "ubicación" durante una salida para saber dónde está tu contacto.' });
  return json({ ok: true });
}

// ---------- revisión cada minuto ----------
async function cron(env) {
  const now = Date.now();
  const origin = env.PUBLIC_URL || "";
  const late = now - DEAD_MIN_ALERT * 60000;   // trae candidatos con el umbral más corto; abajo se filtra por estado
  const rows = await env.DB.prepare("SELECT * FROM trips WHERE ended = 0 AND dead_alerted = 0 AND last_ping < ?").bind(late).all();
  for (const t of rows.results || []) {
    const danger = !!t.silent || t.state === "ALERT";
    if (!danger && t.last_ping >= now - DEAD_MIN * 60000) continue;   // salida normal: espera los 12 min
    if (now - t.started > MAX_TRIP_HOURS * 3600000) {
      await env.DB.prepare("UPDATE trips SET ended = ? WHERE id = ?").bind(now, t.id).run();
      continue;
    }
    const chats = JSON.parse(t.chats || "[]");
    const phones = JSON.parse(t.phones || "[]");
    const mins = Math.round((now - t.last_ping) / 60000);
    let text;
    if (t.silent) {
      text = `🚨 EMERGENCIA RutaSegura: ${t.name} había ingresado su CÓDIGO DE COACCIÓN y ahora su teléfono dejó de reportar hace ${mins} min ` +
        `(posiblemente lo apagaron o se lo quitaron). NO le escribas ni lo llames: puede estar con el agresor. ` +
        `Llama a Carabineros (133) y entrega esta última ubicación.`;
    } else if (t.state === "ALERT") {
      text = `🚨 ALERTA RutaSegura: ${t.name} estaba en ALERTA${t.reason ? " (" + t.reason + ")" : ""} y su teléfono dejó de reportar hace ${mins} min ` +
        `(puede estar apagado, sin batería o sin señal). Intenta llamarlo/a; si no responde, llama a Carabineros (133).`;
    } else {
      text = `⚠ RutaSegura: el teléfono de ${t.name} dejó de reportar hace ${mins} min, en plena salida${t.dest_name ? " hacia " + t.dest_name : ""}. ` +
        `Puede estar apagado, sin batería o sin señal. Intenta llamarlo/a.`;
    }
    if (t.lat != null) text += `\nÚltima ubicación (${hhmm(t.last_ping)}):\nGoogle Maps: ${maps(t.lat, t.lng)}\nWaze: ${waze(t.lat, t.lng)}`;
    if (origin) text += `\nMapa en vivo: ${origin}/v/${t.view}`;
    await sendTelegram(env, chats, text, t.lat, t.lng);
    await sendSms(env, phones, text);
    await notifyApp(env, t.device, t.name, text, t.lat, t.lng);
    await env.DB.prepare("UPDATE trips SET dead_alerted = 1 WHERE id = ?").bind(t.id).run();
  }
  // Limpieza: salidas terminadas hace más de KEEP_HOURS, y salidas sin terminar demasiado antiguas
  const old = now - KEEP_HOURS * 3600000;
  await env.DB.prepare("UPDATE trips SET ended = ? WHERE ended = 0 AND started < ?").bind(now, now - MAX_TRIP_HOURS * 3600000).run();
  await env.DB.prepare("DELETE FROM points WHERE trip IN (SELECT id FROM trips WHERE ended > 0 AND ended < ?)").bind(old).run();
  await env.DB.prepare("DELETE FROM audio WHERE trip IN (SELECT id FROM trips WHERE ended > 0 AND ended < ?)").bind(old).run();
  await env.DB.prepare("DELETE FROM photos WHERE trip IN (SELECT id FROM trips WHERE ended > 0 AND ended < ?)").bind(old).run();
  await env.DB.prepare("DELETE FROM trips WHERE ended > 0 AND ended < ?").bind(old).run();
  await env.DB.prepare("DELETE FROM links WHERE device IS NULL AND created < ?").bind(old).run();
  await env.DB.prepare("DELETE FROM invites WHERE created < ?").bind(now - INVITE_MIN * 60000).run();
  await env.DB.prepare("DELETE FROM inbox WHERE created < ?").bind(now - INBOX_DAYS * 86400000).run();
}

// ---------- mapa en vivo ----------
async function viewData(env, view) {
  const t = await env.DB.prepare("SELECT * FROM trips WHERE view = ?").bind(view).first();
  if (!t) return json({ ok: false, error: "Este link venció o no existe." }, 404);
  const pts = await env.DB.prepare("SELECT lat, lng, t FROM points WHERE trip = ? ORDER BY t DESC LIMIT 400").bind(t.id).all();
  return json({
    ok: true,
    name: t.name, dest: t.dest_name, dlat: t.dlat, dlng: t.dlng,
    lat: t.lat, lng: t.lng, acc: t.acc, bat: t.bat, last: t.last_ping,
    state: t.silent ? "SILENT" : t.state, reason: t.reason, ended: t.ended,
    points: (pts.results || []).reverse().map((r) => [r.lat, r.lng]),
    audio: ((await env.DB.prepare("SELECT seq, t FROM audio WHERE trip = ? ORDER BY seq").bind(t.id).all()).results || [])
      .map((r) => [r.seq, r.t]),
    photos: ((await env.DB.prepare("SELECT seq, t FROM photos WHERE trip = ? ORDER BY seq").bind(t.id).all()).results || [])
      .map((r) => [r.seq, r.t]),
  });
}

async function photoFile(env, view, seq) {
  const t = await env.DB.prepare("SELECT id FROM trips WHERE view = ?").bind(view).first();
  if (!t) return new Response("no existe", { status: 404 });
  const f = await env.DB.prepare("SELECT data FROM photos WHERE trip = ? AND seq = ?").bind(t.id, seq).first();
  if (!f) return new Response("no existe", { status: 404 });
  return new Response(new Uint8Array(f.data), {
    headers: { "content-type": "image/jpeg", "cache-control": "private, max-age=86400", "x-robots-tag": "noindex" },
  });
}

async function audioChunk(env, view, seq) {
  const t = await env.DB.prepare("SELECT id FROM trips WHERE view = ?").bind(view).first();
  if (!t) return new Response("no existe", { status: 404 });
  const a = await env.DB.prepare("SELECT mime, data FROM audio WHERE trip = ? AND seq = ?").bind(t.id, seq).first();
  if (!a) return new Response("no existe", { status: 404 });
  return new Response(new Uint8Array(a.data), {
    headers: { "content-type": a.mime, "cache-control": "private, max-age=86400", "x-robots-tag": "noindex" },
  });
}

function viewPage(view) {
  const html = `<!doctype html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>RutaSegura · mapa en vivo</title>
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css">
<style>
html,body{margin:0;height:100%;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
#map{position:absolute;top:0;left:0;right:0;bottom:0}
#card{position:absolute;left:10px;right:10px;top:10px;z-index:999;background:#fff;border-radius:14px;padding:12px 14px;box-shadow:0 2px 10px rgba(0,0,0,.2)}
#t{font-weight:700;font-size:17px;color:#0D47A1}#s{font-size:14px;color:#333;margin-top:4px}
#b{display:flex;gap:8px;margin-top:8px}#b a{flex:1;text-align:center;padding:9px;border-radius:10px;color:#fff;text-decoration:none;font-weight:600;font-size:14px}
.alert{background:#ffebee!important}.warn{background:#fff3e0!important}
</style></head><body>
<div id="map"></div>
<div id="card"><div id="t">RutaSegura · cargando…</div><div id="s"></div>
<div id="b"><a id="gm" style="background:#1a73e8" target="_blank">Google Maps</a><a id="wz" style="background:#33ccff" target="_blank">Waze</a></div>
<div id="ph" style="display:none;margin-top:10px;border-top:1px solid #eee;padding-top:10px">
<div style="font-weight:700;color:#C62828">📷 Fotos de emergencia</div>
<div id="phs" style="display:flex;gap:6px;overflow-x:auto;margin-top:6px"></div></div>
<div id="au" style="display:none;margin-top:10px;border-top:1px solid #eee;padding-top:10px">
<div style="font-weight:700;color:#C62828">🎙 Audio de emergencia</div>
<div id="aus" style="font-size:13px;color:#555;margin:4px 0 8px">Se escucha con unos 10–20 s de retraso.</div>
<div id="b2" style="display:flex;gap:8px"><a href="#" id="live" style="flex:1;text-align:center;padding:9px;border-radius:10px;background:#C62828;color:#fff;text-decoration:none;font-weight:600;font-size:14px">▶ Escuchar en vivo</a>
<a href="#" id="all" style="flex:1;text-align:center;padding:9px;border-radius:10px;background:#455A64;color:#fff;text-decoration:none;font-weight:600;font-size:14px">⏮ Desde el inicio</a></div>
</div></div>
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
<script>
var map=L.map('map',{zoomControl:false}).setView([-35.43,-71.66],14);
L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'© OpenStreetMap'}).addTo(map);
var me=null,line=null,dest=null,first=true;
function hhmm(ms){return new Date(ms).toLocaleTimeString('es-CL',{hour:'2-digit',minute:'2-digit'})}
async function load(){
  try{
    var r=await fetch(location.pathname+'/data',{cache:'no-store'});var d=await r.json();
    var card=document.getElementById('card');
    if(!d.ok){document.getElementById('t').textContent='Link no disponible';document.getElementById('s').textContent=d.error||'';return;}
    var st={SILENT:'🚨 EMERGENCIA SILENCIOSA',ALERT:'🚨 ALERTA',VERIFY:'⚠ Se desvió, debe confirmar',NORMAL:'Salida en curso'}[d.state]||'Salida en curso';
    if(d.ended){st='Salida terminada';}
    card.className=(d.state==='SILENT'||d.state==='ALERT')?'alert':(d.state==='VERIFY'?'warn':'');
    document.getElementById('t').textContent=(d.name||'RutaSegura')+' · '+st;
    var mins=d.last?Math.round((Date.now()-d.last)/60000):null;
    document.getElementById('s').textContent=(d.dest?'Hacia '+d.dest+' · ':'')+(d.last?'último reporte '+hhmm(d.last)+(mins>2?' (hace '+mins+' min)':''):'sin reportes')+(d.bat!=null?' · batería '+d.bat+'%':'');
    if(d.lat!=null){
      var p=[d.lat,d.lng];
      if(!me){me=L.circleMarker(p,{radius:10,color:'#fff',weight:3,fillColor:'#0D47A1',fillOpacity:1}).addTo(map);}else{me.setLatLng(p);}
      me.setStyle({fillColor:(d.state==='SILENT'||d.state==='ALERT')?'#C62828':(d.state==='VERIFY'?'#EF6C00':'#0D47A1')});
      document.getElementById('gm').href='https://maps.google.com/?q='+d.lat+','+d.lng;
      document.getElementById('wz').href='https://waze.com/ul?ll='+d.lat+','+d.lng+'&navigate=yes';
      if(first){map.setView(p,16);first=false;}
    }
    if(d.points&&d.points.length>1){if(line){line.setLatLngs(d.points);}else{line=L.polyline(d.points,{color:'#2E7D32',weight:5}).addTo(map);}}
    if(d.dlat!=null&&!dest){dest=L.marker([d.dlat,d.dlng]).addTo(map).bindPopup(d.dest||'Destino');}
  }catch(e){}
}
// ---- Audio de emergencia: reproduce los trozos en orden y sigue con los nuevos ----
var chunks=[],playing=false,next=0,player=new Audio();
function ausText(t){document.getElementById('aus').textContent=t;}
function playNext(){
  if(!playing)return;
  var c=null;for(var i=0;i<chunks.length;i++){if(chunks[i][0]>=next){c=chunks[i];break;}}
  if(!c){ausText('🔴 En vivo · esperando el siguiente trozo…');setTimeout(playNext,3000);return;}
  next=c[0]+1;player.src=location.pathname+'/a/'+c[0];
  ausText('🔊 Reproduciendo audio de las '+hhmm(c[1]));
  player.play().catch(function(){setTimeout(playNext,1000);});
}
player.onended=playNext;player.onerror=function(){setTimeout(playNext,1000);};
function startAudio(fromStart){
  if(!chunks.length){ausText('Aún no llega audio.');return;}
  next=fromStart?0:chunks[Math.max(0,chunks.length-2)][0];playing=true;player.pause();playNext();
}
document.getElementById('live').onclick=function(e){e.preventDefault();startAudio(false);};
document.getElementById('all').onclick=function(e){e.preventDefault();startAudio(true);};
async function loadAudio(){
  try{var r=await fetch(location.pathname+'/data',{cache:'no-store'});var d=await r.json();
    if(d.ok&&d.audio&&d.audio.length){chunks=d.audio;document.getElementById('au').style.display='block';}
    if(d.ok&&d.photos&&d.photos.length){var box=document.getElementById('phs');
      if(box.childNodes.length!==d.photos.length){box.innerHTML='';
        d.photos.forEach(function(f){var a=document.createElement('a');a.href=location.pathname+'/f/'+f[0];a.target='_blank';
          var im=document.createElement('img');im.src=a.href;im.title=hhmm(f[1]);im.style.cssText='height:84px;border-radius:8px;display:block';
          a.appendChild(im);box.appendChild(a);});}
      document.getElementById('ph').style.display='block';}}catch(e){}
}
load();setInterval(load,20000);loadAudio();setInterval(loadAudio,5000);
</script></body></html>`;
  return new Response(html, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "x-robots-tag": "noindex" } });
}

// ---------- política de privacidad (requerida por Google Play) ----------
function privacyPage(env) {
  const mail = env.CONTACT_EMAIL || "el correo de contacto indicado en la ficha de RutaSegura en Google Play";
  const html = `<!doctype html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>RutaSegura · Política de privacidad</title>
<style>body{font-family:system-ui,sans-serif;max-width:760px;margin:0 auto;padding:24px;color:#0f172a;line-height:1.55;background:#f3f6fb}
h1{color:#0b1f3a}h2{color:#1a56db;margin-top:28px}.box{background:#fff;border-radius:16px;padding:20px 24px;box-shadow:0 2px 10px #0001}</style>
</head><body><div class="box">
<h1>🛡️ RutaSegura — Política de privacidad</h1>
<p>Vigente desde el 10 de diciembre de 2026. Responsable: Héctor Cortés Acuña, Talca, Chile. Contacto: ${mail}</p>
<h2>1. Qué hace la app</h2>
<p>RutaSegura acompaña tus salidas: vigila tu ruta hacia un destino y, si te desvías, te pide un código. Si no lo ingresas, usas el código de coacción o pulsas SOS, envía tu ubicación a las personas que tú elegiste como tutores.</p>
<h2>2. Datos que usamos</h2>
<ul>
<li><b>Ubicación precisa, también en segundo plano</b>: solo mientras tienes una salida activa o un SOS. Es la función principal de la app.</li>
<li><b>Nombre y teléfono de tus tutores</b>: se guardan en tu teléfono para poder avisarles.</li>
<li><b>Tu nombre</b>: para que tus tutores sepan quién envía el aviso.</li>
<li><b>Fotos de la cámara frontal</b>: solo si ingresas tu código de coacción. Se envían a tus tutores y se borran del servidor 24 horas después de terminada la salida.</li>
<li><b>Audio del micrófono</b>: solo si ingresas tu código de coacción. Se graba en trozos cortos para que tus tutores lo escuchen casi en vivo desde el link privado del mapa, y se borra 24 horas después de terminada la salida. La app no usa el micrófono en ningún otro momento.</li>
<li><b>Códigos</b>: se guardan cifrados (hash) solo en tu teléfono.</li>
<li><b>SMS</b>: la app envía SMS de alerta a tus tutores solo si activas esa opción. No lee tus mensajes.</li>
<li><b>Identificador anónimo del dispositivo</b>: para contar las salidas gratis y conectar los avisos de Telegram.</li>
</ul>
<h2>3. Qué se envía al servidor y por cuánto tiempo</h2>
<p>Durante una salida activa, el servidor de RutaSegura (Cloudflare) recibe tu posición, batería y estado para mostrar el mapa en vivo a tus tutores y avisarles si tu teléfono deja de reportar. Estos datos se <b>borran automáticamente 24 horas después de terminar la salida</b>. Los avisos de Telegram se envían a los chats que tus tutores vincularon voluntariamente.</p>
<h2>4. Con quién se comparten</h2>
<p>Solo con los tutores que tú elegiste. No vendemos datos, no mostramos publicidad y no usamos tu ubicación para analítica ni marketing. Proveedores técnicos: Cloudflare (servidor), Telegram (mensajería), Google Play (pagos), OpenStreetMap/OSRM (cálculo de rutas: se envían el origen y el destino de la ruta).</p>
<h2>5. Pagos</h2>
<p>La suscripción se procesa en Google Play. RutaSegura no ve ni guarda datos de tu tarjeta.</p>
<h2>6. Tus derechos y eliminación</h2>
<p>Puedes borrar todos los datos locales desinstalando la app o desde Ajustes &gt; Apps &gt; RutaSegura &gt; Borrar datos. Para eliminar los datos del servidor (identificador y vínculos de Telegram) escribe a ${mail} y los eliminamos en un plazo máximo de 30 días.</p>
<h2>7. Menores de edad</h2>
<p>La app puede ser usada por adolescentes con la supervisión de sus padres o tutores. No recopilamos datos con fines comerciales.</p>
<h2>8. Cambios</h2>
<p>Si cambiamos esta política, publicaremos la nueva versión en esta misma dirección.</p>
</div></body></html>`;
  return new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } });
}

// ---------- Círculo: avisos a tutores que usan la app ----------
function levelOf(text) {
  const t = String(text || "");
  if (/🚨|EMERGENCIA|SOS|ALERTA/i.test(t)) return "alert";
  if (/⚠|desvi|no lleg|dejó de reportar/i.test(t)) return "warn";
  if (/✅|lleg[óo]|termin/i.test(t)) return "ok";
  return "info";
}

async function notifyApp(env, userDevice, userName, text, lat, lng) {
  const rows = await env.DB.prepare("SELECT tutor_device FROM pairs WHERE user_device = ?").bind(userDevice).all();
  const tutors = (rows.results || []).map((r) => r.tutor_device);
  if (!tutors.length) return 0;
  const level = levelOf(text), now = Date.now(), name = userName || "Tu contacto";
  for (const t of tutors) {
    await env.DB.prepare("INSERT INTO inbox (tutor_device, user_device, user_name, level, text, lat, lng, created) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
      .bind(t, userDevice, name, level, String(text).slice(0, 3500), lat ?? null, lng ?? null, now).run();
  }
  const title = level === "alert" ? `🚨 ${name}: ALERTA` : level === "warn" ? `⚠ ${name}` : `${name} · RutaSegura`;
  const short = String(text).split("\n")[0].replace(/^RutaSegura:\s*/i, "").slice(0, 180);
  await pushTo(env, tutors, title, short, { kind: "alert", level, user: userDevice });
  return tutors.length;
}

// ---------- Firebase Cloud Messaging (opcional: secreto FCM_SERVICE_ACCOUNT) ----------
let fcmToken = null, fcmExp = 0, fcmSa = null;
function fcmEnabled(env) { return !!env.FCM_SERVICE_ACCOUNT; }

function b64url(buf) {
  const s = typeof buf === "string" ? btoa(buf) : btoa(String.fromCharCode(...new Uint8Array(buf)));
  return s.replace(/=+$/, "").replace(/\+/g, "-").replace(/\//g, "_");
}

async function fcmAccess(env) {
  if (fcmToken && Date.now() < fcmExp - 60000) return fcmToken;
  fcmSa = fcmSa || JSON.parse(env.FCM_SERVICE_ACCOUNT);
  const now = Math.floor(Date.now() / 1000);
  const head = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = b64url(JSON.stringify({
    iss: fcmSa.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600,
  }));
  const pem = fcmSa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey("pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(head + "." + claim));
  const r = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: head + "." + claim + "." + b64url(sig) }),
  });
  const j = await r.json();
  if (!j.access_token) throw new Error("FCM sin token");
  fcmToken = j.access_token;
  fcmExp = Date.now() + (j.expires_in || 3600) * 1000;
  return fcmToken;
}

async function pushTo(env, devices, title, text, data) {
  if (!fcmEnabled(env) || !devices.length) return 0;
  let n = 0;
  try {
    const at = await fcmAccess(env);
    for (const dev of devices) {
      const row = await env.DB.prepare("SELECT token FROM push WHERE device = ?").bind(dev).first();
      if (!row) continue;
      const msg = {
        message: {
          token: row.token,
          data: Object.fromEntries(Object.entries({ ...data, title, text }).map(([k, v]) => [k, String(v ?? "")])),
          android: { priority: "HIGH", ttl: "3600s" },
        },
      };
      const r = await fetch(`https://fcm.googleapis.com/v1/projects/${fcmSa.project_id}/messages:send`, {
        method: "POST",
        headers: { authorization: "Bearer " + at, "content-type": "application/json" },
        body: JSON.stringify(msg),
      });
      if (r.ok) n++;
      else if (r.status === 404 || r.status === 400) await env.DB.prepare("DELETE FROM push WHERE device = ?").bind(dev).run();
    }
  } catch (e) { /* sin FCM: el tutor igual recibe el aviso al consultar */ }
  return n;
}
