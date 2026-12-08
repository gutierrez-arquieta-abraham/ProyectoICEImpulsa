package esimez.iceimpulsa.PoyectoDTU;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

/** Permisos que pide Android para buscar y conectar dispositivos Bluetooth LE. */
public final class PermisosBle {

    private PermisosBle() { }

    public static String[] necesarios() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    public static boolean concedidos(Context c) {
        for (String p : necesarios()) {
            if (ContextCompat.checkSelfPermission(c, p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }
}
