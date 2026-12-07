package esimez.iceimpulsa.PoyectoDTU;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Map;

/**
 * Control remoto del carro por Wi-Fi o por Bluetooth LE.
 *
 * Wi-Fi: mientras se mantiene presionada una flecha se repite la orden cada 300 ms;
 * el firmware frena si deja de recibirla por 1 s (hombre muerto).
 *
 * Bluetooth (Carrito_ESP32): se manda un carácter al presionar (f, b, l, r) y "s" al
 * soltar; la velocidad se manda como 0-9 / q, la bomba como W / w y el claxon como V / v. Si se pierde la
 * conexión BLE el firmware frena el carro.
 */
public class CarroFragment extends Fragment implements BleCarro.Oyente {

    private static final long REPETIR_MS = 300;
    private static final long ESTADO_MS = 1500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView txtEstado, txtVelocidad;
    private MaterialSwitch switchRiego;
    private MaterialButton btnBle;
    private BleCarro ble;
    private boolean modoBle;
    private int velocidad = 70;
    private char ultimaVelocidadBle;
    private String direccionActual;
    private boolean actualizandoSwitch;

    private final ActivityResultLauncher<String[]> pedirPermisosBle =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), this::permisosBle);

    private final Runnable repetirOrden = new Runnable() {
        @Override
        public void run() {
            if (direccionActual == null) return;
            mover(direccionActual);
            handler.postDelayed(this, REPETIR_MS);
        }
    };

    private final Runnable consultarEstado = new Runnable() {
        @Override
        public void run() {
            if (!modoBle) pedirEstado();
            handler.postDelayed(this, ESTADO_MS);
        }
    };

    private String url(String camino) {
        return Preferencias.urlBase(Preferencias.ipCarro(requireContext())) + camino;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup contenedor, @Nullable Bundle estado) {
        View v = inflater.inflate(R.layout.fragment_carro, contenedor, false);
        txtEstado = v.findViewById(R.id.txt_estado_carro);
        txtVelocidad = v.findViewById(R.id.txt_velocidad);
        switchRiego = v.findViewById(R.id.switch_riego);
        btnBle = v.findViewById(R.id.btn_ble_conectar);
        Slider slider = v.findViewById(R.id.slider_velocidad);
        MaterialButtonToggleGroup grupo = v.findViewById(R.id.grupo_conexion);
        ble = BleCarro.instancia(requireContext());

        configurarFlecha(v.findViewById(R.id.btn_adelante), "adelante");
        configurarFlecha(v.findViewById(R.id.btn_atras), "atras");
        configurarFlecha(v.findViewById(R.id.btn_izquierda), "izquierda");
        configurarFlecha(v.findViewById(R.id.btn_derecha), "derecha");
        v.findViewById(R.id.btn_alto).setOnClickListener(b -> soltar());
        configurarClaxon(v.findViewById(R.id.btn_claxon));

        txtVelocidad.setText(String.format(Locale.US, "Velocidad: %d %%", velocidad));
        slider.addOnChangeListener((s, valor, delUsuario) -> {
            velocidad = (int) valor;
            txtVelocidad.setText(String.format(Locale.US, "Velocidad: %d %%", velocidad));
            if (modoBle) enviarVelocidadBle(false);
        });
        switchRiego.setOnCheckedChangeListener((b, encendido) -> {
            if (!actualizandoSwitch) riego(encendido);
        });

        modoBle = Preferencias.carroPorBluetooth(requireContext());
        grupo.check(modoBle ? R.id.btn_modo_ble : R.id.btn_modo_wifi);
        grupo.addOnButtonCheckedListener((g, id, marcado) -> {
            if (marcado) cambiarModo(id == R.id.btn_modo_ble);
        });
        btnBle.setOnClickListener(b -> {
            if (ble.estado() == BleCarro.Estado.DESCONECTADO) conectarBle();
            else ble.desconectar();
        });
        aplicarModo();
        return v;
    }

    // ------------------------------------------------------------------ modo
    private void cambiarModo(boolean usarBle) {
        if (usarBle == modoBle) return;
        if (direccionActual != null) soltar();
        modoBle = usarBle;
        Preferencias.guardarCarroPorBluetooth(requireContext(), usarBle);
        if (!usarBle) ble.desconectar();
        aplicarModo();
    }

    private void aplicarModo() {
        btnBle.setVisibility(modoBle ? View.VISIBLE : View.GONE);
        if (modoBle) {
            estado(ble.estado(), ble.conectado() ? "Conectado a " + ble.nombreConectado() + " por Bluetooth"
                    : "Toca \"Conectar\" para buscar el carro por Bluetooth");
        } else {
            txtEstado.setText("Conectando por Wi-Fi…");
        }
    }

    // ------------------------------------------------------------------ flechas
    @SuppressLint("ClickableViewAccessibility")
    private void configurarFlecha(View boton, String direccion) {
        boton.setOnTouchListener((v, evento) -> {
            switch (evento.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    presionar(direccion);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    soltar();
                    return true;
                default:
                    return false;
            }
        });
        // Accesibilidad (TalkBack): un toque mueve el carro medio segundo
        boton.setOnClickListener(v -> {
            presionar(direccion);
            handler.postDelayed(this::soltar, 500);
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void configurarClaxon(View boton) {
        boton.setOnTouchListener((v, evento) -> {
            switch (evento.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    claxon(true);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    claxon(false);
                    return true;
                default:
                    return false;
            }
        });
        boton.setOnClickListener(v -> {
            claxon(true);
            handler.postDelayed(() -> claxon(false), 400);
        });
    }

    /** Claxon: V/v por Bluetooth o POST /api/claxon por Wi-Fi. */
    private void claxon(boolean encendido) {
        if (modoBle) {
            if (encendido) enviarBle('V');
            else if (ble.conectado()) ble.enviar('v');
            return;
        }
        JSONObject cuerpo = new JSONObject();
        try {
            cuerpo.put("encendido", encendido);
        } catch (JSONException ignorada) {
            return;
        }
        ApiCliente.post(url("/api/claxon"), cuerpo, silencioso());
    }

    private void presionar(String direccion) {
        direccionActual = direccion;
        if (modoBle) {
            enviarBle(comandoBle(direccion));
            return;
        }
        handler.removeCallbacks(repetirOrden);
        handler.post(repetirOrden);
    }

    private void soltar() {
        direccionActual = null;
        handler.removeCallbacks(repetirOrden);
        if (modoBle) enviarBle('s');
        else mover("alto");
    }

    private static char comandoBle(String direccion) {
        switch (direccion) {
            case "adelante": return 'f';
            case "atras": return 'b';
            case "izquierda": return 'l';
            case "derecha": return 'r';
            default: return 's';
        }
    }

    // ------------------------------------------------------------------ Wi-Fi
    private void mover(String direccion) {
        JSONObject cuerpo = new JSONObject();
        try {
            cuerpo.put("direccion", direccion);
            cuerpo.put("velocidad", velocidad);
        } catch (JSONException ignorada) {
            return;
        }
        ApiCliente.post(url("/api/mover"), cuerpo, silencioso());
    }

    private void riego(boolean encendido) {
        if (modoBle) {
            if (!enviarBle(encendido ? 'W' : 'w')) {
                actualizandoSwitch = true;
                switchRiego.setChecked(!encendido);
                actualizandoSwitch = false;
            }
            return;
        }
        JSONObject cuerpo = new JSONObject();
        try {
            cuerpo.put("encendido", encendido);
        } catch (JSONException ignorada) {
            return;
        }
        ApiCliente.post(url("/api/riego"), cuerpo, new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject json) { }

            @Override
            public void error(String mensaje) {
                if (isAdded()) Toast.makeText(requireContext(), "Bomba: " + mensaje, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void pedirEstado() {
        ApiCliente.get(url("/api/estado"), new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject e) {
                mostrarEstado(e);
            }

            @Override
            public void error(String mensaje) {
                if (!isAdded() || modoBle) return;
                if (!NubeDTU.disponible()) {
                    txtEstado.setText("Sin conexión con el carro (" + url("") + ")");
                    return;
                }
                // Fuera de la red del carro: último estado que mandó al servidor DTU (solo lectura)
                NubeDTU.ultimo("carro", new ApiCliente.Respuesta() {
                    @Override
                    public void exito(JSONObject e) {
                        mostrarEstado(e);
                    }

                    @Override
                    public void error(String m) {
                        if (isAdded() && !modoBle) {
                            txtEstado.setText("Sin conexión con el carro (" + url("") + ") ni con el servidor: " + m);
                        }
                    }
                });
            }
        });
    }

    private void mostrarEstado(JSONObject e) {
        if (!isAdded() || modoBle) return;
        JSONObject gps = e.optJSONObject("gps");
        JSONObject ruta = e.optJSONObject("ruta");
        StringBuilder sb = new StringBuilder();
        sb.append("Modo: ").append(e.optString("modo")).append(" · ").append(e.optString("mensaje"));
        if (gps != null) {
            sb.append("\nGPS: ").append(gps.optBoolean("fix") ? "con señal" : "sin señal")
                    .append(" (").append(gps.optInt("satelites")).append(" satélites)");
        }
        if (!e.isNull("rumbo")) sb.append(" · Rumbo: ").append(e.optDouble("rumbo")).append("°");
        if (ruta != null && ruta.optInt("total_puntos") > 0) {
            sb.append("\nRuta: punto ").append(ruta.optInt("punto_actual"))
                    .append(" de ").append(ruta.optInt("total_puntos"));
        }
        if (e.optBoolean("_via_servidor")) sb.append("\n").append(NubeDTU.etiqueta(e));
        txtEstado.setText(sb.toString());
        actualizandoSwitch = true;
        switchRiego.setChecked(e.optBoolean("riego"));
        actualizandoSwitch = false;
    }

    private ApiCliente.Respuesta silencioso() {
        return new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject json) { }

            @Override
            public void error(String mensaje) { }
        };
    }

    // ------------------------------------------------------------------ Bluetooth
    private String[] permisosNecesarios() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private void conectarBle() {
        for (String p : permisosNecesarios()) {
            if (ContextCompat.checkSelfPermission(requireContext(), p) != PackageManager.PERMISSION_GRANTED) {
                pedirPermisosBle.launch(permisosNecesarios());
                return;
            }
        }
        ble.conectar();
    }

    private void permisosBle(Map<String, Boolean> resultado) {
        if (!resultado.containsValue(false)) {
            ble.conectar();
        } else if (isAdded()) {
            Toast.makeText(requireContext(), "Sin permiso de Bluetooth no se puede buscar el carro",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean enviarBle(char comando) {
        if (ble.conectado() && ble.enviar(comando)) return true;
        if (isAdded() && comando != 's') {
            Toast.makeText(requireContext(), "Conecta primero el carro por Bluetooth", Toast.LENGTH_SHORT).show();
        }
        return false;
    }

    private void enviarVelocidadBle(boolean forzar) {
        char c = BleCarro.comandoVelocidad(velocidad);
        if ((forzar || c != ultimaVelocidadBle) && ble.conectado() && ble.enviar(c)) {
            ultimaVelocidadBle = c;
        }
    }

    @Override
    public void estado(BleCarro.Estado estado, String detalle) {
        if (!isAdded() || !modoBle) return;
        txtEstado.setText(detalle);
        btnBle.setText(estado == BleCarro.Estado.DESCONECTADO ? R.string.ble_conectar : R.string.ble_desconectar);
        if (estado == BleCarro.Estado.CONECTADO) {
            enviarVelocidadBle(true);           // sincroniza la velocidad del slider con el carro
            enviarBle(switchRiego.isChecked() ? 'W' : 'w');
        }
    }

    @Override
    public void eco(char comando) {
        // El firmware confirma cada orden; se podría mostrar o registrar aquí.
    }

    // ------------------------------------------------------------------ ciclo de vida
    @Override
    public void onStart() {
        super.onStart();
        ble.setOyente(this);
        handler.post(consultarEstado);
    }

    @Override
    public void onStop() {
        super.onStop();
        if (direccionActual != null) soltar();
        handler.removeCallbacksAndMessages(null);
        ble.setOyente(null);
    }
}
