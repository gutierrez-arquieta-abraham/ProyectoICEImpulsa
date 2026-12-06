package esimez.iceimpulsa.PoyectoDTU;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

/** Dibuja el tanque con el agua y, a un lado, la barra de 9 LEDs del prototipo. */
public class TanqueView extends View {

    private final Paint contorno = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint agua = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fondo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint led = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float nivel = -1;   // -1 = sin lectura
    private int leds = 0;
    private int colorLed;

    public TanqueView(Context c, AttributeSet a) {
        super(c, a);
        contorno.setStyle(Paint.Style.STROKE);
        contorno.setStrokeWidth(dp(3));
        contorno.setColor(ContextCompat.getColor(c, R.color.azul_noche));
        agua.setColor(ContextCompat.getColor(c, R.color.agua));
        fondo.setColor(ContextCompat.getColor(c, R.color.fondo_tanque));
        colorLed = ContextCompat.getColor(c, R.color.led_encendido);
        setContentDescription("Nivel del tanque");
    }

    public void mostrar(float nivelPorcentaje, int ledsEncendidos, int color) {
        nivel = nivelPorcentaje;
        leds = ledsEncendidos;
        colorLed = color;
        setContentDescription(nivel < 0 ? "Sin lectura" : "Nivel del tanque " + Math.round(nivel) + " por ciento");
        invalidate();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float margen = dp(8);
        float anchoLeds = dp(36);
        float radio = dp(18);

        // Tanque
        rect.set(margen, margen, w - anchoLeds - margen * 3, h - margen);
        canvas.drawRoundRect(rect, radio, radio, fondo);
        if (nivel > 0) {
            float alto = (rect.height() - dp(4)) * Math.min(nivel, 100) / 100f;
            canvas.save();
            canvas.clipRect(rect.left, rect.bottom - alto, rect.right, rect.bottom);
            canvas.drawRoundRect(rect, radio, radio, agua);
            canvas.restore();
        }
        canvas.drawRoundRect(rect, radio, radio, contorno);

        // Barra de 9 LEDs (el de abajo es el 1)
        float x = w - anchoLeds / 2 - margen;
        float espacio = (h - margen * 2) / 9f;
        float r = Math.min(anchoLeds / 2.6f, espacio / 2.6f);
        for (int i = 0; i < 9; i++) {
            float y = h - margen - espacio * i - espacio / 2;
            led.setColor(i < leds ? colorLed : ContextCompat.getColor(getContext(), R.color.led_apagado));
            canvas.drawCircle(x, y, r, led);
        }
    }
}
