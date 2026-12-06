package esimez.iceimpulsa.PoyectoDTU;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Control remoto del carro por Wi-Fi. Mientras se mantiene presionada una flecha
 * se repite la orden cada 300 ms; el carro se detiene solo si deja de recibirla
 * (hombre muerto de 1 s en el firmware), así que soltar el botón o perder la red lo frena.
 */
public class CarroFragment extends Fragment {

    private static final long REPETIR_MS = 300;
    private static final long ESTADO_MS = 1500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView txtEstado, txtVelocidad;
    private MaterialSwitch switchRiego;
    private int velocidad = 70;
    private String direccionActual;
    private boolean actualizandoSwitch;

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
            pedirEstado();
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
        Slider slider = v.findViewById(R.id.slider_velocidad);

        configurarFlecha(v.findViewById(R.id.btn_adelante), "adelante");
        configurarFlecha(v.findViewById(R.id.btn_atras), "atras");
        configurarFlecha(v.findViewById(R.id.btn_izquierda), "izquierda");
        configurarFlecha(v.findViewById(R.id.btn_derecha), "derecha");
        v.findViewById(R.id.btn_alto).setOnClickListener(b -> soltar());

        txtVelocidad.setText(String.format(Locale.US, "Velocidad: %d %%", velocidad));
        slider.addOnChangeListener((s, valor, delUsuario) -> {
            velocidad = (int) valor;
            txtVelocidad.setText(String.format(Locale.US, "Velocidad: %d %%", velocidad));
        });
        switchRiego.setOnCheckedChangeListener((b, encendido) -> {
            if (!actualizandoSwitch) riego(encendido);
        });
        return v;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void configurarFlecha(View boton, String direccion) {
        boton.setOnTouchListener((v, evento) -> {
            switch (evento.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    direccionActual = direccion;
                    handler.removeCallbacks(repetirOrden);
                    handler.post(repetirOrden);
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
            mover(direccion);
            handler.postDelayed(this::soltar, 500);
        });
    }

    private void soltar() {
        direccionActual = null;
        handler.removeCallbacks(repetirOrden);
        mover("alto");
    }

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
                if (!isAdded()) return;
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
                txtEstado.setText(sb.toString());
                actualizandoSwitch = true;
                switchRiego.setChecked(e.optBoolean("riego"));
                actualizandoSwitch = false;
            }

            @Override
            public void error(String mensaje) {
                if (isAdded()) txtEstado.setText("Sin conexión con el carro (" + url("") + ")");
            }
        });
    }

    private ApiCliente.Respuesta silencioso() {
        return new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject json) { }

            @Override
            public void error(String mensaje) { }
        };
    }

    @Override
    public void onStart() {
        super.onStart();
        handler.post(consultarEstado);
    }

    @Override
    public void onStop() {
        super.onStop();
        if (direccionActual != null) soltar();
        handler.removeCallbacksAndMessages(null);
    }
}
