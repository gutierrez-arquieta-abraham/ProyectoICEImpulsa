package esimez.iceimpulsa.PoyectoDTU;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Conexión Bluetooth LE (servicio UART de Nordic) con los ESP32 del Proyecto DTU:
 *  - CARRO ("Carrito_ESP32" / "Carrito_ESP32_BLE"): órdenes de un carácter
 *    (f, b, l, r, s, 0-9, q, W/w bomba, V/v claxon, e estado) y eco de cada orden.
 *  - TANQUE ("DTU_Tanque"): órdenes e (estado), m (silenciar), r (reactivar),
 *    b (probar buzzer), l (probar LEDs).
 * Ambos mandan su estado como una línea JSON ("{...}\n") partida en trozos; aquí se
 * une y se entrega completa a Oyente.lineaJson(). Hay una conexión por dispositivo y
 * sobrevive al cambiar de pestaña.
 *
 * Los permisos (BLUETOOTH_SCAN/CONNECT o ubicación en Android < 12) los pide la
 * pantalla antes de llamar a conectar() (ver PermisosBle).
 */
@SuppressLint("MissingPermission")
public class BleDTU {

    public enum Dispositivo {
        CARRO("el carro", "Carrito_ESP32", "Carrito_ESP32_BLE"),
        TANQUE("el tanque", "DTU_Tanque");

        final String descripcion;
        final String[] nombres;

        Dispositivo(String descripcion, String... nombres) {
            this.descripcion = descripcion;
            this.nombres = nombres;
        }

        public String nombre() {
            return nombres[0];
        }
    }

    /** Compatibilidad: nombre del carro. */
    public static final String NOMBRE = "Carrito_ESP32";
    private static final UUID SERVICIO = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID RX = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID TX = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long TIEMPO_BUSQUEDA_MS = 10_000;

    public enum Estado { DESCONECTADO, BUSCANDO, CONECTANDO, CONECTADO }

    public interface Oyente {
        void estado(Estado estado, String detalle);

        void eco(char comando);

        /** Estado completo que manda el ESP32 cada pocos segundos (ya marcado "_via_bluetooth"). */
        default void lineaJson(JSONObject json) { }
    }

    private static final Map<Dispositivo, BleDTU> instancias = new EnumMap<>(Dispositivo.class);

    private final Context contexto;
    private final Dispositivo dispositivo;
    private final EnsambladorLineas ensamblador = new EnsambladorLineas(new EnsambladorLineas.Salida() {
        @Override
        public void eco(char c) {
            principal.post(() -> {
                Oyente o = oyente;
                if (o != null) o.eco(c);
            });
        }

        @Override
        public void linea(String texto) {
            entregarLinea(texto);
        }
    });
    private Oyente oyente;
    private final Handler principal = new Handler(Looper.getMainLooper());
    private BluetoothLeScanner escaner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx;
    private Estado estado = Estado.DESCONECTADO;
    private String nombreConectado;

    private BleDTU(Context contexto, Dispositivo dispositivo) {
        this.contexto = contexto.getApplicationContext();
        this.dispositivo = dispositivo;
        this.nombreConectado = dispositivo.nombre();
    }

    /** Una conexión por dispositivo para toda la app: sobrevive al cambiar de pestaña. */
    public static synchronized BleDTU de(Context contexto, Dispositivo dispositivo) {
        BleDTU b = instancias.get(dispositivo);
        if (b == null) {
            b = new BleDTU(contexto, dispositivo);
            instancias.put(dispositivo, b);
        }
        return b;
    }

    public static BleDTU carro(Context contexto) {
        return de(contexto, Dispositivo.CARRO);
    }

    public static BleDTU tanque(Context contexto) {
        return de(contexto, Dispositivo.TANQUE);
    }

    /** Suelta todas las conexiones (al cerrar la app). */
    public static synchronized void desconectarTodos() {
        for (BleDTU b : instancias.values()) b.desconectar();
    }

    /** La pantalla visible se registra para recibir avisos (null al salir). */
    public void setOyente(Oyente oyente) {
        this.oyente = oyente;
    }

    public String nombreConectado() {
        return nombreConectado;
    }

    public Estado estado() {
        return estado;
    }

    public boolean conectado() {
        return estado == Estado.CONECTADO && rx != null;
    }

    private void avisar(Estado nuevo, String detalle) {
        estado = nuevo;
        principal.post(() -> {
            Oyente o = oyente;
            if (o != null) o.estado(nuevo, detalle);
        });
    }

    /** Busca el dispositivo por su nombre y se conecta. */
    public void conectar() {
        BluetoothManager bm = (BluetoothManager) contexto.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adaptador = bm == null ? null : bm.getAdapter();
        if (adaptador == null) {
            avisar(Estado.DESCONECTADO, "Este teléfono no tiene Bluetooth");
            return;
        }
        if (!adaptador.isEnabled()) {
            avisar(Estado.DESCONECTADO, "Activa el Bluetooth del teléfono");
            return;
        }
        desconectar();
        escaner = adaptador.getBluetoothLeScanner();
        if (escaner == null) {
            avisar(Estado.DESCONECTADO, "No se pudo iniciar la búsqueda BLE");
            return;
        }
        // Solo por nombre: el tanque y el carro anuncian el mismo servicio UART
        List<ScanFilter> filtros = new ArrayList<>();          // los filtros se combinan con "o"
        for (String n : dispositivo.nombres) filtros.add(new ScanFilter.Builder().setDeviceName(n).build());
        ScanSettings ajustes = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        avisar(Estado.BUSCANDO, "Buscando " + dispositivo.nombre() + "…");
        escaner.startScan(filtros, ajustes, busqueda);
        principal.postDelayed(tiempoAgotado, TIEMPO_BUSQUEDA_MS);
    }

