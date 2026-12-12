# RutaSegura 🛡️📍

App Android para **volver seguro a casa** o ir a una fiesta, una comida o una juntada con amigos.
El usuario activa el seguimiento al salir; la app vigila su ruta **en segundo plano** y, si se desvía,
**le pide su código** y **envía su ubicación por SMS a sus tutores** (familiar, pareja o amigos),
con links que se abren en **Google Maps** y **Waze**.

**Descarga directa del APK (siempre la última versión):**
https://github.com/Ekthor22/ruta-segura/releases/latest/download/RutaSegura.apk

---

## Cómo funciona

1. **Configuración (una vez):** nombre, tutores (desde contactos o a mano, hasta 5), **código personal**,
   **código de coacción** (opcional), ubicación de **Casa** y lugares frecuentes.
2. **Iniciar salida:** elige el tipo (volver a casa, fiesta, comida, amigos, cita, trabajo, taxi/app, otro),
   el destino, la hora estimada de llegada y el **código de la salida**.
   Los tutores reciben un SMS con el destino, el código de verificación y el link de la **ruta esperada** en Google Maps.
3. **En camino (modo RUTA):** al iniciar, la app **traza la ruta por calles** con OSRM (OpenStreetMap, gratis y sin clave)
   según cómo vas: auto/taxi/app, a pie, bicicleta o micro. Se considera **desvío** si:
   - **te sales de la ruta trazada** más que el corredor (por defecto ±150 m; el doble en micro/bus), en 2 lecturas seguidas de GPS;
   - si no hay internet para trazar la ruta: te alejas del destino más de *N* metros respecto de tu punto más cercano (400 m);
   - te quedas detenido demasiado tiempo (por defecto 20 min);
   - no llegas a la hora estimada (+15 min). La hora **automática** usa el tiempo de la ruta + 30 % + 10 min;
   - desactivas la ubicación del teléfono.
4. **En el lugar (modo PERMANENCIA):** al llegar a la fiesta, comida, etc., la app avisa a los tutores
   y vigila que no **salgas del lugar** sin confirmar.
5. **Cada desvío:**
   - los tutores reciben **de inmediato** un SMS con tu ubicación (Google Maps + Waze, precisión, hora, batería);
   - tu teléfono suena y muestra a **pantalla completa** (incluso bloqueado) la petición del código;
   - **código correcto** → los tutores reciben "confirmó que está bien", la ruta se **vuelve a trazar** desde donde estás y eliges: seguir, ir a casa, nuevo destino o terminar;
   - **sin código en 3 min** o **3 códigos incorrectos** → **ALERTA**: se reenvía tu ubicación cada 3 min hasta que confirmes.
6. **Llegada a casa:** aviso automático "llegó bien" y el seguimiento termina solo.

Solo quien sabe el código puede confirmar, cancelar alertas o terminar el seguimiento.

## Ruta Segura Go: activación al salir de casa

La app vigila una **geocerca** alrededor de Casa (Google Play services; funciona con la app cerrada y gasta poca batería).
En Configuración → **Ruta Segura Go** se elige el modo:

| Modo | Para quién | Qué pasa al salir del perímetro |
|---|---|---|
| Apagado | — | Nada. |
| Preguntar | Jóvenes y adultos autónomos | Notificación "¿Deseas activar Ruta Segura Go?" → elige destino entre sus lugares frecuentes. |
| Automático | Niños, adultos mayores con demencia | El seguimiento **se activa solo**, los tutores reciben el aviso con la ubicación y el mapa en vivo, y se reporta cada 10 min. Termina solo al volver a casa. |

- **Horario nocturno** (por defecto 22:00–07:00): en modo automático el aviso a tutores es **ALERTA** (suena aunque estén en silencio) y se reporta cada 5 min.
- **Radio** configurable (100–500 m, por defecto 150 m) para evitar falsas alarmas.
- Si se apaga el modo automático, los tutores reciben un aviso.
- Requiere Casa guardada y ubicación **"Permitir todo el tiempo"**. Si la persona sale sin el celular, la app no puede detectarlo.

## Audio de emergencia (código de coacción)

