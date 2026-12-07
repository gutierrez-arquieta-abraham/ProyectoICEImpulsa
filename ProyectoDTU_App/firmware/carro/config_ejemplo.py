# Copia este archivo como config.py en el ESP32 del carro y ajusta tus datos.
# config.py NO se sube a GitHub (está en .gitignore).
SSID = "NOMBRE_DE_TU_RED_2.4GHz"
PASSWORD = "CONTRASENA_DE_TU_RED"

# --- Conexiones con la app ---
USAR_WIFI = True                # control por Wi-Fi (API JSON) y envío de rutas
USAR_BLE = True                 # control remoto por Bluetooth LE (servicio UART)
BLE_NOMBRE = "Carrito_ESP32"    # nombre que busca la app
VELOCIDAD_INICIAL = 200         # 0-255, igual que el código original del carrito

# --- Puente H L298N (mismos pines que el Carrito_ESP32) ---
MOTOR_IZQ_EN, MOTOR_IZQ_IN1, MOTOR_IZQ_IN2 = 25, 26, 27     # ENA, IN1, IN2
MOTOR_DER_EN, MOTOR_DER_IN3, MOTOR_DER_IN4 = 13, 14, 12     # ENB, IN3, IN4
# Ojo: GPIO12 es pin de arranque; si el ESP32 no arranca con el L298N conectado,
# desconecta IN4 al encender o muévelo a otro pin (p. ej. 33).
MOTOR_IZQ_INVERTIDO = False     # pon True si ese motor gira al revés
MOTOR_DER_INVERTIDO = False

# --- Bomba de riego (relevador) ---
PIN_BOMBA = 4                   # antes 13; ahora 13 es ENB del L298N
BOMBA_ACTIVA_EN_ALTO = False    # muchos módulos de relevador se activan con 0

# --- GPS NEO-6M (TX del GPS -> GPS_RX del ESP32) ---
GPS_UART = 2
GPS_RX, GPS_TX = 16, 17
GPS_BAUDIOS = 9600

# --- Brújula QMC5883L (GY-271) ---
I2C_SDA, I2C_SCL = 21, 22
BRUJULA_OFFSET_X = 0    # calibración: (max_x + min_x) / 2 al girar el carro 360°
BRUJULA_OFFSET_Y = 0    # calibración: (max_y + min_y) / 2
DECLINACION = 4.5       # grados, declinación magnética aproximada de la CDMX (verifícala)
BRUJULA_GIRO = 0        # grados para corregir cómo quedó montado el módulo

# --- Navegación ---
GANANCIA_GIRO = 0.6     # corrección de velocidad por grado de error de rumbo
