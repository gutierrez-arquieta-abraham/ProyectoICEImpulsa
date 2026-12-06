package esimez.iceimpulsa.PoyectoDTU;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

/** Gráfica de línea simple del nivel (0–100 %) contra el tiempo. */
public class GraficaView extends View {

    private final Paint linea = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint relleno = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rejilla = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint texto = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path camino = new Path();
    private final Path area = new Path();
    private List<BaseDatos.Lectura> datos = new ArrayList<>();

    public GraficaView(Context c, AttributeSet a) {
        super(c, a);
        float d = getResources().getDisplayMetrics().density;
        linea.setStyle(Paint.Style.STROKE);
        linea.setStrokeWidth(2.5f * d);
        linea.setColor(ContextCompat.getColor(c, R.color.agua));
        relleno.setColor(ContextCompat.getColor(c, R.color.agua_clara));
        relleno.setAlpha(70);
        rejilla.setColor(0x33888888);
        rejilla.setStrokeWidth(d);
        texto.setColor(0xFF888888);
        texto.setTextSize(11 * d);
    }

    public void mostrar(List<BaseDatos.Lectura> lecturas) {
        datos = lecturas;
        setContentDescription(lecturas.isEmpty() ? "Sin lecturas" :
                "Gráfica con " + lecturas.size() + " lecturas del nivel");
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float izq = texto.measureText("100%") + 12, arriba = 12, der = getWidth() - 8, abajo = getHeight() - 12;
        for (int p = 0; p <= 100; p += 25) {
            float y = abajo - (abajo - arriba) * p / 100f;
            canvas.drawLine(izq, y, der, y, rejilla);
            canvas.drawText(p + "%", 2, y + texto.getTextSize() / 3, texto);
        }
        if (datos.size() < 2) {
            canvas.drawText("Se necesitan al menos 2 lecturas", izq + 10, (arriba + abajo) / 2, texto);
            return;
        }
        long t0 = datos.get(0).fecha, t1 = datos.get(datos.size() - 1).fecha;
        float rango = Math.max(1, t1 - t0);
        camino.reset();
        for (int i = 0; i < datos.size(); i++) {
            BaseDatos.Lectura l = datos.get(i);
            float x = izq + (der - izq) * (l.fecha - t0) / rango;
            float y = abajo - (abajo - arriba) * (float) Math.min(100, Math.max(0, l.nivel)) / 100f;
            if (i == 0) camino.moveTo(x, y); else camino.lineTo(x, y);
        }
        area.set(camino);
        area.lineTo(der, abajo);
        area.lineTo(izq, abajo);
        area.close();
        canvas.drawPath(area, relleno);
        canvas.drawPath(camino, linea);
    }
}
