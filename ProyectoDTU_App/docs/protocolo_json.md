# Protocolo JSON: app Android ↔ ESP32

Los dos ESP32 (tanque y carro) levantan un servidor HTTP en el puerto 80 dentro de la red Wi-Fi local.
La app manda y recibe objetos JSON con `Content-Type: application/json`.

## Tanque (medidor de nivel DTU)

### `GET /api/estado`
```json
{
  "dispositivo": "dtu_tanque",
  "distancia_cm": 92.4,
  "nivel_porcentaje": 58.16,
  "leds_encendidos": 5,
  "alerta": "NORMAL",
  "silenciado": false,
  "distancia_vacio_cm": 200,
  "distancia_lleno_cm": 15,
  "wifi_rssi": -61
}
```
`alerta`: `NIVEL_BAJO` (≤ 10 %), `NORMAL`, `NIVEL_ALTO` (≥ 90 %), `ERROR_SENSOR` o `SIN_LECTURA`.

### `POST /api/control`
```json
{ "accion": "silenciar" }
```
Acciones: `silenciar`, `reactivar`, `probar_buzzer`, `probar_leds`.
La alarma silenciada se rearma sola cuando el nivel vuelve a `NORMAL`.

## Carro de riego

### `GET /api/estado`
```json
{
  "dispositivo": "dtu_carro",
  "modo": "ruta",
  "mensaje": "hacia punto 2 (7.4 m)",
  "gps": { "fix": true, "lat": 19.5040123, "lon": -99.1468456, "satelites": 9 },
  "rumbo": 87.5,
  "ruta": { "nombre": "Huerto norte", "punto_actual": 2, "total_puntos": 6, "distancia_siguiente_m": 7.4 },
  "riego": false,
  "wifi_rssi": -58
}
```
`modo`: `detenido`, `manual` o `ruta`.

### `POST /api/mover` (control remoto)
```json
{ "direccion": "adelante", "velocidad": 70 }
```
`direccion`: `adelante`, `atras`, `izquierda`, `derecha`, `alto`. `velocidad`: 0–100 (% de PWM).
La app repite la orden cada 300 ms mientras se mantiene presionado el botón. Si el carro deja de
recibirla por 1 s se detiene solo (hombre muerto), por seguridad si se pierde la red.
Mover el carro a mano detiene la ruta que estuviera siguiendo.

### `POST /api/riego`
```json
{ "encendido": true }
```

### `POST /api/ruta`: objeto de ruta
```json
{
  "version": 1,
  "nombre": "Ruta 2026-12-05 18:30",
  "creada": "2026-12-05T18:30:00",
  "velocidad": 60,
  "tolerancia_m": 3,
  "riego": "en_puntos",
  "puntos": [
    { "id": 1, "lat": 19.5040123, "lon": -99.1468456, "riego_s": 5 },
    { "id": 2, "lat": 19.5041010, "lon": -99.1466002, "riego_s": 0 }
  ]
}
```
| Campo | Significado |
|---|---|
| `velocidad` | % de PWM de los motores al avanzar |
| `tolerancia_m` | radio en metros para dar un punto por alcanzado (el GPS tiene ±2–5 m de error) |
| `riego` | `en_puntos` (se detiene y riega `riego_s` segundos en cada punto), `continuo` (bomba encendida todo el recorrido) o `apagado` |
| `puntos` | lista ordenada; coordenadas en grados decimales (WGS84) |

El carro valida la ruta, la guarda en `ruta.json` (sobrevive a reinicios) y responde
`{"ok": true, "puntos": 2}` o `{"error": "..."}` con código 400.

Es el mismo formato que la app guarda y abre como archivo `.json`, así que una ruta se puede
editar a mano o compartir entre teléfonos.

### `GET /api/ruta`
Regresa la ruta guardada en el carro.

### `POST /api/ruta/iniciar` y `POST /api/ruta/detener`
Sin cuerpo. Iniciar empieza desde el primer punto.

