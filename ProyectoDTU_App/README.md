# ProyectoDTU App: tanque DTU + carro de riego

App Android (Java) y firmware MicroPython para ESP32 del Proyecto DTU / ICE Impulsa.

| Pestaña | Qué hace |
|---|---|
| **Tanque** | Nivel del tanque en tiempo real con la barra de 9 LEDs, alertas de nivel bajo/alto, silenciar la alarma y probar buzzer y LEDs |
| **Carro** | Control remoto por Wi-Fi (flechas, velocidad y bomba de riego) |
| **Ruta** | Planifica la ruta del carro sobre Google Maps, la guarda/abre como `.json`, la envía al carro y muestra su posición |
| **Historial** | Gráfica y lista del nivel guardadas en el teléfono (SQLite), por 1 h, 24 h o 7 días |

## Estructura
```
ProyectoDTU_App/
├── android/            Proyecto de Android Studio (paquete esimez.iceimpulsa.PoyectoDTU)
├── firmware/
│   ├── comun/          wifi.py y servidor_http.py (se suben a los dos ESP32)
│   ├── tanque/         main.py + config_ejemplo.py del medidor de nivel
│   └── carro/          main.py + config_ejemplo.py del coche de riego
└── docs/protocolo_json.md   Todos los objetos JSON que se intercambian
```

## Firmware
1. En cada ESP32 sube con Thonny: `main.py` de su carpeta, `wifi.py`, `servidor_http.py` y un `config.py`
   hecho a partir de `config_ejemplo.py` con tu red Wi-Fi (2.4 GHz).
2. Al encender, la consola muestra `En la app, IP del tanque: 192.168.x.x` (o del carro).
3. El carro supone L298N, GPS NEO-6M, brújula QMC5883L y relevador para la bomba; ajusta los pines en `config.py`.
   Sube también `firmware/comun/ble_uart.py`: el carro se controla por Wi-Fi **o** por Bluetooth LE (`Carrito_ESP32`, protocolo de un carácter `f/b/l/r/s`, `0-9/q`, `W/w` bomba, `V/v` claxon; ver `docs/protocolo_json.md`).

## App
1. Abre `android/` en Android Studio.
2. En `local.properties` agrega la llave de Google Maps (la misma de GeoMB):
   ```
   MAPS_API_KEY=AIza...
   ```
   `local.properties` no se sube al repositorio.
3. En Google Cloud Console, en las restricciones de esa llave, agrega la app Android
   `esimez.iceimpulsa.PoyectoDTU` con la huella SHA-1 de tu certificado
   (`./gradlew signingReport` o Android Studio → Gradle → signingReport).
4. Ejecuta la app, toca el engrane y escribe las IP del tanque y del carro. El teléfono debe estar en la misma red Wi-Fi.

## Seguridad
- `config.py` (contraseña del Wi-Fi) y `local.properties` (llave de Maps) están en `.gitignore`.
- Los ESP32 aceptan órdenes de cualquier equipo en la red local, sin contraseña: úsalos solo en redes de confianza.

4. Sube también `firmware/comun/menu_wifi.py`: con Thonny abierto, presiona ENTER al arrancar para elegir la red Wi-Fi y escribir la contraseña sin guardarla (ver `docs/protocolo_json.md`).
5. Sin Wi-Fi: el tanque (`DTU_Tanque`) y el carro mandan su estado por Bluetooth; en la app usa *Conectar tanque por Bluetooth* o el modo Bluetooth del carro (sube también `ble_uart.py` al tanque).
6. *(Opcional)* Para ver el tanque y el carro desde cualquier red, configura el servidor DTU: claves en `config.py` (`NUBE_CLAVE`) y en `local.properties` (`DTU_CLAVE_APP`). Ver `docs/protocolo_json.md` → *Servidor DTU*.
