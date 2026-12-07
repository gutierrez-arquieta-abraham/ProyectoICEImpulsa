package esimez.iceimpulsa.PoyectoDTU;

import android.os.Bundle;
import android.view.View;
import android.widget.EditText;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class MainActivity extends AppCompatActivity {

    private static final String PESTANA = "pestana";
    private int pestanaActual = R.id.nav_tanque;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets barras = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(barras.left, barras.top, barras.right, barras.bottom);
            return insets;
        });

        MaterialToolbar barra = findViewById(R.id.barra);
        barra.inflateMenu(R.menu.barra);
        barra.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.accion_ajustes) {
                mostrarAjustes();
                return true;
            }
            return false;
        });

        BottomNavigationView navegacion = findViewById(R.id.navegacion);
        navegacion.setOnItemSelectedListener(item -> {
            mostrar(item.getItemId());
            return true;
        });
        if (savedInstanceState != null) {
            pestanaActual = savedInstanceState.getInt(PESTANA, R.id.nav_tanque);
        } else {
            mostrar(R.id.nav_tanque);
        }
    }

    private void mostrar(int id) {
        pestanaActual = id;
        String etiqueta = String.valueOf(id);
        if (getSupportFragmentManager().findFragmentByTag(etiqueta) != null
                && getSupportFragmentManager().findFragmentByTag(etiqueta).isVisible()) {
            return;
        }
        Fragment fragmento;
        if (id == R.id.nav_carro) fragmento = new CarroFragment();
        else if (id == R.id.nav_ruta) fragmento = new RutaFragment();
        else if (id == R.id.nav_historial) fragmento = new HistorialFragment();
        else fragmento = new TanqueFragment();
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.contenedor, fragmento, etiqueta)
                .commit();
    }

    @Override
    protected void onSaveInstanceState(Bundle estado) {
        super.onSaveInstanceState(estado);
        estado.putInt(PESTANA, pestanaActual);
    }

    @Override
    protected void onStart() {
        super.onStart();
        MonitorTanque.get(this).iniciar();
    }

    @Override
    protected void onStop() {
        super.onStop();
        MonitorTanque.get(this).detener();
    }

    private void mostrarAjustes() {
        View vista = getLayoutInflater().inflate(R.layout.dialogo_ajustes, null);
        EditText ipTanque = vista.findViewById(R.id.edit_ip_tanque);
        EditText ipCarro = vista.findViewById(R.id.edit_ip_carro);
        ipTanque.setText(Preferencias.ipTanque(this));
        ipCarro.setText(Preferencias.ipCarro(this));
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.ajustes)
                .setView(vista)
                .setPositiveButton(R.string.guardar, (d, w) ->
                        Preferencias.guardar(this, ipTanque.getText().toString(), ipCarro.getText().toString()))
                .setNegativeButton(R.string.cancelar, null)
                .show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Al cerrar la app se suelta la conexión Bluetooth con el carro (el firmware lo frena)
        if (isFinishing()) BleCarro.instancia(this).desconectar();
    }
}