## Cómo sigue la ruta el carro
1. Lee su posición del GPS y su rumbo de la brújula.
2. Calcula la distancia (haversine) y el rumbo hacia el punto siguiente.
3. Si el error de rumbo es mayor a 50° gira en su lugar; si no, avanza corrigiendo con
   velocidad diferencial (`GANANCIA_GIRO` en `config.py`).
4. Al llegar dentro de `tolerancia_m`, riega si toca y pasa al siguiente punto.
5. Sin señal GPS se detiene y espera; sin brújula detiene la ruta.

## Carro por Bluetooth LE (Carrito_ESP32)

Además de Wi-Fi, el carro anuncia el servicio UART de Nordic con el nombre `Carrito_ESP32`
(se cambia con `BLE_NOMBRE` en `config.py`). La app también encuentra `Carrito_ESP32_BLE` (el `Carro/main.py` del equipo), porque ambos usan el mismo protocolo. En la pestaña **Carro** de la app elige **Bluetooth** y toca **Conectar**.

| UUID | Uso |
|---|---|
| `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` | Servicio UART |
| `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` | RX: la app escribe las órdenes |
| `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` | TX: el ESP32 notifica el eco de cada orden |

Cada orden es un solo carácter:

| Carácter | Acción |
|---|---|
| `f` / `b` | adelante / atrás |
| `l` / `r` | giro sobre su eje a la izquierda / derecha |
| `s` | alto |
| `0`–`9`, `q` | velocidad: 0, 75, 100, 125, 150, 175, 200, 215, 230, 245, 255 (escala 0–255) |
| `W` / `w` | bomba de riego encendida / apagada (el firmware DTU también acepta `p` / `o`) |
| `V` / `v` | claxon encendido / apagado |

- La app manda `f`, `b`, `l` o `r` al presionar una flecha y `s` al soltarla; el slider de velocidad se traduce al carácter más cercano.
- Por BLE no hay hombre muerto: la orden sigue hasta recibir `s`, pero **si el teléfono se desconecta el carro frena**.
- Una orden de movimiento por BLE cancela la ruta que se esté siguiendo (igual que `/api/mover`).
- `GET /api/estado` incluye `"ble_conectado": true|false` cuando el Wi-Fi también está activo.
- Pines (iguales al código del carrito del equipo): L298N ENA 25, IN1 26, IN2 27, IN3 14, IN4 12, ENB 13; claxon GPIO 4; bomba GPIO 16. El RX del GPS pasó al GPIO 34.
- Por Wi-Fi el claxon es `POST /api/claxon` con `{"encendido": true|false}`.

## Servidor DTU (consulta desde cualquier red)

Los ESP32 mandan su `GET /api/estado` al servidor `https://geomb.duckdns.org` (puerto 443) y la app lo lee
cuando el teléfono no está en la misma red Wi-Fi. Todo lo local (Wi-Fi en la misma red y Bluetooth) sigue
igual; si el servidor no está configurado o no responde, nada cambia.

| Método y ruta | Quién | Uso |
|---|---|---|
| `POST /api/dtu/<id>` | ESP32 `tanque` / `carro` | guarda su estado (objeto JSON, máx. 8 KB) |
| `GET /api/dtu/<id>/ultimo` | `app` o el mismo ESP32 | última lectura + `edad_s` |
| `GET /api/dtu/<id>/historial?limite=100&desde=<epoch>` | `app` o el mismo ESP32 | lecturas guardadas |
| `GET /api/dtu/estado` | `app` | última hora de cada dispositivo |

### Claves y firma

- Una clave por firmante en el servidor (`DTU_CLAVE_TANQUE`, `DTU_CLAVE_CARRO`, `DTU_CLAVE_APP`), 64 hex.
  `deploy_backend.sh` (repo `metrobus_app`) las crea si faltan y las imprime al final; volver a desplegar no las cambia.
- Cada ESP32 solo puede escribir y leer lo suyo; la clave `app` solo lee.
- La clave **nunca viaja**: cada petición lleva
  `X-DTU-Id`, `X-DTU-Ts` (hora UNIX), `X-DTU-Nonce` (hex al azar) y
  `X-DTU-Firma = hex(HMAC-SHA256(clave, METODO\nRUTA\nTS\nNONCE\nSHA256hex(cuerpo)))`.
  El servidor rechaza firmas de más de 5 minutos o repetidas.