Al ingresar el **código de coacción**, la app empieza a grabar el micrófono en trozos de 10 s y los sube al servidor.
El tutor los escucha **casi en vivo (10–20 s de retraso)** en el mapa en vivo (botón **▶ Escuchar en vivo** o **⏮ Desde el inicio**);
el tutor con la app tiene además el botón **🎧 Escuchar audio en vivo**.

- Sin internet, los trozos esperan en el teléfono y se suben al volver la señal.
- Tope de 60 min por salida; se detiene sola si se confirma con el código personal o termina la salida.
- Se borra del servidor 24 h después de terminada la salida.
- Requiere el permiso de **micrófono** (se pide al configurar el código de coacción) y el servidor activo.
- Android muestra el indicador de micrófono en uso; la notificación de la app sigue discreta ("Sincronizando").
- **Fotos de emergencia:** en el mismo momento se toman 4 fotos con la **cámara frontal** (sin vista previa en pantalla).
  Llegan por Telegram a los tutores y se ven en el mapa en vivo. Permiso de **cámara** junto con el de micrófono.
- **PIN para apagar:** ninguna app puede activarlo; la configuración guía al usuario para activarlo él mismo
  (Samsung: Protección antirrobo / Bloquear red y seguridad; Android 15: Protección antirrobo).

## Funciones de seguridad

| Función | Qué hace |
|---|---|
| 🔐 Código por salida | El usuario lo ingresa en cada desvío; los tutores lo reciben al inicio para verificarlo si llaman. |
| 🕵️ Código de coacción | Si alguien te obliga, ingresas este: la pantalla muestra "todo bien" (o "terminado"), pero los tutores reciben una **EMERGENCIA SILENCIOSA** y tu ubicación sigue enviándose en secreto. |
| 🆘 SOS | Botón (mantener presionado) y acción en la notificación. Envía tu ubicación cada 3 min hasta cancelarlo con tu código. |
| 🏠 Voy a casa | Un toque arma la salida a casa. |
| 🔗 Destino desde Maps/Waze | En Google Maps o Waze toca **Compartir → RutaSegura**, o pega el link (incluye links cortos `maps.app.goo.gl`). |
| ⏰ Recordatorio de regreso | Te avisa a la hora que elijas para volver a casa. |
| 🔋 Batería baja | Al bajar de 15 % envía tu última ubicación a los tutores. |
| 📴 Apagado / reinicio | Si el teléfono se apaga envía la última ubicación; si se reinicia, el seguimiento se reanuda solo y avisa. |
| 📍 Reporte periódico | Opcional: tu ubicación cada X minutos aunque no haya desvío. |
| 💬 WhatsApp / 📞 Llamar | Compartir ubicación por WhatsApp y llamar a un tutor en un toque. |
| 📒 Bitácora | Registro de inicios, desvíos, códigos, alertas y SMS, para compartir. |

## Servidor (Cloudflare Workers + D1)

Capa extra que se publica sola desde GitHub Actions (`server/`). Si el servidor o internet fallan, la app funciona igual que sin él.

- **Bot oficial de Telegram** (`@rutasegurasiempre_bot`): los tutores tocan un link y "Iniciar"; nadie crea bots propios.
- **Teléfono sin reportes**: durante una salida la app reporta cada 2 min (cada 30 s en desvío o alerta). Si pasan 12 min sin reportes, el servidor avisa a los tutores con la última ubicación; si vuelve, también avisa.
- **Mapa en vivo**: los avisos traen un link privado con la ubicación y el recorrido (se actualiza cada 20 s y vence al terminar la salida).
- **"ubicación"**: el tutor se lo escribe al bot y recibe dónde está su contacto.
- **Salidas gratis**: el contador queda en el servidor (no se reinicia al reinstalar).
- **SMS desde el servidor** (opcional): agregar los secretos `TWILIO_SID`, `TWILIO_TOKEN`, `TWILIO_FROM`.
- **Privacidad**: se guarda solo la salida activa; todo se borra 24 h después de terminada.

