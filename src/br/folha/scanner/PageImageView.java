package br.folha.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.function.IntConsumer;

final class PageImageView extends View {
    interface SelectText { void select(PointF start, PointF end); }

    private final RectF bounds = new RectF();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint highlightPaint = new Paint();
    private final Paint currentPaint = new Paint();
    private java.util.List<RectF> highlights = java.util.Collections.emptyList();
    private int highlightCurrent = -1;
    private final ScaleGestureDetector pinch;
    private final GestureDetector gestures;
    private final int position, count;
    private final IntConsumer navigate;
    private final SelectText select;
    private final boolean zoomEnabled;
    private final float swipeDistance;
    private Bitmap image;
    private float zoom = 1f, xOffset, yOffset;
    private float downX, downY, lastX, lastY;
    private boolean multiTouch, panned;
    private PointF selectionStart;

    PageImageView(Context context, int position, int count, IntConsumer navigate,
                  boolean zoomEnabled, SelectText select) {
        super(context);
        this.position = position;
        this.count = count;
        this.navigate = navigate;
        this.zoomEnabled = zoomEnabled;
        this.select = select;
        swipeDistance = Math.max(ViewConfiguration.get(context).getScaledTouchSlop() * 3f,
                42 * getResources().getDisplayMetrics().density);
        highlightPaint.setColor(0x66FFD54F);
        highlightPaint.setStyle(Paint.Style.FILL);
        currentPaint.setColor(0xFFFF8F00);
        currentPaint.setStyle(Paint.Style.STROKE);
        currentPaint.setStrokeWidth(3 * getResources().getDisplayMetrics().density);
        setFocusable(true);
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector gesture) {
                if (!zoomEnabled || image == null) return false;
                float next = Math.max(1f, Math.min(5f, zoom * gesture.getScaleFactor()));
                float ratio = next / zoom;
                float x = gesture.getFocusX() - getWidth() / 2f, y = gesture.getFocusY() - getHeight() / 2f;
                xOffset = x - (x - xOffset) * ratio;
                yOffset = y - (y - yOffset) * ratio;
                zoom = next;
                placeImage();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        pinch.setStylusScaleEnabled(false);
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public void onLongPress(MotionEvent event) {
                if (select != null && !multiTouch && image != null && bounds.contains(event.getX(), event.getY())) {
                    selectionStart = pagePoint(event.getX(), event.getY());
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                }
            }
        });
    }

    void setPageBitmap(Bitmap bitmap) {
        image = bitmap;
        zoom = 1f;
        xOffset = yOffset = 0f;
        highlights = java.util.Collections.emptyList();
        highlightCurrent = -1;
        placeImage();
    }

    /**
     * Destaca ocorrências da busca na página atual. Os retângulos são
     * normalizados (0..1, origem no canto superior esquerdo da página) e
     * acompanham o zoom e a rolagem, porque são desenhados sobre {@link #bounds}.
     * {@code current} é o índice da ocorrência ativa, desenhada com borda
     * laranja; -1 desenha todas iguais.
     */
    void setHighlights(java.util.List<RectF> rects, int current) {
        highlights = rects == null ? java.util.Collections.emptyList() : rects;
        highlightCurrent = current;
        invalidate();
    }

    void clearHighlights() { setHighlights(java.util.Collections.emptyList(), -1); }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { placeImage(); }

    @Override protected void onDraw(Canvas canvas) {
        if (image != null) canvas.drawBitmap(image, null, bounds, paint);
        for (int i = 0; i < highlights.size(); i++) {
            RectF rect = highlights.get(i);
            float left = bounds.left + rect.left * bounds.width();
            float top = bounds.top + rect.top * bounds.height();
            float right = bounds.left + rect.right * bounds.width();
            float bottom = bounds.top + rect.bottom * bounds.height();
            canvas.drawRect(left, top, right, bottom, highlightPaint);
            if (i == highlightCurrent) canvas.drawRect(left, top, right, bottom, currentPaint);
        }
    }

    private void placeImage() {
        if (image == null || getWidth() == 0 || getHeight() == 0) return;
        float fit = Math.min(getWidth() / (float) image.getWidth(), getHeight() / (float) image.getHeight());
        float width = image.getWidth() * fit * zoom, height = image.getHeight() * fit * zoom;
        float xLimit = Math.max(0, (width - getWidth()) / 2f), yLimit = Math.max(0, (height - getHeight()) / 2f);
        xOffset = Math.max(-xLimit, Math.min(xLimit, xOffset));
        yOffset = Math.max(-yLimit, Math.min(yLimit, yOffset));
        float left = (getWidth() - width) / 2f + xOffset, top = (getHeight() - height) / 2f + yOffset;
        bounds.set(left, top, left + width, top + height);
        invalidate();
    }

    private PointF pagePoint(float x, float y) {
        return new PointF(unit((x - bounds.left) / bounds.width()), unit((y - bounds.top) / bounds.height()));
    }

    private static float unit(float n) { return Math.max(0, Math.min(1, n)); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = lastX = event.getX();
            downY = lastY = event.getY();
            multiTouch = panned = false;
            selectionStart = null;
        }
        if (event.getPointerCount() > 1) {
            multiTouch = true;
            selectionStart = null;
        }
        if (zoomEnabled) pinch.onTouchEvent(event);
        gestures.onTouchEvent(event);
        if (action == MotionEvent.ACTION_MOVE && !multiTouch && zoom > 1.01f && selectionStart == null) {
            float x = event.getX(), y = event.getY();
            if (panned || Math.hypot(x - downX, y - downY) >= ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                xOffset += x - lastX;
                yOffset += y - lastY;
                panned = true;
                placeImage();
            }
            lastX = x;
            lastY = y;
        }
        if (action == MotionEvent.ACTION_UP && !multiTouch) {
            if (selectionStart != null) {
                PointF end = Math.hypot(event.getX() - downX, event.getY() - downY) < swipeDistance / 3
                        ? selectionStart : pagePoint(event.getX(), event.getY());
                select.select(selectionStart, end);
                selectionStart = null;
            } else if (zoom <= 1.01f && Math.abs(event.getX() - downX) > swipeDistance
                    && Math.abs(event.getX() - downX) > 1.35f * Math.abs(event.getY() - downY)) {
                step(event.getX() < downX ? 1 : -1);
            } else if (!panned && Math.hypot(event.getX() - downX, event.getY() - downY) < swipeDistance / 3) {
                performClick();
            }
        }
        return true;
    }

    private boolean step(int direction) {
        int next = position + direction;
        if (next < 0 || next >= count) return false;
        navigate.accept(next);
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setScrollable(count > 1);
        if (position > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if (position + 1 < count) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1);
        return super.performAccessibilityAction(action, arguments);
    }
}
