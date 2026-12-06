package br.folha.scanner;

/**
 * Prior do quadro anterior ao vivo (1.49, P7). Lógica pura, sem nada de
 * Android, para poder ser testada em JVM ({@code LiveTrackerTest}).
 *
 * <p>Antes de refazer a busca completa por flood fill
 * ({@code DocumentEdges.detect}), tenta verificar/refinar as 4 arestas perto
 * da posição anterior com {@link CornerRefiner#refine} sobre o sinal luma
 * ao vivo. O refinamento só é aceito quando:
 * <ul>
 *   <li>o quadrilátero refinado é válido ({@code PageGeometry.validCrop});</li>
 *   <li>nenhum canto andou mais que {@link #MAX_TRACK_MOVE} (0,03) — deriva
 *       de quadro a quadro, não um salto para outro contorno;</li>
 *   <li>as arestas passam em {@code DocumentEdges.supportedCrop} na posição
 *       refinada — ou seja, há contraste real de borda ali, e não um
 *       refinamento que caiu de volta no contorno grosso porque a folha
 *       sumiu ou foi trocada por um distrator.</li>
 * </ul>
 * Se qualquer condição falhar, devolve null e o chamador faz a busca
 * completa como antes; o {@code pending}/descarte do filtro temporal
 * continua sendo a rota de fuga contra travamento num contorno errado.
 * Um quadrilátero distrator em outro lugar do quadro nunca é aceito aqui,
 * porque o refinamento só procura perto da posição anterior.
 */
final class LiveTracker {
    /** Movimento máximo aceito por canto entre o quadro anterior e o refinado. */
    static final float MAX_TRACK_MOVE = 0.03f;

    private LiveTracker() {}

    /**
     * @param pixels amostra ao vivo em cinza ARGB (a mesma de
     *               {@code DocumentEdges.detect}); o luma é o próprio byte
     *               de cinza ({@code edgeSignal} com {@code chromatic=false}
     *               devolve o cinza).
     * @param previous cantos do quadro anterior, normalizados; null sem contorno.
     * @return cantos refinados perto do anterior, ou null para buscar do zero.
     */
    static float[] track(int[] pixels, int width, int height, float[] previous) {
        if (pixels == null || previous == null || width < 64 || height < 64
                || pixels.length < width * height || !PageGeometry.validCrop(previous)) return null;
        int[] luma = new int[width * height];
        for (int i = 0; i < luma.length; i++) luma[i] = pixels[i] & 255;
        float[] refined = CornerRefiner.refine(luma, width, height, previous);
        if (refined == null || !PageGeometry.validCrop(refined)) return null;
        for (int i = 0; i < 8; i++) {
            if (Math.abs(refined[i] - previous[i]) > MAX_TRACK_MOVE) return null;
        }
        DocumentEdges.PhotoContour contour = new DocumentEdges.PhotoContour(refined, false);
        if (!DocumentEdges.supportedCrop(pixels, width, height, contour)) return null;
        // 1.55 (D6): a borda pode ser de estampa — o contraste na posição antiga não
        // prova que a folha ainda está lá. O interior precisa ser papel: mais claro
        // que o entorno imediato. Sem isso, o tracker mantinha o quadrilátero antigo
        // indefinidamente depois que a folha saía do quadro.
        if (!interiorBrighterThanSurroundings(luma, width, height, refined)) return null;
        return refined;
    }

    /** Margem mínima (níveis) do interior sobre o entorno para o interior valer como papel. */
    static final int INTERIOR_MARGIN = 15;

    /**
     * Interior mais claro que o entorno imediato (1.55, D6): mediana do interior
     * (encolhido 15% para o centroide) contra a mediana do anel logo fora da
     * borda. Papel sobre mesa é bem mais claro que o entorno; tecido estampado
     * tem interior e entorno parecidos — é o fantasma. Sem amostras suficientes
     * (quadro na borda da imagem), não bloqueia: a busca completa decide.
     */
    private static boolean interiorBrighterThanSurroundings(int[] luma, int width, int height,
                                                            float[] corners) {
        int inside = medianInside(luma, width, height, corners);
        int outside = medianOutside(luma, width, height, corners);
        if (inside < 0 || outside < 0) return true;
        return inside - outside >= INTERIOR_MARGIN;
    }

    private static int medianInside(int[] luma, int width, int height, float[] corners) {
        float cx = 0, cy = 0;
        for (int i = 0; i < 8; i += 2) {
            cx += corners[i];
            cy += corners[i + 1];
        }
        cx /= 4;
        cy /= 4;
        int[] histogram = new int[256];
        int count = 0;
        for (int j = 0; j < 6; j++) {
            double v = (j + 0.5) / 6;
            for (int i = 0; i < 8; i++) {
                double u = (i + 0.5) / 8;
                double x = (corners[0] * (1 - u) + corners[2] * u) * (1 - v)
                        + (corners[6] * (1 - u) + corners[4] * u) * v;
                double y = (corners[1] * (1 - u) + corners[3] * u) * (1 - v)
                        + (corners[7] * (1 - u) + corners[5] * u) * v;
                x = cx + (x - cx) * 0.85;
                y = cy + (y - cy) * 0.85;
                int ix = Math.round((float) (x * (width - 1)));
                int iy = Math.round((float) (y * (height - 1)));
                if (ix < 0 || ix >= width || iy < 0 || iy >= height) continue;
                histogram[luma[iy * width + ix]]++;
                count++;
            }
        }
        return medianOf(histogram, count);
    }

    private static int medianOutside(int[] luma, int width, int height, float[] corners) {
        int radius = Math.max(2, Math.round(Math.min(width, height) * .03f));
        int[] histogram = new int[256];
        int count = 0;
        for (int edge = 0; edge < 4; edge++) {
            int a = edge * 2, b = ((edge + 1) % 4) * 2;
            double ax = corners[a] * (width - 1), ay = corners[a + 1] * (height - 1);
            double dx = corners[b] * (width - 1) - ax, dy = corners[b + 1] * (height - 1) - ay;
            double length = Math.hypot(dx, dy);
            if (length < 1) continue;
            // Normal para fora: o inverso da usada em supportedCrop (que aponta para dentro).
            double nx = dy * radius / length, ny = -dx * radius / length;
            for (int i = 0; i < 13; i++) {
                double t = .12 + .76 * i / 12;
                int ix = (int) Math.round(ax + dx * t + nx);
                int iy = (int) Math.round(ay + dy * t + ny);
                if (ix < 0 || ix >= width || iy < 0 || iy >= height) continue;
                histogram[luma[iy * width + ix]]++;
                count++;
            }
        }
        return medianOf(histogram, count);
    }

    /** Mediana do histograma; -1 quando há poucas amostras para decidir. */
    private static int medianOf(int[] histogram, int count) {
        if (count < 8) return -1;
        int rank = count / 2;
        for (int level = 0; level < histogram.length; level++) {
            rank -= histogram[level];
            if (rank < 0) return level;
        }
        return histogram.length - 1;
    }
}