Secretos del repositorio: `CLOUDFLARE_API_TOKEN` (plantilla "Edit Cloudflare Workers" + permiso D1 Escritura), `CLOUDFLARE_ACCOUNT_ID`, `TELEGRAM_BOT_TOKEN`. El log de cada despliegue queda en la rama `server-log`.

## Avisos por Telegram (recomendado)

API oficial y gratuita de Telegram, con un **bot propio** del usuario (no se llena ni depende de terceros):

1. En Configuración → **Abrir BotFather** → enviar `/newbot`, elegir nombre y usuario (terminado en `bot`). BotFather entrega un **token**.
2. Copiar el mensaje de BotFather → **Pegar token**: la app lo valida y muestra `@tu_bot`.
3. En cada tutor → **Telegram** → **Invitar por WhatsApp**: el tutor toca el link `t.me/tu_bot?start=…` y luego **Iniciar**. Tocar **Comprobar**: queda registrado y recibe un mensaje de bienvenida.

Cada aviso llega con el texto, los links de Google Maps/Waze y un **pin de ubicación** en el mapa de Telegram.
Durante una salida, el tutor puede escribir **"ubicación"** al bot y la app le responde al instante con dónde está el usuario.
No hace falta servidor: la app del teléfono usa la API del bot directamente (necesita internet).

## Avisos por WhatsApp (automático) y SMS

