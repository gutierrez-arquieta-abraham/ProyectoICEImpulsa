# Copia este archivo como config.py en el ESP32 del carro y ajusta tus datos.
# config.py NO se sube a GitHub (está en .gitignore).
SSID = "NOMBRE_DE_TU_RED_2.4GHz"
PASSWORD = "CONTRASENA_DE_TU_RED"

# --- Puente H L298N ---
MOTOR_IZQ_EN, MOTOR_IZQ_IN1, MOTOR_IZQ_IN2 = 14, 27, 26
MOTOR_DER_EN, MOTOR_DER_IN3, MOTOR_DER_IN4 = 32, 25, 33
MOTOR_IZQ_INVERTIDO = False     # pon True si ese motor gira al revés
MOTOR_DER_INVERTIDO = False

# --- Bomba de riego (relevador) ---
PIN_BOMBA = 13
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
