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

  let m = p.match(/^\/v\/([A-Za-z0-9]{10,40})(\/data)?$/);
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
    return json({ ok: true, tg: tgN, sms: smsN });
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
      await sendTelegram(env, chats, `✅ RutaSegura: el teléfono de ${t.name} volvió a reportar (${hhmm(now)}).\nMapa en vivo: ${origin}/v/${t.view}`);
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
    await env.DB.prepare("UPDATE trips SET dead_alerted = 1 WHERE id = ?").bind(t.id).run();
  }
  // Limpieza: salidas terminadas hace más de KEEP_HOURS, y salidas sin terminar demasiado antiguas
  const old = now - KEEP_HOURS * 3600000;
  await env.DB.prepare("UPDATE trips SET ended = ? WHERE ended = 0 AND started < ?").bind(now, now - MAX_TRIP_HOURS * 3600000).run();
  await env.DB.prepare("DELETE FROM points WHERE trip IN (SELECT id FROM trips WHERE ended > 0 AND ended < ?)").bind(old).run();
  await env.DB.prepare("DELETE FROM trips WHERE ended > 0 AND ended < ?").bind(old).run();
  await env.DB.prepare("DELETE FROM links WHERE device IS NULL AND created < ?").bind(old).run();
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
<div id="b"><a id="gm" style="background:#1a73e8" target="_blank">Google Maps</a><a id="wz" style="background:#33ccff" target="_blank">Waze</a></div></div>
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
load();setInterval(load,20000);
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
