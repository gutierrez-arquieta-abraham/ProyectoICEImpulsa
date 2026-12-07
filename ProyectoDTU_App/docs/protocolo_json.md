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
