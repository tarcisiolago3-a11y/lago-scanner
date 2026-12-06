package br.folha.scanner;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

final class PageInk extends View {
    final List<List<float[]>> strokes = new ArrayList<>();
    private final Bitmap page;
    /** Página ajustada à tela, sem zoom: referência do enquadramento. */
    private final RectF baseBounds = new RectF();
    /** Página como desenhada: baseBounds com zoom e panorâmica aplicados. */
    private final RectF bounds = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private List<float[]> current;
    /** Chamado ao concluir um traço ou desfazer (1.55, P9: salvar o rascunho). */
    private Runnable onStrokesChanged;

    void setOnStrokesChanged(Runnable onStrokesChanged) { this.onStrokesChanged = onStrokesChanged; }

    /** Repõe os traços de um rascunho salvo (1.55, P9). */
    void restoreStrokes(List<List<float[]>> strokes) {
        this.strokes.clear();
        this.strokes.addAll(strokes);
        current = null;
        invalidate();
    }

    private void strokesChanged() { if (onStrokesChanged != null) onStrokesChanged.run(); }

    private static final float MIN_ZOOM = 1f, MAX_ZOOM = 4f;
    private float zoom = 1f, panX, panY;
    private boolean pinching;
    private float pinchStartDistance, pinchStartZoom, pinchLastFocusX, pinchLastFocusY;

    PageInk(Context context, Bitmap page) {
        super(context);
        this.page = page;
        setBackgroundColor(0xffe0ebe2);
        setContentDescription("Desenhe sobre a página com o dedo. Use dois dedos para ampliar.");
    }

    @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        float scale = Math.min((float) w/page.getWidth(), (float) h/page.getHeight());
        float halfW = page.getWidth()*scale/2, halfH = page.getHeight()*scale/2;
        baseBounds.set(w/2f-halfW, h/2f-halfH, w/2f+halfW, h/2f+halfH);
        applyTransform();
    }

    /** Recalcula bounds a partir de baseBounds, zoom e panorâmica. */
    private void applyTransform() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || baseBounds.isEmpty()) { bounds.set(baseBounds); return; }
        clampPan();
        float drawW = baseBounds.width()*zoom, drawH = baseBounds.height()*zoom;
        bounds.set(w/2f-drawW/2+panX, h/2f-drawH/2+panY, w/2f+drawW/2+panX, h/2f+drawH/2+panY);
    }

    /** A panorâmica só move o necessário: a página ampliada não sai da tela. */
    private void clampPan() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) { panX = 0; panY = 0; return; }
        float maxX = Math.max(0, (baseBounds.width()*zoom-w)/2);
        float maxY = Math.max(0, (baseBounds.height()*zoom-h)/2);
        panX = Math.min(maxX, Math.max(-maxX, panX));
        panY = Math.min(maxY, Math.max(-maxY, panY));
    }

    /** Nível atual de zoom, de 1x a 4x. */
    float zoom() { return zoom; }

    void zoomIn() { setZoom(zoom*1.5f); }
    void zoomOut() { setZoom(zoom/1.5f); }
    void resetZoom() { setZoom(MIN_ZOOM); }

    private void setZoom(float value) {
        zoom = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, value));
        if (zoom <= MIN_ZOOM) { zoom = MIN_ZOOM; panX = 0; panY = 0; }
        applyTransform();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        paint.setColor(Color.WHITE);
        canvas.drawBitmap(page, null, bounds, paint);
        paint.setColor(0xff163785);
        paint.setStrokeWidth(Math.min(bounds.width(), bounds.height()) * .003f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (List<float[]> stroke : strokes) {
            float[] prev = stroke.get(0);
            for (float[] pt : stroke) {
                canvas.drawLine(x(prev), y(prev), x(pt), y(pt), paint);
                prev = pt;
            }
        }
    }
    private float x(float[] pt) { return bounds.left + pt[0]*bounds.width(); }
    private float y(float[] pt) { return bounds.top + pt[1]*bounds.height(); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        // Pinça (dois dedos): zoom + panorâmica. Um dedo sozinho desenha;
        // o segundo dedo entrando cancela o traço em curso para não misturar os gestos.
        if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2) {
            if (current != null) { strokes.remove(current); current = null; }
            pinching = true;
            pinchStartDistance = pointerDistance(e);
            pinchStartZoom = zoom;
            pinchLastFocusX = focusX(e);
            pinchLastFocusY = focusY(e);
            return true;
        }
        if (pinching) {
            if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() >= 2) {
                float distance = pointerDistance(e);
                if (pinchStartDistance > 0) zoom = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, pinchStartZoom*distance/pinchStartDistance));
                float focusX = focusX(e), focusY = focusY(e);
                panX += focusX-pinchLastFocusX;
                panY += focusY-pinchLastFocusY;
                pinchLastFocusX = focusX;
                pinchLastFocusY = focusY;
                applyTransform();
                invalidate();
            } else if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                pinching = false;
            }
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            if (!bounds.contains(e.getX(), e.getY())) return false;
            current = new ArrayList<>();
            strokes.add(current);
        }
        if (current == null) return false;
        if (action == MotionEvent.ACTION_CANCEL) {
            strokes.remove(current);
            current = null;
        } else if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            current.add(new float[] {clamp((e.getX()-bounds.left)/bounds.width()), clamp((e.getY()-bounds.top)/bounds.height())});
            if (action == MotionEvent.ACTION_UP) { current = null; strokesChanged(); }
        }
        invalidate();
        return true;
    }

    private static float pointerDistance(MotionEvent e) {
        float dx = e.getX(0)-e.getX(1), dy = e.getY(0)-e.getY(1);
        return (float) Math.sqrt(dx*dx+dy*dy);
    }

    private static float focusX(MotionEvent e) { return (e.getX(0)+e.getX(1))/2; }
    private static float focusY(MotionEvent e) { return (e.getY(0)+e.getY(1))/2; }

    void undo() {
        if (!strokes.isEmpty()) strokes.remove(strokes.size()-1);
        current = null;
        invalidate();
        strokesChanged();
    }
    private static float clamp(float value) { return Math.min(1, Math.max(0, value)); }
}
