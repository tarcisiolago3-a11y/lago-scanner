package br.folha.scanner;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

final class CropView extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** Cor de destaque do recorte: o ACCENT do tema vigente, definido por MainActivity.applyPalette(). */
    static int accent = 0xffd72f38;
    private final Bitmap image;
    private final RectF bounds = new RectF();
    private final float[] detected;
    private final float[] corners = {0, 0, 1, 0, 1, 1, 0, 1};
    /** Deslocamento do meio de cada borda (1.45, corrigido na 1.46): um
     * (dx, dy) por lado no quadrado unitário da página, 0 = borda reta.
     * 1.47: a interface não cria mais dobra nova — o arraste do meio move a
     * borda inteira e zera a dobra do lado; as dobras salvas de edições
     * antigas continuam valendo (render, carga e edgeBendsV2 intactos). */
    private final float[] edgeBends = new float[8];
    private int dragging = -1;
    /** Lado cujo ponto do meio está sendo arrastado (0..3), ou -1. */
    private int draggingEdge = -1;
    /** Última projeção do quadrado unitário nos cantos (onDraw), para
     * converter o ponto sob o dedo de volta para coordenadas unitárias. */
    private final Matrix projectedMatrix = new Matrix();
    private boolean cropAdjusted;

    boolean cropAdjusted() { return cropAdjusted; }
    private float grabX, grabY;
    private final Paint loupe = new Paint(Paint.FILTER_BITMAP_FLAG);
    private int turns = 0;
    private int format;
    int format() { return format; }
    void setFormat(int value) { format = value; }

    private BookCurve curve = BookCurve.FLAT;

    BookCurve curve() { return curve; }
    void setCurve(BookCurve value) { curve = value; invalidate(); }
    private ScanFilters filter = ScanFilters.ORIGINAL;
    private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    CropView(Context context, Bitmap image, float[] detected) {
        super(context);
        this.image = image;
        this.detected = PageGeometry.validCrop(detected) ? detected.clone() : null;
        if (this.detected != null) System.arraycopy(this.detected, 0, corners, 0, 8);
        setContentDescription("Editor de recorte. Arraste os quatro cantos para ajustar o recorte, ou o ponto no meio de cada borda para mover a borda inteira.");
    }

    private int width() { return turns % 2 == 0 ? image.getWidth() : image.getHeight(); }
    private int height() { return turns % 2 == 0 ? image.getHeight() : image.getWidth(); }

    void rotate() {
        turns = (turns + 1) % 4;
        rotateCorners(corners);
        System.arraycopy(PageGeometry.rotateBends(edgeBends), 0, edgeBends, 0, 8);
        curve = curve.rotate();
        format = DocumentFormat.flippedCropFormat(format);
        invalidate();
    }

    private static void rotateCorners(float[] points) {
        float[] previous = points.clone();
        for (int i = 0; i < 4; i++) {
            int old = ((i + 3) % 4) * 2;
            points[i * 2] = 1 - previous[old + 1];
            points[i * 2 + 1] = previous[old];
        }
    }

    boolean autoCrop() {
        if (detected == null) return false;
        cropAdjusted = false;
        java.util.Arrays.fill(edgeBends, 0);
        System.arraycopy(detected, 0, corners, 0, 8);
        for (int i = 0; i < turns; i++) rotateCorners(corners);
        invalidate();
        return true;
    }

    void restore(BatchStore.Edit edit) {
        turns = edit.turns;
        curve = edit.curve;
        format = edit.format;
        if (edit.edgeBends != null) System.arraycopy(edit.edgeBends, 0, edgeBends, 0, 8);
        else java.util.Arrays.fill(edgeBends, 0);
        if (PageGeometry.validCrop(edit.corners)) {
            System.arraycopy(edit.corners, 0, corners, 0, 8);
        } else {
            autoCrop();
        }
        invalidate();
    }

    BatchStore.Edit snapshot() {
        return new BatchStore.Edit(corners, turns, filter, curve, format, edgeBends);
    }

    void reset() {
        cropAdjusted = true;
        curve = BookCurve.FLAT;
        format = 0;
        java.util.Arrays.fill(edgeBends, 0);
        System.arraycopy(new float[] {0, 0, 1, 0, 1, 1, 0, 1}, 0, corners, 0, 8);
        invalidate();
    }

    void filter(ScanFilters selection) {
        filter = selection;
    }

    /** Filtro atualmente selecionado no editor (1.55, F3: para reconstruir a tira com ele destacado). */
    ScanFilters currentFilter() {
        return filter;
    }

    private Matrix rotation() { return rotation(image, turns); }

    private static Matrix rotation(Bitmap image, int turns) {
        Matrix matrix = new Matrix();
        matrix.setRotate(turns * 90);
        RectF rotated = new RectF(0, 0, image.getWidth(), image.getHeight());
        matrix.mapRect(rotated);
        matrix.postTranslate(-rotated.left, -rotated.top);
        return matrix;
    }

    @Override protected void onDraw(Canvas canvas) {
        float pad = 18 * getResources().getDisplayMetrics().density;
        float scale = Math.min((getWidth() - 2 * pad) / width(), (getHeight() - 2 * pad) / height());
        if (scale <= 0) return;
        float left = (getWidth() - width() * scale) / 2;
        float top = (getHeight() - height() * scale) / 2;
        bounds.set(left, top, left + width() * scale, top + height() * scale);
        Matrix matrix = rotation();
        matrix.postScale(scale, scale);
        matrix.postTranslate(left, top);
        Matrix base = new Matrix(matrix);
        canvas.drawBitmap(image, matrix, imagePaint);
        Path outline = new Path();
        Matrix projected = new Matrix();
        float[] unit = {0,0,1,0,1,1,0,1};
        projected.setPolyToPoly(unit, 0, corners, 0, 4);
        projectedMatrix.set(projected);
        for (int side = 0; side < 4; side++) {
            for (int step = 0; step < 16; step++) {
                float t = step / 16f;
                // O contorno é a borda dobrada no quadrado UNITÁRIO
                // (PageGeometry.bentEdgePoint), com a curvatura de livro
                // somada por cima (curve.bend, também no unitário) e UMA só
                // projeção para os cantos: o mesmo cálculo do render em
                // renderPage. Na 1.45 o ponto já vinha no espaço dos cantos
                // e ainda era projetado — projeção dupla que vergava o
                // contorno para dentro num quadrilátero inclinado.
                float[] point = PageGeometry.bentEdgePoint(edgeBends, side, t);
                curve.bend(point);
                projected.mapPoints(point);
                float x = bounds.left + point[0]*bounds.width(), y = bounds.top + point[1]*bounds.height();
                if (side == 0 && step == 0) outline.moveTo(x, y);
                else outline.lineTo(x, y);
            }
        }
        outline.close();
        Path mask = new Path();
        mask.setFillType(Path.FillType.EVEN_ODD);
        mask.addRect(bounds, Path.Direction.CW);
        mask.addPath(outline);
        ink.setStyle(Paint.Style.FILL);
        ink.setColor(0x8809111c);
        canvas.drawPath(mask, ink);
        ink.setColor(accent);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(2 * pad / 18);
        canvas.drawPath(outline, ink);
        ink.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 8; i += 2) {
            canvas.drawCircle(bounds.left + corners[i] * bounds.width(),
                    bounds.top + corners[i + 1] * bounds.height(), pad * .44f, ink);
        }
        // Pontos do meio de cada borda (quadrados, para distinguir das
        // bolinhas dos cantos), sobre a borda já dobrada e curvada.
        for (int side = 0; side < 4; side++) {
            float[] screen = midpointScreen(side);
            float half = pad * .44f;
            canvas.drawRect(screen[0] - half, screen[1] - half, screen[0] + half, screen[1] + half, ink);
        }
        if (dragging >= 0 || draggingEdge >= 0) drawLoupe(canvas, base);
    }

    /** Posição na tela do ponto do meio da borda, já com dobra e curvatura:
     * o mesmo pipeline do contorno (unitário → bend → UMA projeção). */
    private float[] midpointScreen(int side) {
        float[] point = PageGeometry.edgeMidpoint(edgeBends, side);
        curve.bend(point);
        projectedMatrix.mapPoints(point);
        return new float[] {bounds.left + point[0] * bounds.width(), bounds.top + point[1] * bounds.height()};
    }

    /** Lupa acima do dedo, com o ponto arrastado no centro, para posicionar com precisão. */
    private void drawLoupe(Canvas canvas, Matrix base) {
        float density = getResources().getDisplayMetrics().density;
        float radius = 56 * density, zoom = 3.4f, margin = 6 * density;
        float cx, cy;
        if (dragging >= 0) {
            cx = bounds.left + corners[dragging] * bounds.width();
            cy = bounds.top + corners[dragging + 1] * bounds.height();
        } else {
            float[] screen = midpointScreen(draggingEdge);
            cx = screen[0];
            cy = screen[1];
        }
        float lx = Math.max(radius + margin, Math.min(getWidth() - radius - margin, cx));
        float ly = cy - radius - 58 * density;
        if (ly < radius + margin) ly = cy + radius + 58 * density;
        ly = Math.max(radius + margin, Math.min(getHeight() - radius - margin, ly));
        Path circle = new Path();
        circle.addCircle(lx, ly, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(circle);
        canvas.drawColor(0xff141518);
        Matrix zoomed = new Matrix(base);
        zoomed.postScale(zoom, zoom, cx, cy);
        zoomed.postTranslate(lx - cx, ly - cy);
        canvas.drawBitmap(image, zoomed, loupe);
        canvas.restore();
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(2.5f * density);
        ink.setColor(Color.WHITE);
        canvas.drawCircle(lx, ly, radius, ink);
        ink.setStrokeWidth(1.5f * density);
        ink.setColor(accent);
        float arm = 11 * density;
        canvas.drawLine(lx - arm, ly, lx + arm, ly, ink);
        canvas.drawLine(lx, ly - arm, lx, ly + arm, ink);
        ink.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (bounds.isEmpty()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float radius = 38 * getResources().getDisplayMetrics().density;
                double nearest = radius;
                for (int i = 0; i < 8; i += 2) {
                    double distance = Math.hypot(event.getX() - (bounds.left + corners[i] * bounds.width()),
                            event.getY() - (bounds.top + corners[i + 1] * bounds.height()));
                    if (distance < nearest) {
                        nearest = distance;
                        dragging = i;
                    }
                }
                if (dragging >= 0) {
                    // Mantém a distância entre o dedo e o canto: o canto não salta para baixo do dedo.
                    grabX = bounds.left + corners[dragging] * bounds.width() - event.getX();
                    grabY = bounds.top + corners[dragging + 1] * bounds.height() - event.getY();
                    invalidate();
                } else {
                    // Pontos do meio das bordas: mesmo raio de captura e
                    // mesma lupa dos cantos; o canto mais próximo ganha
                    // quando os dois estão dentro do raio.
                    for (int side = 0; side < 4; side++) {
                        float[] screen = midpointScreen(side);
                        double distance = Math.hypot(event.getX() - screen[0], event.getY() - screen[1]);
                        if (distance < nearest) {
                            nearest = distance;
                            draggingEdge = side;
                        }
                    }
                    if (draggingEdge >= 0) {
                        // 1.47: o ponto do meio move a borda inteira, reta —
                        // não dobra. A dobra deste lado (de edição antiga) é
                        // zerada ao começar o arraste; as dos outros lados
                        // ficam. O grab é medido no meio já reto, para a
                        // borda não saltar quando a dobra some.
                        if (PageGeometry.clearEdgeBend(edgeBends, draggingEdge)) {
                            cropAdjusted = true;
                        }
                        float[] screen = midpointScreen(draggingEdge);
                        grabX = screen[0] - event.getX();
                        grabY = screen[1] - event.getY();
                        invalidate();
                    }
                }
                return dragging >= 0 || draggingEdge >= 0;
            case MotionEvent.ACTION_MOVE:
                if (dragging >= 0) {
                    float[] next = corners.clone();
                    next[dragging] = clamp((event.getX() + grabX - bounds.left) / bounds.width());
                    next[dragging + 1] = clamp((event.getY() + grabY - bounds.top) / bounds.height());
                    if (PageGeometry.validCrop(next)) {
                        if (next[dragging] != corners[dragging] || next[dragging + 1] != corners[dragging + 1]) {
                            cropAdjusted = true;
                        }
                        System.arraycopy(next, 0, corners, 0, 8);
                        invalidate();
                    }
                    return true;
                }
                if (draggingEdge >= 0) {
                    // 1.47: mover a borda inteira, reta, sem abaular. O dedo
                    // é convertido para o quadrado unitário (o mesmo caminho
                    // do desenho, desfeito: tela → projeção → curvatura) e o
                    // deslocamento é medido a partir do meio reto da borda;
                    // projetado de volta para o espaço dos cantos, ele
                    // soma-se aos dois cantos vizinhos. A borda oposta e os
                    // outros dois cantos não se movem; a dobra do lado já foi
                    // zerada no DOWN. Movimento inválido é recusado (o ponto
                    // não se move), como no arraste dos cantos.
                    float[] point = {(event.getX() + grabX - bounds.left) / bounds.width(),
                            (event.getY() + grabY - bounds.top) / bounds.height()};
                    Matrix inverse = new Matrix();
                    if (!projectedMatrix.invert(inverse)) return true;
                    inverse.mapPoints(point);
                    curve.unbend(point);
                    int side = draggingEdge;
                    float[] target = point.clone();
                    float[] mid = PageGeometry.straightUnitMidpoint(side);
                    projectedMatrix.mapPoints(target);
                    projectedMatrix.mapPoints(mid);
                    float[] next = PageGeometry.moveEdge(corners, side,
                            target[0] - mid[0], target[1] - mid[1]);
                    if (next != null && !java.util.Arrays.equals(next, corners)) {
                        cropAdjusted = true;
                        System.arraycopy(next, 0, corners, 0, 8);
                        invalidate();
                    }
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = -1;
                draggingEdge = -1;
                invalidate();
                performClick();
                return true;
            default:
                return true;
        }
    }

    @Override public boolean performClick() { return super.performClick(); }

    private static float clamp(float value) { return Math.max(0, Math.min(1, value)); }

    Bitmap render() {
        return renderEdit(image, snapshot(), Settings.exportLimitPixels());
    }

    /**
     * Como {@link #render()}, com os ajustes do painel (1.53): o filtro
     * do recorte atual mais Brilho/Contraste/Detalhe. Usado pelo OCR do
     * editor, para reconhecer o texto da mesma imagem que o PDF vai
     * conter. Com 50/50/50 é o {@link #render()} da 1.52.
     *
     * O {@link #render()} sem argumentos (neutro) não tem chamadores na
     * 1.54 — é o caminho da 1.52, mantido: quem precisa dos ajustes da
     * sessão usa esta sobrecarga com os valores da prévia.
     */
    Bitmap render(int brightness, int contrast, int detail) {
        return renderEdit(image, snapshot(), Settings.exportLimitPixels(), brightness, contrast, detail);
    }

    static Bitmap renderEdit(Bitmap image, BatchStore.Edit edit, int limit) {
        return renderEdit(image, edit, limit, 50, 50, 50);
    }

    /**
     * Como {@link #renderEdit(Bitmap, BatchStore.Edit, int)}, com os
     * ajustes do painel (1.53): o filtro processa primeiro (matriz de cor
     * no desenho + adaptativo) e a etapa de ajuste roda uma só vez sobre
     * o resultado, com os valores da página — um único processamento por
     * renderização, sem aplicar o filtro duas vezes. Com 50/50/50 o
     * resultado é o da 1.52.
     */
    static Bitmap renderEdit(Bitmap image, BatchStore.Edit edit, int limit,
                             int brightness, int contrast, int detail) {
        boolean sideways = edit.turns % 2 != 0;
        int width = sideways ? image.getHeight() : image.getWidth();
        int height = sideways ? image.getWidth() : image.getHeight();
        return renderPage(image, edit.corners, width, height, rotation(image, edit.turns), edit.filter, edit.curve, edit.edgeBends, edit.format, limit, brightness, contrast, detail);
    }

    static BatchStore.Edit automaticEdit(float[] detected, ScanFilters filter) {
        return automaticEdit(detected, filter, 0);
    }

    /**
     * Recorte automático com o modelo de formato pedido (código de recorte
     * de {@link DocumentFormat}; 0 = Automático, proporção medida).
     * O formato só fixa a proporção do recorte em
     * {@link PageGeometry#aspect}; os cantos continuam os detectados.
     */
    static BatchStore.Edit automaticEdit(float[] detected, ScanFilters filter, int format) {
        float[] page = PageGeometry.validCrop(detected) ? detected
                : new float[] {0, 0, 1, 0, 1, 1, 0, 1};
        return new BatchStore.Edit(page, 0, filter, BookCurve.FLAT, format);
    }

    private static Bitmap renderPage(Bitmap image, float[] corners, int width, int height,
                                     Matrix transform, ScanFilters filter, BookCurve curve, float[] edgeBends, int format, int limit,
                                     int brightness, int contrast, int detail) {
        float[] source = corners.clone();
        for (int i = 0; i < 8; i += 2) {
            source[i] *= width;
            source[i + 1] *= height;
        }
        int[] size = PageGeometry.outputSize(source, width, height, format, limit);
        int w = size[0], h = size[1];
        Matrix warp = new Matrix();
        if (!warp.setPolyToPoly(source, 0, new float[] {0, 0, w, 0, w, h, 0, h}, 0, 4)) {
            throw new IllegalStateException("Recorte inválido");
        }
        Bitmap output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setColorFilter(filter.colorFilter());
        boolean bent = PageGeometry.hasEdgeBends(edgeBends);
        if (bent) {
            // Borda dobrada: o endireitamento não cabe num único
            // setPolyToPoly — a página é amostrada numa grade de 16×16
            // células, cada uma mapeada pela sua própria perspectiva. O
            // canto de cada célula passa pelo mesmo cálculo do editor:
            // dobra do meio da borda (PageGeometry.deformPoint) e depois
            // curvatura de livro (curve.bend), no quadrado unitário, antes
            // da projeção para a foto. Nas bordas, a grade reproduz
            // exatamente o contorno desenhado em onDraw.
            Matrix flatToSource = new Matrix();
            flatToSource.setPolyToPoly(new float[] {0,0,1,0,1,1,0,1}, 0, source, 0, 4);
            int cells = 16;
            for (int row = 0; row < cells; row++) {
                for (int col = 0; col < cells; col++) {
                    float u0 = col / (float) cells, u1 = (col + 1) / (float) cells;
                    float v0 = row / (float) cells, v1 = (row + 1) / (float) cells;
                    float[] src = {u0, v0, u1, v0, u1, v1, u0, v1};
                    for (int j = 0; j < 8; j += 2) {
                        float[] point = {src[j], src[j + 1]};
                        PageGeometry.deformPoint(edgeBends, point);
                        curve.bend(point);
                        src[j] = point[0];
                        src[j + 1] = point[1];
                    }
                    flatToSource.mapPoints(src);
                    float[] dst = {u0 * w, v0 * h, u1 * w, v0 * h, u1 * w, v1 * h, u0 * w, v1 * h};
                    Matrix segment = new Matrix();
                    if (!segment.setPolyToPoly(src, 0, dst, 0, 4)) throw new IllegalStateException("Dobra inválida");
                    Matrix draw = new Matrix(transform);
                    draw.postConcat(segment);
                    canvas.save();
                    canvas.clipRect(u0 * w, v0 * h, u1 * w, v1 * h);
                    canvas.drawBitmap(image, draw, paint);
                    canvas.restore();
                }
            }
        } else if (curve.curved()) {
            Matrix flatToSource = new Matrix();
            flatToSource.setPolyToPoly(new float[] {0,0,1,0,1,1,0,1}, 0, source, 0, 4);
            int span = curve.vertical ? h : w;
            int strips = Math.min(span, 40);
            for (int i = 0; i < strips; i++) {
                int first = (int)((long)i*span/strips), last = (int)((long)(i+1)*span/strips);
                float a = first/(float)span, b = last/(float)span;
                float[] src = curve.vertical ? new float[] {0,a,1,a,1,b,0,b} : new float[] {a,0,b,0,b,1,a,1};
                float[] dst = src.clone();
                for (int j = 0; j < 8; j += 2) { dst[j] *= w; dst[j+1] *= h; }
                curve.bend(src);
                flatToSource.mapPoints(src);
                Matrix segment = new Matrix();
                if (!segment.setPolyToPoly(src, 0, dst, 0, 4)) throw new IllegalStateException("Curvatura inválida");
                Matrix draw = new Matrix(transform);
                draw.postConcat(segment);
                canvas.save();
                canvas.clipRect(curve.vertical ? 0 : first, curve.vertical ? first : 0,
                        curve.vertical ? w : last, curve.vertical ? last : h);
                canvas.drawBitmap(image, draw, paint);
                canvas.restore();
            }
        } else {
            transform.postConcat(warp);
            canvas.drawBitmap(image, transform, paint);
        }
        // Filtro + etapa de ajuste (1.53): a matriz de cor já foi aplicada
        // no desenho acima (paint) e o adaptativo roda aqui; os ajustes
        // rodam uma só vez, depois do filtro, sobre os pixels já
        // filtrados. Com 50/50/50 é o caminho da 1.52.
        filter.applyAdaptive(output, brightness, contrast, detail);
        return output;
    }
}
