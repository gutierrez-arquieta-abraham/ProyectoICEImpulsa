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
import android.os.ParcelUuid;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Conexión Bluetooth LE con el "Carrito_ESP32" (servicio UART de Nordic).
 * La app escribe un carácter por orden en RX: f, b, l, r, s, 0-9, q, W/w (bomba), V/v (claxon).
 * Funciona con firmware/carro/main.py y con Carro/main.py del equipo ("Carrito_ESP32_BLE").
 * El ESP32 responde el mismo carácter por TX (notificación) como confirmación.
 *
 * Los permisos (BLUETOOTH_SCAN/CONNECT o ubicación en Android < 12) los pide
 * CarroFragment antes de llamar a conectar().
 */
@SuppressLint("MissingPermission")
public class BleCarro {

    public static final String NOMBRE = "Carrito_ESP32";
    private static final String[] NOMBRES = {"Carrito_ESP32", "Carrito_ESP32_BLE"};
    private static final UUID SERVICIO = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID RX = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID TX = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long TIEMPO_BUSQUEDA_MS = 10_000;

    public enum Estado { DESCONECTADO, BUSCANDO, CONECTANDO, CONECTADO }

    public interface Oyente {
        void estado(Estado estado, String detalle);
        void eco(char comando);
    }

    private static BleCarro instancia;

    private final Context contexto;
    private Oyente oyente;
    private final Handler principal = new Handler(Looper.getMainLooper());
    private BluetoothLeScanner escaner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx;
    private Estado estado = Estado.DESCONECTADO;
    private String nombreConectado = NOMBRE;

    private BleCarro(Context contexto) {
        this.contexto = contexto.getApplicationContext();
    }

    /** Una sola conexión para toda la app: sobrevive al cambiar de pestaña. */
    public static synchronized BleCarro instancia(Context contexto) {
        if (instancia == null) instancia = new BleCarro(contexto);
        return instancia;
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

    /** Busca el carro por su nombre y se conecta. */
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
        List<ScanFilter> filtros = new ArrayList<>();          // los filtros se combinan con "o"
        for (String n : NOMBRES) filtros.add(new ScanFilter.Builder().setDeviceName(n).build());
        filtros.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICIO)).build());
        ScanSettings ajustes = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        avisar(Estado.BUSCANDO, "Buscando " + NOMBRE + "…");
        escaner.startScan(filtros, ajustes, busqueda);
        principal.postDelayed(tiempoAgotado, TIEMPO_BUSQUEDA_MS);
    }

    private final Runnable tiempoAgotado = () -> {
        if (estado == Estado.BUSCANDO) {
            detenerBusqueda();
            avisar(Estado.DESCONECTADO, "No se encontró " + NOMBRE + ". ¿Está encendido y cerca?");
        }
    };

    private final ScanCallback busqueda = new ScanCallback() {
        @Override
        public void onScanResult(int tipo, ScanResult resultado) {
            if (estado != Estado.BUSCANDO) return;
            detenerBusqueda();
            BluetoothDevice disp = resultado.getDevice();
            String nombre = resultado.getScanRecord() != null ? resultado.getScanRecord().getDeviceName() : null;
            nombreConectado = nombre != null ? nombre : NOMBRE;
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
                g.discoverServices();
            } else {
                rx = null;
                g.close();
                if (g == gatt) gatt = null;
                avisar(Estado.DESCONECTADO, "Carro desconectado");
            }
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
        if (valor == null) return;
        for (byte b : valor) {
            char c = (char) b;
            principal.post(() -> {
                Oyente o = oyente;
                if (o != null) o.eco(c);
            });
        }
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

    /** Envía una orden de un carácter (f, b, l, r, s, 0-9, q, W, w, V, v). */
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
