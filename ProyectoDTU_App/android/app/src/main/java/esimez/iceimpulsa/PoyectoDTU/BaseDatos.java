package esimez.iceimpulsa.PoyectoDTU;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Historial de lecturas del tanque guardado en SQLite dentro del teléfono. */
public class BaseDatos extends SQLiteOpenHelper {

    public static class Lectura {
        public final long fecha;          // milisegundos
        public final double distanciaCm;
        public final double nivel;
        public final String alerta;

        Lectura(long fecha, double distanciaCm, double nivel, String alerta) {
            this.fecha = fecha;
            this.distanciaCm = distanciaCm;
            this.nivel = nivel;
            this.alerta = alerta;
        }
    }

    private static BaseDatos instancia;

    public static synchronized BaseDatos get(Context c) {
        if (instancia == null) instancia = new BaseDatos(c.getApplicationContext());
        return instancia;
    }

    private BaseDatos(Context c) {
        super(c, "dtu.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE lecturas (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "fecha INTEGER NOT NULL, " +
                "distancia_cm REAL, " +
                "nivel REAL NOT NULL, " +
                "alerta TEXT)");
        db.execSQL("CREATE INDEX idx_lecturas_fecha ON lecturas(fecha)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int anterior, int nueva) {
        // Versión 1: sin migraciones todavía
    }

    public void guardar(double distanciaCm, double nivel, String alerta) {
        ContentValues v = new ContentValues();
        v.put("fecha", System.currentTimeMillis());
        v.put("distancia_cm", distanciaCm);
        v.put("nivel", nivel);
        v.put("alerta", alerta);
        getWritableDatabase().insert("lecturas", null, v);
    }

    /** Lecturas desde 'desdeMs' en orden cronológico (máximo 'limite'). */
    public List<Lectura> lecturas(long desdeMs, int limite) {
        List<Lectura> lista = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT fecha, distancia_cm, nivel, alerta FROM (" +
                        "SELECT * FROM lecturas WHERE fecha >= ? ORDER BY fecha DESC LIMIT ?) ORDER BY fecha ASC",
                new String[]{String.valueOf(desdeMs), String.valueOf(limite)})) {
            while (c.moveToNext()) {
                lista.add(new Lectura(c.getLong(0), c.getDouble(1), c.getDouble(2), c.getString(3)));
            }
        }
        return lista;
    }

    public void borrarTodo() {
        getWritableDatabase().delete("lecturas", null, null);
    }
}