    private final Runnable tiempoAgotado = this::busquedaAgotada;

    private void busquedaAgotada() {
        if (estado == Estado.BUSCANDO) {
            detenerBusqueda();
            avisar(Estado.DESCONECTADO, "No se encontró " + dispositivo.nombre() + ". ¿Está encendido y cerca?");
        }
    }

    private final ScanCallback busqueda = new ScanCallback() {
        @Override
        public void onScanResult(int tipo, ScanResult resultado) {
            if (estado != Estado.BUSCANDO) return;
            detenerBusqueda();
            BluetoothDevice disp = resultado.getDevice();
            String nombre = resultado.getScanRecord() != null ? resultado.getScanRecord().getDeviceName() : null;
            nombreConectado = nombre != null ? nombre : dispositivo.nombre();
            avisar(Estado.CONECTANDO, "Conectando con " + nombreConectado + "…");
            gatt = disp.connectGatt(contexto, false, llamadas, BluetoothDevice.TRANSPORT_LE);
        }

        @Override
        public void onScanFailed(int codigo) {
            avisar(Estado.DESCONECTADO, "Falló la búsqueda BLE (" + codigo + ")");
        }
    };

    private void detenerBusqueda() {
        principal.removeCallbacks(tiempoAgotado);
        if (escaner != null) {
            try {
                escaner.stopScan(busqueda);
            } catch (IllegalStateException ignorada) {
                // el Bluetooth se apagó a media búsqueda
            }
        }
    }

    private final BluetoothGattCallback llamadas = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int nuevoEstado) {
            if (nuevoEstado == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                // Paquetes más grandes: el estado JSON llega en 1-2 trozos en vez de ~15
                if (!g.requestMtu(247)) g.discoverServices();
            } else {
                rx = null;
                g.close();
                if (g == gatt) gatt = null;
                avisar(Estado.DESCONECTADO, "Se desconectó " + dispositivo.descripcion);
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            g.discoverServices();
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService servicio = g.getService(SERVICIO);
            if (servicio == null) {
                avisar(Estado.DESCONECTADO, "El dispositivo no tiene el servicio UART");
                g.disconnect();
                return;
            }
            rx = servicio.getCharacteristic(RX);
            BluetoothGattCharacteristic tx = servicio.getCharacteristic(TX);
            if (tx != null) {
                g.setCharacteristicNotification(tx, true);
                BluetoothGattDescriptor d = tx.getDescriptor(CCCD);
                if (d != null) escribirDescriptor(g, d);
            }
            ensamblador.reiniciar();
            avisar(Estado.CONECTADO, "Conectado a " + nombreConectado + " por Bluetooth");
        }

        // Android 13+
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] valor) {
            entregarEco(valor);
        }

        // Android 12 o anterior
        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) entregarEco(c.getValue());
        }
    };

    private void entregarEco(byte[] valor) {
        ensamblador.agregar(valor);
    }

    private void entregarLinea(String texto) {
        final JSONObject json;
        try {
            json = new JSONObject(texto);
            json.put("_via_bluetooth", true);
        } catch (JSONException e) {
            return;                                 // trozo perdido: se espera la siguiente línea
        }
        principal.post(() -> {
            Oyente o = oyente;
            if (o != null) o.lineaJson(json);
        });
    }

    @SuppressWarnings("deprecation")
    private void escribirDescriptor(BluetoothGatt g, BluetoothGattDescriptor d) {
        byte[] activar = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(d, activar);
        } else {
            d.setValue(activar);
            g.writeDescriptor(d);
        }
    }

    /** Envía una orden de un carácter (ver la descripción de la clase). */
    @SuppressWarnings("deprecation")
    public boolean enviar(char comando) {
        BluetoothGatt g = gatt;
        BluetoothGattCharacteristic c = rx;
        if (g == null || c == null) return false;
        byte[] dato = String.valueOf(comando).getBytes(StandardCharsets.UTF_8);
        int tipo = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return g.writeCharacteristic(c, dato, tipo) == BluetoothGatt.GATT_SUCCESS;
        }
        c.setWriteType(tipo);
        c.setValue(dato);
        return g.writeCharacteristic(c);
    }

    public void desconectar() {
        detenerBusqueda();
        rx = null;
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
            gatt = null;
        }
        if (estado != Estado.DESCONECTADO) avisar(Estado.DESCONECTADO, "Bluetooth desconectado");
    }

    /** Velocidad de la app (30-100 %) al carácter más cercano de la tabla del carrito. */
    public static char comandoVelocidad(int porcentaje) {
        final int[] tabla = {0, 75, 100, 125, 150, 175, 200, 215, 230, 245, 255};
        final char[] cmd = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'q'};
        int objetivo = Math.round(porcentaje * 255f / 100f);
        int mejor = 0;
        for (int i = 1; i < tabla.length; i++) {
            if (Math.abs(tabla[i] - objetivo) < Math.abs(tabla[mejor] - objetivo)) mejor = i;
        }
        return cmd[mejor];
    }
}
