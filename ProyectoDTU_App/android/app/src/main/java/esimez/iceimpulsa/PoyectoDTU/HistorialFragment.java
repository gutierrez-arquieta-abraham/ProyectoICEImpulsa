package esimez.iceimpulsa.PoyectoDTU;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Historial del nivel del tanque guardado en el teléfono (una lectura cada 10 s). */
public class HistorialFragment extends Fragment {

    private static final long HORA = 3600_000L;

    private GraficaView grafica;
    private TextView txtResumen;
    private ListView lista;
    private long periodoMs = 24 * HORA;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup contenedor, @Nullable Bundle estado) {
        View v = inflater.inflate(R.layout.fragment_historial, contenedor, false);
        grafica = v.findViewById(R.id.grafica);
        txtResumen = v.findViewById(R.id.txt_resumen);
        lista = v.findViewById(R.id.lista);
        MaterialButtonToggleGroup grupo = v.findViewById(R.id.grupo_periodo);
        grupo.addOnButtonCheckedListener((g, id, marcado) -> {
            if (!marcado) return;
            if (id == R.id.btn_1h) periodoMs = HORA;
            else if (id == R.id.btn_7d) periodoMs = 7 * 24 * HORA;
            else periodoMs = 24 * HORA;
            cargar();
        });
        v.findViewById(R.id.btn_borrar).setOnClickListener(b -> new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.borrar_historial)
                .setMessage("Se borrarán todas las lecturas guardadas en este teléfono.")
                .setPositiveButton("Borrar", (d, w) -> {
                    BaseDatos.get(requireContext()).borrarTodo();
                    cargar();
                })
                .setNegativeButton(R.string.cancelar, null)
                .show());
        return v;
    }

    @Override
    public void onResume() {
        super.onResume();
        cargar();
    }

    private void cargar() {
        List<BaseDatos.Lectura> datos = BaseDatos.get(requireContext())
                .lecturas(System.currentTimeMillis() - periodoMs, 2000);
        grafica.mostrar(datos);

        if (datos.isEmpty()) {
            txtResumen.setText("Todavía no hay lecturas. Se guardan solas cada 10 s mientras la app está abierta y conectada al tanque.");
        } else {
            double min = 101, max = -1, suma = 0;
            int alertas = 0;
            for (BaseDatos.Lectura l : datos) {
                min = Math.min(min, l.nivel);
                max = Math.max(max, l.nivel);
                suma += l.nivel;
                if (!"NORMAL".equals(l.alerta)) alertas++;
            }
            txtResumen.setText(String.format(Locale.US,
                    "%d lecturas · mínimo %.0f %% · máximo %.0f %% · promedio %.0f %% · %d en alerta",
                    datos.size(), min, max, suma / datos.size(), alertas));
        }

        SimpleDateFormat formato = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US);
        List<String> filas = new ArrayList<>();
        for (BaseDatos.Lectura l : datos) {
            filas.add(String.format(Locale.US, "%s   %5.1f %%   %5.1f cm   %s",
                    formato.format(new Date(l.fecha)), l.nivel, l.distanciaCm, l.alerta));
        }
        Collections.reverse(filas);     // la más reciente arriba
        lista.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, filas));
    }
}
