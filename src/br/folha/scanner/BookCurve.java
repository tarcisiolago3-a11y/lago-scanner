package br.folha.scanner;

/** Positions sampled along bowed edges, in coordinates of the perspective-corrected page. */
final class BookCurve {
    final boolean vertical;
    final float start, end;
    static final BookCurve FLAT = new BookCurve(false, 0, 0);

    BookCurve(boolean vertical, float start, float end) {
        this.vertical = vertical;
        this.start = bounded(start);
        this.end = bounded(end);
    }
    private static float bounded(float value) { return Math.max(-.22f, Math.min(.22f, value)); }
    boolean curved() { return start != 0 || end != 0; }

    BookCurve rotate() {
        return vertical ? new BookCurve(false, start, end) : new BookCurve(true, -end, -start);
    }

    void bend(float[] points) {
        for (int i = 0; i < points.length; i += 2) {
            int across = vertical ? i + 1 : i;
            int down = vertical ? i : i + 1;
            float t = points[across], v = points[down];
            points[down] += 4 * t * (1-t) * (start + (end-start)*v);
        }
    }

    /**
     * Inverso exato de {@link #bend}: a curvatura desloca só a coordenada
     * "down", linearmente nela (down' = down*(1+f*(end-start)) + f*start,
     * com f = 4*t*(1-t) ≤ 1; o denominador nunca zera porque
     * |end-start| ≤ 0.44). Usado pelo arraste do ponto do meio da borda,
     * para desfazer a curvatura do ponto sob o dedo antes de guardar a dobra.
     */
    void unbend(float[] points) {
        for (int i = 0; i < points.length; i += 2) {
            int across = vertical ? i + 1 : i;
            int down = vertical ? i : i + 1;
            float f = 4 * points[across] * (1 - points[across]);
            points[down] = (points[down] - f * start) / (1 + f * (end - start));
        }
    }
}
