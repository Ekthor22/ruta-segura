#!/usr/bin/env bash
# Despliega el servidor en Cloudflare (lo ejecuta GitHub Actions). Escribe la URL en $GITHUB_OUTPUT.
set -uo pipefail
cd "$(dirname "$0")"
out() { echo "$1" >> "${GITHUB_OUTPUT:-/dev/null}"; }
if [ -z "${CLOUDFLARE_API_TOKEN:-}" ]; then
  echo "Sin CLOUDFLARE_API_TOKEN: no se despliega el servidor."; out "url="; exit 0
fi
W="npx --yes wrangler@4"
echo "== Base de datos D1"
DBID=$($W d1 list --json 2>/dev/null | node -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{const a=JSON.parse(s);const x=a.find(d=>d.name==="rutasegura");process.stdout.write(x?(x.uuid||x.id||""):"")}catch(e){}})')
if [ -z "$DBID" ]; then
  $W d1 create rutasegura || true
  DBID=$($W d1 list --json 2>/dev/null | node -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{const a=JSON.parse(s);const x=a.find(d=>d.name==="rutasegura");process.stdout.write(x?(x.uuid||x.id||""):"")}catch(e){}})')
fi
if [ -z "$DBID" ]; then echo "ERROR: no se pudo crear ni encontrar la base D1 'rutasegura'."; out "url="; exit 1; fi
echo "D1: $DBID"
sed -i "s/__DB_ID__/$DBID/" wrangler.toml
$W d1 execute rutasegura --remote --file=schema.sql || { echo "ERROR creando tablas"; out "url="; exit 1; }

echo "== Publicar worker"
DEP=$($W deploy 2>&1); RC=$?
echo "$DEP"
if [ $RC -ne 0 ] && echo "$DEP" | grep -q "workers.dev subdomain"; then
  echo "== Registrando subdominio workers.dev (una sola vez)"
  ACC="${CLOUDFLARE_ACCOUNT_ID:-}"
  if [ -z "$ACC" ]; then ACC=$($W whoami 2>/dev/null | grep -oE '[0-9a-f]{32}' | head -1); fi
  for SUB in rutasegura rutasegura-cl rutaseguracl rutasegura-app rutasegura-$(echo "$ACC" | cut -c1-6); do
    R=$(curl -s -X PUT "https://api.cloudflare.com/client/v4/accounts/${ACC}/workers/subdomain" \
      -H "Authorization: Bearer ${CLOUDFLARE_API_TOKEN}" -H "Content-Type: application/json" \
      --data "{\"subdomain\":\"${SUB}\"}")
    echo "$SUB -> $(echo "$R" | grep -oE '"success":(true|false)')"
    if echo "$R" | grep -q '"success":true'; then break; fi
    echo "$R" | grep -oE '"message":"[^"]*"' | head -2
  done
  sleep 5
  DEP=$($W deploy 2>&1); RC=$?
  echo "$DEP"
fi
if [ $RC -ne 0 ]; then
  echo "ERROR en deploy. Si dice que falta un subdominio workers.dev: en dash.cloudflare.com > Workers & Pages, elige tu subdominio una vez."
  out "url="; exit 1
fi
URL=$(echo "$DEP" | grep -oE 'https://[A-Za-z0-9._-]+\.workers\.dev' | head -1)
echo "URL: $URL"

echo "== Secretos del worker"
printf '%s' "$URL" | $W secret put PUBLIC_URL >/dev/null && echo "PUBLIC_URL ok"
if [ -n "${TELEGRAM_BOT_TOKEN:-}" ]; then
  printf '%s' "$TELEGRAM_BOT_TOKEN" | $W secret put TELEGRAM_BOT_TOKEN >/dev/null && echo "TELEGRAM_BOT_TOKEN ok"
  HOOK=$(printf '%s' "$TELEGRAM_BOT_TOKEN" | sha256sum | cut -c1-32)
  curl -s "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/setWebhook" \
    --data-urlencode "url=${URL}/tg/hook" --data-urlencode "secret_token=${HOOK}" \
    --data-urlencode 'allowed_updates=["message"]' | sed 's/"description":"[^"]*"/&/' ; echo
  echo "Webhook de Telegram configurado"
else
  echo "AVISO: falta el secreto TELEGRAM_BOT_TOKEN: el bot central de Telegram queda desactivado."
fi
for k in TWILIO_SID TWILIO_TOKEN TWILIO_FROM CONTACT_EMAIL FCM_SERVICE_ACCOUNT; do
  v="${!k:-}"; [ -n "$v" ] && printf '%s' "$v" | $W secret put "$k" >/dev/null && echo "$k ok"
done
echo "== Prueba"
curl -s "$URL/api/config"; echo
out "url=$URL"
