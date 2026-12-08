package esimez.iceimpulsa.PoyectoDTU;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Map;

/** Nivel del tanque en tiempo real (Bluetooth, Wi-Fi local o servidor), alertas y pruebas del prototipo. */
public class TanqueFragment extends Fragment implements MonitorTanque.Oyente {

    private TextView txtConexion, txtNivel, txtAlerta, txtDetalle;
    private TanqueView vistaTanque;
    private Button btnSilenciar, btnBle;
    private boolean silenciado;

    private final ActivityResultLauncher<String[]> pedirPermisosBle =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), this::permisosBle);

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup contenedor, @Nullable Bundle estado) {
        View v = inflater.inflate(R.layout.fragment_tanque, contenedor, false);
        txtConexion = v.findViewById(R.id.txt_conexion);
        txtNivel = v.findViewById(R.id.txt_nivel);
        txtAlerta = v.findViewById(R.id.txt_alerta);
        txtDetalle = v.findViewById(R.id.txt_detalle);
        vistaTanque = v.findViewById(R.id.vista_tanque);
        btnSilenciar = v.findViewById(R.id.btn_silenciar);
        btnBle = v.findViewById(R.id.btn_ble_tanque);
        btnBle.setOnClickListener(b -> {
            BleDTU ble = MonitorTanque.get(requireContext()).bluetooth();
            if (ble.estado() != BleDTU.Estado.DESCONECTADO) {
                ble.desconectar();
            } else if (PermisosBle.concedidos(requireContext())) {
                ble.conectar();
            } else {
                pedirPermisosBle.launch(PermisosBle.necesarios());
            }
        });

        btnSilenciar.setOnClickListener(b -> control(silenciado ? "reactivar" : "silenciar"));
        v.findViewById(R.id.btn_probar_buzzer).setOnClickListener(b -> control("probar_buzzer"));
        v.findViewById(R.id.btn_probar_leds).setOnClickListener(b -> control("probar_leds"));
        txtConexion.setText("Conectando con " + MonitorTanque.get(requireContext()).urlBase() + " …");
        return v;
    }

    @Override
    public void onStart() {
        super.onStart();
        MonitorTanque.get(requireContext()).suscribir(this);
    }

    @Override
    public void onStop() {
        super.onStop();
        MonitorTanque.get(requireContext()).desuscribir(this);
    }

    @Override
    public void estado(JSONObject e) {
        if (!isAdded()) return;
        if (e.optBoolean("_via_bluetooth")) {
            txtConexion.setText("Conectado a " + MonitorTanque.get(requireContext()).bluetooth().nombreConectado()
                    + " por Bluetooth (no necesita Wi-Fi)");
        } else if (e.optBoolean("_via_servidor")) {
            txtConexion.setText(NubeDTU.etiqueta(e));
        } else {
            txtConexion.setText("Conectado a " + MonitorTanque.get(requireContext()).urlBase()
                    + (e.isNull("wifi_rssi") ? "" : " · señal " + e.optInt("wifi_rssi") + " dBm"));
        }
        String alerta = e.optString("alerta", "SIN_LECTURA");
        silenciado = e.optBoolean("silenciado", false);
        btnSilenciar.setText(silenciado ? R.string.reactivar : R.string.silenciar);

        int color;
        String texto;
        switch (alerta) {
            case "NIVEL_BAJO":
                color = ContextCompat.getColor(requireContext(), R.color.alerta_baja);
                texto = "Nivel bajo: riesgo de quedarse sin agua";
                break;
            case "NIVEL_ALTO":
                color = ContextCompat.getColor(requireContext(), R.color.alerta_alta);
                texto = "Nivel alto: riesgo de desbordamiento";
                break;
            case "NORMAL":
                color = ContextCompat.getColor(requireContext(), R.color.normal);
                texto = "Nivel normal";
                break;
            case "ERROR_SENSOR":
                color = ContextCompat.getColor(requireContext(), R.color.alerta_baja);
                texto = "El sensor no recibe eco";
                break;
            default:
                color = ContextCompat.getColor(requireContext(), R.color.led_apagado);
                texto = "Sin lectura";
        }
        if (silenciado && !"NORMAL".equals(alerta)) texto += " (alarma silenciada)";
        txtAlerta.setText(texto);
        txtAlerta.setTextColor(color);

        if (e.isNull("nivel_porcentaje")) {
            txtNivel.setText("-- %");
            vistaTanque.mostrar(-1, 0, color);
            return;
        }
        double nivel = e.optDouble("nivel_porcentaje");
        txtNivel.setText(String.format(Locale.US, "%.0f %%", nivel));
        vistaTanque.mostrar((float) nivel, e.optInt("leds_encendidos"), color);
        txtDetalle.setText(String.format(Locale.US, "Distancia al agua: %.1f cm · Calibración: vacío %d cm, lleno %d cm",
                e.optDouble("distancia_cm"), e.optInt("distancia_vacio_cm"), e.optInt("distancia_lleno_cm")));
    }

    @Override
    public void sinConexion(String motivo) {
        if (!isAdded()) return;
        txtConexion.setText("Sin conexión con " + MonitorTanque.get(requireContext()).urlBase()
                + ". Revisa la IP (ícono de engrane) y que estés en la misma red, o conéctate por Bluetooth.");
    }

    @Override
    public void bluetooth(BleDTU.Estado estado, String detalle) {
        if (!isAdded()) return;
        btnBle.setText(estado == BleDTU.Estado.DESCONECTADO ? R.string.ble_conectar_tanque : R.string.ble_desconectar);
        if (estado != BleDTU.Estado.CONECTADO && !detalle.isEmpty()) txtConexion.setText(detalle);
    }

    private void permisosBle(Map<String, Boolean> resultado) {
        if (!resultado.containsValue(false)) {
            MonitorTanque.get(requireContext()).bluetooth().conectar();
        } else if (isAdded()) {
            Toast.makeText(requireContext(), "Sin permiso de Bluetooth no se puede buscar el tanque",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void control(String accion) {
        if (MonitorTanque.get(requireContext()).controlPorBluetooth(accion)) {
            // El tanque confirma mandando su estado en seguida; mientras, se refleja el botón
            if ("silenciar".equals(accion) || "reactivar".equals(accion)) {
                silenciado = "silenciar".equals(accion);
                btnSilenciar.setText(silenciado ? R.string.reactivar : R.string.silenciar);
            }
            return;
        }
        JSONObject cuerpo = new JSONObject();
        try {
            cuerpo.put("accion", accion);
        } catch (JSONException ignorada) {
            return;
        }
        ApiCliente.post(MonitorTanque.get(requireContext()).urlBase() + "/api/control", cuerpo, new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject json) {
                if (!isAdded()) return;
                silenciado = json.optBoolean("silenciado", silenciado);
                btnSilenciar.setText(silenciado ? R.string.reactivar : R.string.silenciar);
            }

            @Override
            public void error(String mensaje) {
                if (isAdded()) Toast.makeText(requireContext(), "No se pudo: " + mensaje, Toast.LENGTH_SHORT).show();
            }
        });
    }
}
