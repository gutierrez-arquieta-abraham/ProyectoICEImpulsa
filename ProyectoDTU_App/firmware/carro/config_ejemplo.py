# Copia este archivo como config.py en el ESP32 del carro y ajusta tus datos.
# config.py NO se sube a GitHub (está en .gitignore).
# Red Wi-Fi fija (opcional). Déjala vacía si prefieres escribirla cada vez en el
# menú de la terminal de Thonny: así la contraseña no queda guardada en el ESP32.
SSID = "NOMBRE_DE_TU_RED_2.4GHz"
PASSWORD = "CONTRASENA_DE_TU_RED"

# Menú de arranque por la terminal (cable USB + Thonny): ENTER en los primeros
# MENU_ESPERA_S segundos para elegir red y escribir credenciales (solo RAM).
MENU_WIFI = True
MENU_ESPERA_S = 5

# --- Conexiones con la app ---
USAR_WIFI = True                # control por Wi-Fi (API JSON) y envío de rutas
USAR_BLE = True                 # control remoto por Bluetooth LE (servicio UART)
BLE_NOMBRE = "Carrito_ESP32"    # la app busca "Carrito_ESP32" o "Carrito_ESP32_BLE"
BLE_INTERVALO_S = 2             # cada cuántos segundos se manda el estado al teléfono
VELOCIDAD_INICIAL = 200         # 0-255, igual que el código original del carrito

# --- Puente H L298N (mismos pines que el Carrito_ESP32) ---
MOTOR_IZQ_EN, MOTOR_IZQ_IN1, MOTOR_IZQ_IN2 = 25, 26, 27     # ENA, IN1, IN2
MOTOR_DER_EN, MOTOR_DER_IN3, MOTOR_DER_IN4 = 13, 14, 12     # ENB, IN3, IN4
# Ojo: GPIO12 es pin de arranque; si el ESP32 no arranca con el L298N conectado,
# desconecta IN4 al encender o muévelo a otro pin (p. ej. 33).
MOTOR_IZQ_INVERTIDO = False     # pon True si ese motor gira al revés
MOTOR_DER_INVERTIDO = False

# --- Bomba de riego y claxon (mismos pines que Carro/main.py del equipo) ---
PIN_BOMBA = 16                  # W / w por Bluetooth
BOMBA_ACTIVA_EN_ALTO = True     # pon False si tu relevador se activa con 0
PIN_CLAXON = 4                  # V / v por Bluetooth; None si no hay claxon
CLAXON_ACTIVO_EN_ALTO = True

# --- GPS NEO-6M (TX del GPS -> GPS_RX del ESP32) ---
GPS_UART = 2
GPS_RX, GPS_TX = 34, 17         # GPIO16 ahora es la bomba; 34 solo es entrada (sirve para RX)
GPS_BAUDIOS = 9600

# --- Brújula QMC5883L (GY-271) ---
I2C_SDA, I2C_SCL = 21, 22
BRUJULA_OFFSET_X = 0    # calibración: (max_x + min_x) / 2 al girar el carro 360°
BRUJULA_OFFSET_Y = 0    # calibración: (max_y + min_y) / 2
DECLINACION = 4.5       # grados, declinación magnética aproximada de la CDMX (verifícala)
BRUJULA_GIRO = 0        # grados para corregir cómo quedó montado el módulo

# --- Navegación ---
GANANCIA_GIRO = 0.6     # corrección de velocidad por grado de error de rumbo

# --- Servidor del Proyecto DTU (consulta desde cualquier red) ---
# Deja NUBE_CLAVE vacía para no usar el servidor: el control local sigue igual.
# La clave la imprime deploy_backend.sh al final (DTU_CLAVE_CARRO). NO la subas a GitHub.
NUBE_URL = "https://geomb.duckdns.org"
NUBE_ID = "carro"
NUBE_CLAVE = ""
NUBE_INTERVALO_S = 30          # cada cuántos segundos se manda el estado
NUBE_EXIGIR_CERTIFICADO = True   # verifica el certificado del servidor (MicroPython >= 1.23)
