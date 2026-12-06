package br.folha.scanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.widget.Button;

/** Botão com ícone à esquerda; o conjunto ícone + texto fica centralizado. */
final class IconButton extends Button {
    IconButton(Context context) {
        super(context);
        setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    }

    void setIcon(Drawable icon, int padding) {
        setCompoundDrawables(icon, null, null, null);
        setCompoundDrawablePadding(padding);
    }

    @Override protected void onDraw(Canvas canvas) {
        Drawable icon = getCompoundDrawables()[0];
        if (icon == null || getLayout() == null) {
            super.onDraw(canvas);
            return;
        }
        float group = icon.getBounds().width() + getCompoundDrawablePadding() + getLayout().getLineWidth(0);
        float room = getWidth() - getPaddingLeft() - getPaddingRight();
        canvas.save();
        canvas.translate(Math.max(0, (room - group) / 2f), 0);
        super.onDraw(canvas);
        canvas.restore();
    }
}
