package esimez.iceimpulsa.PoyectoDTU;

import android.Manifest;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.SupportMapFragment;
import com.google.android.gms.maps.model.BitmapDescriptorFactory;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.maps.model.LatLngBounds;
import com.google.android.gms.maps.model.Marker;
import com.google.android.gms.maps.model.MarkerOptions;
import com.google.android.gms.maps.model.PolylineOptions;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Planificador de rutas para el carro de riego sobre Google Maps.
 * La ruta se arma tocando el mapa, se guarda/abre como archivo .json
 * y se envía al ESP32 del carro (POST /api/ruta), que la sigue con GPS y brújula.
 */
public class RutaFragment extends Fragment {

    private static final LatLng CDMX = new LatLng(19.4326, -99.1332);
    private static final int RIEGO_POR_DEFECTO_S = 5;
    private static final String ARCHIVO_ACTUAL = "ruta_actual.json";

    private GoogleMap mapa;
    private Ruta ruta = new Ruta();
    private TextView txtRuta;
    private Marker marcadorCarro;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String> crearArchivo =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), this::escribirArchivo);
    private final ActivityResultLauncher<String[]> abrirArchivo =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::leerArchivo);
    private final ActivityResultLauncher<String> permisoUbicacion =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), concedido -> activarMiUbicacion());

    private final Runnable posicionCarro = new Runnable() {
        @Override
        public void run() {
            pedirPosicionCarro();
            handler.postDelayed(this, 2000);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup contenedor, @Nullable Bundle estado) {
        View v = inflater.inflate(R.layout.fragment_ruta, contenedor, false);
        txtRuta = v.findViewById(R.id.txt_ruta);
        cargarRutaActual();

        v.findViewById(R.id.btn_deshacer).setOnClickListener(b -> { ruta.quitarUltimo(); redibujar(); });
        v.findViewById(R.id.btn_limpiar).setOnClickListener(b -> { ruta.limpiar(); redibujar(); });
        v.findViewById(R.id.btn_guardar_json).setOnClickListener(b -> {
            if (ruta.vacia()) aviso("La ruta no tiene puntos");
            else crearArchivo.launch(ruta.nombre.replace(':', '-') + ".json");
        });
        v.findViewById(R.id.btn_abrir_json).setOnClickListener(b ->
                abrirArchivo.launch(new String[]{"application/json", "text/plain", "application/octet-stream"}));
        v.findViewById(R.id.btn_enviar).setOnClickListener(b -> confirmarEnvio());
        v.findViewById(R.id.btn_iniciar).setOnClickListener(b -> orden("/api/ruta/iniciar", "Ruta iniciada"));
        v.findViewById(R.id.btn_detener).setOnClickListener(b -> orden("/api/ruta/detener", "Carro detenido"));

        if (!hayLlaveMaps()) {
            txtRuta.setText("Falta MAPS_API_KEY en local.properties: el mapa no se va a cargar.");
        }
        SupportMapFragment fragmentoMapa = (SupportMapFragment) getChildFragmentManager().findFragmentById(R.id.mapa);
        if (fragmentoMapa != null) fragmentoMapa.getMapAsync(this::alListo);
        return v;
    }

    private boolean hayLlaveMaps() {
        try {
            ApplicationInfo info = requireContext().getPackageManager().getApplicationInfo(
                    requireContext().getPackageName(), PackageManager.GET_META_DATA);
            String llave = info.metaData == null ? null : info.metaData.getString("com.google.android.geo.API_KEY");
            return llave != null && !llave.isEmpty();
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void alListo(GoogleMap m) {
        mapa = m;
        mapa.setMapType(GoogleMap.MAP_TYPE_HYBRID);     // satélite: se ven los surcos y caminos
        mapa.getUiSettings().setZoomControlsEnabled(true);
        mapa.setOnMapClickListener(p -> {
            ruta.agregar(p.latitude, p.longitude, RIEGO_POR_DEFECTO_S);
            redibujar();
        });
        mapa.setOnMarkerClickListener(marcador -> {
            Object etiqueta = marcador.getTag();
            if (etiqueta instanceof Integer) editarPunto((Integer) etiqueta);
            return true;
        });
        activarMiUbicacion();
        redibujar();
        encuadrar();
    }

    private void activarMiUbicacion() {
        if (mapa == null || !isAdded()) return;
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {
            try {
                mapa.setMyLocationEnabled(true);
            } catch (SecurityException ignorada) { }
        } else if (!pidioPermiso) {
            pidioPermiso = true;
            permisoUbicacion.launch(Manifest.permission.ACCESS_FINE_LOCATION);
        }
    }

    private boolean pidioPermiso;

    // ------------------------------------------------------------------
    private void redibujar() {
        guardarRutaActual();
        txtRuta.setText(ruta.vacia() ? getString(R.string.ruta_ayuda) :
                String.format(Locale.US, "%s · %d puntos · %.0f m · riego %s",
                        ruta.nombre, ruta.puntos().size(), ruta.longitudMetros(), ruta.riego.replace('_', ' ')));
        if (mapa == null) return;
        mapa.clear();
        marcadorCarro = null;
        PolylineOptions linea = new PolylineOptions().width(8f)
                .color(ContextCompat.getColor(requireContext(), R.color.agua_clara));
        for (int i = 0; i < ruta.puntos().size(); i++) {
            Ruta.Punto p = ruta.puntos().get(i);
            LatLng pos = new LatLng(p.lat, p.lon);
            linea.add(pos);
            Marker m = mapa.addMarker(new MarkerOptions().position(pos)
                    .title("Punto " + (i + 1))
                    .snippet("Riego: " + p.riegoSegundos + " s")
                    .icon(BitmapDescriptorFactory.defaultMarker(i == 0 ? BitmapDescriptorFactory.HUE_GREEN
                            : BitmapDescriptorFactory.HUE_AZURE)));
            if (m != null) m.setTag(i);
        }
        mapa.addPolyline(linea);
    }

    private void encuadrar() {
        if (mapa == null) return;
        if (ruta.vacia()) {
            mapa.moveCamera(CameraUpdateFactory.newLatLngZoom(CDMX, 11));
            return;
        }
        LatLngBounds.Builder caja = new LatLngBounds.Builder();
        for (Ruta.Punto p : ruta.puntos()) caja.include(new LatLng(p.lat, p.lon));
        View vista = getView();
        int ancho = vista != null ? vista.getWidth() : 0;
        if (ancho > 0) mapa.moveCamera(CameraUpdateFactory.newLatLngBounds(caja.build(), 120));
        else mapa.moveCamera(CameraUpdateFactory.newLatLngZoom(caja.build().getCenter(), 18));
    }

    private void editarPunto(int indice) {
        Ruta.Punto p = ruta.puntos().get(indice);
        EditText campo = new EditText(requireContext());
        campo.setInputType(InputType.TYPE_CLASS_NUMBER);
        campo.setText(String.valueOf(p.riegoSegundos));
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Punto " + (indice + 1) + ": segundos de riego")
                .setView(campo)
                .setPositiveButton(R.string.guardar, (d, w) -> {
                    try {
                        p.riegoSegundos = Math.max(0, Math.min(600, Integer.parseInt(campo.getText().toString())));
                    } catch (NumberFormatException ignorada) { }
                    redibujar();
                })
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }

    // ------------------------------------------------------------------
    private void confirmarEnvio() {
        if (ruta.vacia()) {
            aviso("Agrega al menos un punto");
            return;
        }
        String[] modos = {"Regar en cada punto", "Regar todo el recorrido", "Sin riego"};
        String[] valores = {Ruta.RIEGO_EN_PUNTOS, Ruta.RIEGO_CONTINUO, Ruta.RIEGO_APAGADO};
        int actual = 0;
        for (int i = 0; i < valores.length; i++) if (valores[i].equals(ruta.riego)) actual = i;
        final int[] elegido = {actual};
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(String.format(Locale.US, "Enviar %d puntos (%.0f m)", ruta.puntos().size(), ruta.longitudMetros()))
                .setSingleChoiceItems(modos, actual, (d, i) -> elegido[0] = i)
                .setPositiveButton(R.string.enviar, (d, w) -> {
                    ruta.riego = valores[elegido[0]];
                    redibujar();
                    enviar();
                })
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }

    private void enviar() {
        try {
            ApiCliente.post(urlCarro("/api/ruta"), ruta.aJson(), new ApiCliente.Respuesta() {
                @Override
                public void exito(JSONObject json) {
                    aviso("Ruta enviada al carro (" + json.optInt("puntos") + " puntos). Presiona Iniciar.");
                }

                @Override
                public void error(String mensaje) {
                    aviso("No se pudo enviar: " + mensaje);
                }
            });
        } catch (JSONException e) {
            aviso("Error al armar el JSON: " + e.getMessage());
        }
    }

    private void orden(String camino, String exito) {
        ApiCliente.post(urlCarro(camino), null, new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject json) { aviso(exito); }

            @Override
            public void error(String mensaje) { aviso("Carro: " + mensaje); }
        });
    }

    private void pedirPosicionCarro() {
        ApiCliente.get(urlCarro("/api/estado"), new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject e) {
                JSONObject gps = e.optJSONObject("gps");
                if (mapa == null || !isAdded() || gps == null || !gps.optBoolean("fix")) return;
                LatLng pos = new LatLng(gps.optDouble("lat"), gps.optDouble("lon"));
                String detalle = e.optString("mensaje");
                if (marcadorCarro == null) {
                    marcadorCarro = mapa.addMarker(new MarkerOptions().position(pos).title("Carro")
                            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_ORANGE)));
                } else {
                    marcadorCarro.setPosition(pos);
                }
                if (marcadorCarro != null) {
                    marcadorCarro.setSnippet(detalle);
                    if (!e.isNull("rumbo")) marcadorCarro.setRotation((float) e.optDouble("rumbo"));
                }
            }

            @Override
            public void error(String mensaje) { }
        });
    }

    private String urlCarro(String camino) {
        return Preferencias.urlBase(Preferencias.ipCarro(requireContext())) + camino;
    }

    // ------------------------------------------------------------------
    private void escribirArchivo(@Nullable Uri uri) {
        if (uri == null) return;
        try (OutputStream os = requireContext().getContentResolver().openOutputStream(uri)) {
            if (os == null) throw new IOException("sin acceso al archivo");
            os.write(ruta.aJson().toString(2).getBytes(StandardCharsets.UTF_8));
            aviso("Ruta guardada");
        } catch (IOException | JSONException e) {
            aviso("No se pudo guardar: " + e.getMessage());
        }
    }

    private void leerArchivo(@Nullable Uri uri) {
        if (uri == null) return;
        try (InputStream is = requireContext().getContentResolver().openInputStream(uri)) {
            ruta = Ruta.desdeJson(new JSONObject(leerTexto(is)));
            redibujar();
            encuadrar();
            aviso("Ruta cargada: " + ruta.puntos().size() + " puntos");
        } catch (IOException | JSONException e) {
            aviso("Archivo inválido: " + e.getMessage());
        }
    }

    private void guardarRutaActual() {
        if (!isAdded()) return;
        File archivo = new File(requireContext().getFilesDir(), ARCHIVO_ACTUAL);
        try (FileOutputStream os = new FileOutputStream(archivo)) {
            os.write(ruta.aJson().toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException ignorada) { }
    }

    private void cargarRutaActual() {
        File archivo = new File(requireContext().getFilesDir(), ARCHIVO_ACTUAL);
        if (!archivo.exists()) return;
        try (FileInputStream is = new FileInputStream(archivo)) {
            ruta = Ruta.desdeJson(new JSONObject(leerTexto(is)));
        } catch (IOException | JSONException ignorada) {
            ruta = new Ruta();
        }
    }

    private static String leerTexto(InputStream is) throws IOException {
        if (is == null) throw new IOException("sin acceso al archivo");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String linea;
            while ((linea = r.readLine()) != null) sb.append(linea).append('\n');
        }
        return sb.toString();
    }

    private void aviso(String texto) {
        if (isAdded()) Toast.makeText(requireContext(), texto, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onStart() {
        super.onStart();
        handler.post(posicionCarro);
    }

    @Override
    public void onStop() {
        super.onStop();
        handler.removeCallbacks(posicionCarro);
    }
}