- El ESP32 verifica el certificado del servidor con las raíces de Let's Encrypt (ISRG Root X1/X2) incluidas en
  `firmware/comun/nube.py` (requiere MicroPython ≥ 1.23). La app usa HTTPS con las raíces del sistema.

### Configuración

- ESP32: en `config.py` pon `NUBE_CLAVE = "<DTU_CLAVE_TANQUE o DTU_CLAVE_CARRO>"` y sube `nube.py`.
  El tanque manda cada 60 s y al cambiar la alerta; el carro cada 30 s, nunca mientras lo manejas
  (en ruta se detiene ~2 s mientras envía y sigue solo).
- App: en `local.properties` agrega `DTU_CLAVE_APP=<clave>` y recompila. En Tanque y Carro, si no alcanza al
  ESP32 por la red local, muestra el último dato del servidor con la leyenda "Vía servidor · dato de hace …".
- Ninguna clave va en GitHub (`config.py` y `local.properties` están en `.gitignore`).

## Conectar el Wi-Fi desde la terminal (Thonny, sin guardar credenciales)

Al encender, el tanque y el carro esperan `MENU_ESPERA_S` segundos (5 por omisión). Con el ESP32 conectado
por cable USB y la terminal de Thonny abierta, presiona **ENTER** y aparece un menú:

1. **Buscar redes**: lista las redes de 2.4 GHz con su señal y tipo; eliges el número y escribes la contraseña.
2. **Escribir el nombre de la red** (redes ocultas).
3. **Usar la red de `config.py`** (si tiene una).
4. **Seguir sin Wi-Fi** (solo Bluetooth / funciones locales).

Después pide, opcionalmente, la clave del servidor DTU.

- Lo que escribes vive **solo en la RAM**: no se guarda en la flash y se borra al reiniciar o quitar la corriente.
- Thonny muestra la contraseña mientras la tecleas (MicroPython no puede ocultarla); el programa nunca la imprime.
- Si nadie presiona ENTER (equipo sin computadora), sigue solo con `config.py`; con `SSID` vacío, arranca sin Wi-Fi.
- Tras conectar, revisa si hay internet: avisa si la red tiene **portal cautivo** (Infinitum Móvil, etc.), donde
  la red local funciona pero el servidor DTU no.
- Las redes **WPA2-Enterprise** (usuario y contraseña institucional) aparecen marcadas como no compatibles:
  MicroPython no las soporta.
- Desactívalo con `MENU_WIFI = False` en `config.py`.

## Estado por Bluetooth (sin Wi-Fi)

El tanque (`DTU_Tanque`) y el carro (`Carrito_ESP32`) mandan su estado por Bluetooth LE mientras hay un
teléfono conectado: el mismo JSON de `GET /api/estado`, una línea por objeto (empieza con `{` y termina en
`\n`), cada `BLE_INTERVALO_S` segundos (2 por omisión). Va partido según el MTU de la conexión (la app pide
247; con el mínimo, trozos de 20 bytes) y la app lo une.

| Tanque | Acción |
|---|---|
| `e` | manda el estado ahora |
| `m` / `r` | silenciar / reactivar la alarma |
| `b` / `l` | probar buzzer / probar LEDs |

El carro acepta además `e` (estado ahora); sus ecos de órdenes siguen siendo un solo carácter.

En la app:
- **Tanque › Conectar tanque por Bluetooth**: mientras llegan datos por Bluetooth se usan en lugar de la
  red (leyenda "por Bluetooth (no necesita Wi-Fi)"), se guardan en el historial y los botones de silenciar
  y probar mandan la orden por Bluetooth. Si dejan de llegar 8 s, vuelve a Wi-Fi local o al servidor.
- **Carro › Bluetooth › Conectar**: además del control, muestra modo, GPS, rumbo, ruta y bomba.