- **WhatsApp automático** con [CallMeBot](https://www.callmebot.com/blog/free-api-whatsapp-messages/) (gratis, uso personal, necesita internet en el teléfono del usuario).
  Activación en la app (Configuración → tutor → **WhatsApp**):
  1. **Invitar por WhatsApp**: abre el chat del tutor con un mensaje listo que trae el link del bot (`wa.me/34610398497` con el texto `I allow callmebot to send me messages` ya escrito).
  2. El tutor toca el link, envía el mensaje y te reenvía la respuesta del bot ("…Your APIKEY is 123456").
  3. Copias ese mensaje y tocas **Pegar**: la app extrae la APIKEY sola y envía un WhatsApp de prueba.
- **SMS** (opcional): funciona sin internet. Algunos teléfonos bloquean el envío de SMS desde apps instaladas fuera de Play Store; en ese caso desactívalo y usa solo WhatsApp.
- Si un envío por WhatsApp falla por falta de internet, se reintenta 4 veces. El resultado de cada envío queda en la **Bitácora**.

El tutor no necesita tener la app.
Los códigos se guardan cifrados (hash SHA-256), nunca en texto plano.

## Suscripción (Google Play)

La versión de Google Play se cobra por suscripción mensual con el sistema de pagos de Google. La versión de GitHub (`RutaSegura.apk`) es para pruebas y no cobra.

| Fase | Precio | Duración |
| --- | --- | --- |
| Prueba gratis | $0 | 10 salidas desde la descarga (se cuentan en el teléfono) |
| Bienvenida | $1.000 al mes | 6 meses |
| Plan normal | $1.990 al mes | Hasta que el usuario cancele |

Las 10 salidas gratis se cuentan en el teléfono; si el usuario borra los datos de la app o la reinstala, el contador vuelve a 10. Para evitarlo hace falta guardar el contador en un servidor.

Reglas de seguridad: la suscripción solo se exige para **iniciar** una salida. Una salida activa nunca se corta, y el **SOS**, confirmar con el código y terminar el seguimiento funcionan siempre, con o sin suscripción.

**Configurar en Play Console** (Monetizar con Play → Productos → Suscripciones):

1. Crear la suscripción con ID de producto **`rutasegura_premium`**.
2. Agregar un plan base con ID **`mensual`**: renovación automática, período de 1 mes, precio **$1.990 CLP**. Activarlo.
3. En ese plan base, agregar una oferta con ID **`bienvenida`**, de elegibilidad "Adquisición de nuevos clientes":
   - Una sola fase: precio introductorio de pagos múltiples, **$1.000 CLP** durante **6** períodos de facturación (sin prueba gratis de días: la prueba son las 10 salidas gratis de la app).
   - Activarla. Al terminar, la suscripción se renueva sola a $1.990.
4. Subir `RutaSegura-GooglePlay.aab` (de Releases) a una prueba cerrada y probar la compra con las cuentas de prueba de licencias (Configuración → Pruebas de licencias).

La app elige sola la oferta de bienvenida si el usuario la puede usar; si ya la usó antes, muestra el plan normal. El texto de precios se arma con lo que devuelve Google Play, así que lo que se configure en Play Console es lo que ve el usuario.

## Instalación

1. Descarga el APK desde el link de arriba y ábrelo en el teléfono (permite "Instalar apps desconocidas").
2. Al abrir: configura nombre, tutores, código y casa, y concede los permisos:
   - Ubicación → **Permitir todo el tiempo**
   - SMS y notificaciones
   - Batería → **Sin restricciones**
   - Alertas a pantalla completa (Android 14+)
3. **Samsung:** Ajustes › Batería › Límites de uso en segundo plano › quita RutaSegura de "Apps en suspensión".
4. Usa **"Enviar SMS de aviso/prueba a tutores"** para que sepan que los agregaste.

Requiere Android 8.0 o superior. Cada SMS lo cobra tu plan móvil.

## Compilación

Cada `push` a `main` compila el APK con GitHub Actions (`.github/workflows/apk.yml`) y lo publica en **Releases**.
La firma es estable (secreto `ANDROID_KEYSTORE_B64` / `ANDROID_KEYSTORE_PASS`, o la caché de Actions), así las
actualizaciones se instalan encima sin perder la configuración. Si la compilación falla, el log queda en la rama `ci-log`.

Proyecto Java puro, **sin librerías externas** (solo la API de Android): `android/app/src/main/java/cl/ekthor/rutasegura/`

| Archivo | Rol |
|---|---|
| `Trip.java` | Lógica: desvíos, llegada, código, alertas, SOS, coacción |
| `TrackingService.java` | Servicio en primer plano (GPS en segundo plano, revisión cada 20 s) |
| `Sms.java` | Envío de SMS a tutores |
| `Geo.java` | Distancias, links Maps/Waze, lectura de links y coordenadas |
| `Route.java` | Ruta por calles con OSRM (routing.openstreetmap.de), corredor y hora estimada automática |
| `MainActivity` / `TripActivity` / `VerifyActivity` / `SetupActivity` / `LogActivity` | Pantallas |

## Limitaciones conocidas

- La ruta por calles se traza con **internet** al iniciar (o al reconfirmar). Sin conexión se usa la detección por distancia al destino y se reintenta cada 2 min.
- OSRM traza la ruta más rápida: si tomas otro camino válido se pedirá el código; al confirmarlo, la ruta se recalcula desde ahí. En micro/bus el recorrido puede diferir, por eso el corredor es el doble.
- Los servidores OSRM públicos son para uso personal y moderado (sin garantía de servicio).
- Si el teléfono se apaga de golpe o se queda sin batería, el último aviso es el de batería baja/apagado. Para cubrir eso hace falta un servidor (ver mejoras).
- Algunos fabricantes cierran apps en segundo plano aunque tengan permisos: revisa los ajustes de batería.

## Mejoras propuestas (siguientes versiones)

1. **Servidor "hombre muerto"** (Firebase/Supabase): el teléfono envía su ubicación cada minuto; si deja de reportar, el servidor alerta a los tutores aunque el teléfono esté apagado o sin batería.
2. **App/página para el tutor** con mapa en vivo, recorrido completo y botón "pedir confirmación".
3. **Ruta de Google Maps** (Routes API, con clave propia) como alternativa a OSRM, y rutas de transporte público reales.
4. **WhatsApp o Telegram automático** (WhatsApp Business API o bot de Telegram) además del SMS.
5. **Grabación de audio** y fotos automáticas al activar SOS o coacción.
6. **SOS con botones físicos** (5 veces encendido o volumen) y desde reloj inteligente.
7. **Datos del vehículo**: patente/foto del taxi o app de transporte, enviados a los tutores al iniciar.
8. **Zonas de riesgo** y horarios: aviso al pasar por lugares que el tutor marque.
9. **Detección de caída o choque** con el acelerómetro.
10. **Llamada automática** al tutor o al 133 si la alerta no se cancela en X minutos.
