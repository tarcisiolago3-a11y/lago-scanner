package br.folha.scanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Botão de captura expressivo: anel translúcido e disco vermelho com resposta ao toque. */
final class ShutterView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density = getResources().getDisplayMetrics().density;
    private int accentColor = 0xffff897d;
    /** Fração 0..1 do tempo de estabilidade no modo automático; desenha o arco de progresso. */
    private float progress;

    void setProgress(float value) {
        float next = Math.max(0, Math.min(1, value));
        if (Math.abs(next - progress) > 0.01f) {
            progress = next;
            invalidate();
        }
    }

    ShutterView(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
    }

    void setAccentColor(int color) {
        accentColor = color;
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int size = Math.round(84 * density);
        setMeasuredDimension(size, size);
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        invalidate();
    }

    @Override public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float ring = Math.min(cx, cy) - 4 * density;
        if (isPressed() && isEnabled()) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((accentColor & 0x00ffffff) | 0x28000000);
            canvas.drawCircle(cx, cy, ring + 2 * density, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3.2f * density);
        paint.setColor(isEnabled() ? 0xebffffff : 0x44ffffff);
        canvas.drawCircle(cx, cy, ring, paint);
        if (progress > 0) {
            // Arco de progresso do disparo automático: começa no topo e avança
            // com o tempo de estabilidade; some quando a folha se move ou some.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4f * density);
            paint.setColor(accentColor);
            canvas.drawArc(cx - ring, cy - ring, cx + ring, cy + ring, -90, 360 * progress, false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(isEnabled() ? accentColor : 0x33ffffff);
        float disc = ring - 7.5f * density - (isPressed() ? 5 * density : 0);
        canvas.drawCircle(cx, cy, disc, paint);
    }
}
