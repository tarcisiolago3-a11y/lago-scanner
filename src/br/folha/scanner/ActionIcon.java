package br.folha.scanner;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class ActionIcon extends Drawable {
    enum Kind { CAMERA, PAGE, STACK, PHOTO, SHARE, JOIN, BACK, ROTATE, CROP, FLASH, CLOSE, CHECK, GEAR, TOOLS, AUTO, EDIT, TEXT, SAVE, MORE, RESOLUTION, OPEN, COMPARE, SEARCH, LOGO }
    private final Kind kind;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    ActionIcon(Kind kind, int color, int size) {
        this.kind = kind;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.65f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setBounds(0, 0, size, size);
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        switch (kind) {
            case CAMERA:
                line(canvas, 3, 7, 7, 7, 9, 4, 15, 4, 17, 7, 21, 7, 21, 20, 3, 20, 3, 7);
                canvas.drawCircle(12, 13, 3.5f, paint);
                break;
            case STACK:
                line(canvas, 7, 3, 20, 3, 20, 17);
                line(canvas, 4, 6, 17, 6, 17, 21, 4, 21, 4, 6);
                line(canvas, 7, 11, 14, 11);
                line(canvas, 7, 15, 13, 15);
                break;
            case PAGE:
                line(canvas, 5, 3, 14, 3, 19, 8, 19, 21, 5, 21, 5, 3);
                line(canvas, 14, 3, 14, 8, 19, 8);
                line(canvas, 8, 12, 16, 12);
                line(canvas, 8, 16, 14, 16);
                break;
            case PHOTO:
                canvas.drawRoundRect(3, 4, 21, 20, 2, 2, paint);
                canvas.drawCircle(8, 9, 1.5f, paint);
                line(canvas, 4, 17, 9, 12, 12, 15, 16, 10, 21, 16);
                break;
            case JOIN:
                line(canvas, 4, 4, 10, 4, 10, 9, 4, 9, 4, 4);
                line(canvas, 14, 4, 20, 4, 20, 9, 14, 9, 14, 4);
                line(canvas, 7, 10, 7, 12, 12, 15, 17, 12, 17, 10);
                line(canvas, 8, 16, 16, 16, 16, 21, 8, 21, 8, 16);
                break;
            case BACK:
                line(canvas, 20, 12, 5, 12);
                line(canvas, 11, 6, 5, 12, 11, 18);
                break;
            case ROTATE:
                canvas.drawArc(5, 6, 19, 20, -30, 300, false, paint);
                line(canvas, 18.5f, 4, 18.5f, 9.5f, 13, 9.5f);
                break;
            case CROP:
                line(canvas, 7, 3, 7, 17, 21, 17);
                line(canvas, 3, 7, 17, 7, 17, 21);
                break;
            case FLASH:
                line(canvas, 13, 3, 6, 13, 12, 13, 11, 21, 18, 10, 12, 10, 13, 3);
                break;
            case CLOSE:
                line(canvas, 6, 6, 18, 18);
                line(canvas, 18, 6, 6, 18);
                break;
            case CHECK:
                line(canvas, 5, 12.5f, 10, 17.5f, 19, 7);
                break;
            case GEAR:
                line(canvas, 4, 7, 20, 7);
                line(canvas, 4, 17, 20, 17);
                canvas.drawCircle(9, 7, 2.4f, paint);
                canvas.drawCircle(15, 17, 2.4f, paint);
                break;
            case TOOLS:
                canvas.drawRoundRect(4, 4, 10, 10, 1.5f, 1.5f, paint);
                canvas.drawRoundRect(14, 4, 20, 10, 1.5f, 1.5f, paint);
                canvas.drawRoundRect(4, 14, 10, 20, 1.5f, 1.5f, paint);
                canvas.drawRoundRect(14, 14, 20, 20, 1.5f, 1.5f, paint);
                break;
            case AUTO:
                line(canvas, 12, 3, 12, 9);
                line(canvas, 12, 15, 12, 21);
                line(canvas, 3, 12, 9, 12);
                line(canvas, 15, 12, 21, 12);
                canvas.drawCircle(12, 12, 1.2f, paint);
                break;
            case EDIT:
                line(canvas, 4, 16, 15.5f, 4.5f, 19.5f, 8.5f, 8, 20, 4, 20, 4, 16);
                line(canvas, 13.5f, 6.5f, 17.5f, 10.5f);
                break;
            case TEXT:
                line(canvas, 5, 5, 19, 5);
                line(canvas, 12, 5, 12, 19);
                line(canvas, 9, 19, 15, 19);
                break;
            case SAVE:
                line(canvas, 4, 15, 4, 20, 20, 20, 20, 15);
                line(canvas, 12, 4, 12, 15);
                line(canvas, 8, 11, 12, 15, 16, 11);
                break;
            case MORE:
                canvas.drawCircle(5, 12, 1, paint);
                canvas.drawCircle(12, 12, 1, paint);
                canvas.drawCircle(19, 12, 1, paint);
                break;
            case RESOLUTION:
                line(canvas, 9, 4, 4, 4, 4, 9);
                line(canvas, 15, 4, 20, 4, 20, 9);
                line(canvas, 9, 20, 4, 20, 4, 15);
                line(canvas, 15, 20, 20, 20, 20, 15);
                line(canvas, 9, 9, 15, 9, 15, 15, 9, 15, 9, 9);
                break;
            case OPEN:
                line(canvas, 3, 18, 3, 6, 9, 6, 11, 8, 20, 8, 20, 11);
                line(canvas, 3, 18, 6, 11, 22, 11, 19, 18, 3, 18);
                break;
            case COMPARE:
                canvas.drawRoundRect(3, 5, 21, 19, 2, 2, paint);
                line(canvas, 12, 5, 12, 19);
                line(canvas, 6, 14, 9, 10);
                line(canvas, 15, 12, 18, 12);
                break;
            case SEARCH:
                canvas.drawCircle(10.5f, 10.5f, 6.5f, paint);
                line(canvas, 15.5f, 15.5f, 20.5f, 20.5f);
                break;
            case LOGO:
                // Monograma da nova logo (1.38): folha com o canto superior
                // direito dobrado, um L grande em traco grosso dentro e a
                // linha de digitalizacao atravessando abaixo do L, como na
                // arte do icone. Proporcoes medidas na arte: L ocupa de 19%
                // a 70% da altura da folha e a linha fica a 76%.
                line(canvas, 6, 3, 14.5f, 3, 19, 7.5f, 19, 21, 6, 21, 6, 3);
                line(canvas, 14.5f, 3, 14.5f, 7.5f, 19, 7.5f);
                float wide = paint.getStrokeWidth();
                paint.setStrokeWidth(2.2f);
                line(canvas, 9.1f, 6.5f, 9.1f, 15.6f, 15.4f, 15.6f);
                paint.setStrokeWidth(1.4f);
                line(canvas, 4.5f, 16.7f, 20.5f, 16.7f);
                paint.setStrokeWidth(wide);
                break;
            case SHARE:
                line(canvas, 8, 11, 15, 7);
                line(canvas, 8, 13, 15, 17);
                canvas.drawCircle(5.5f, 12, 2.5f, paint);
                canvas.drawCircle(17.5f, 5.5f, 2.5f, paint);
                canvas.drawCircle(17.5f, 18.5f, 2.5f, paint);
                break;
        }
        canvas.restore();
    }

    private void line(Canvas canvas, float... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
