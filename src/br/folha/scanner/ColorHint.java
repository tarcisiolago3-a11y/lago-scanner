package br.folha.scanner;

/**
 * Pista de cor para a detecção de documentos (1.60). Quando o usuário
 * seleciona um tipo de documento com cor conhecida na aba "Tamanhos"
 * (CIN Nacional — cartão verde; CNH — cartão e passaporte azuis), a cor
 * esperada vira um sinal a mais na detecção de bordas: uma máscara da
 * faixa de matiz, fechada por morfologia, cujo maior componente dá uma
 * caixa que reforça (ou enfraquece) os candidatos por sobreposição.
 *
 * <p>A cor é AUXILIAR, nunca decide sozinha:
 * <ul>
 *   <li>a máscara vazia, a cobertura fora de 3%–85% ou uma caixa pouco
 *       preenchida invalidam a pista — o fator vira 1,0 e a detecção é a
 *       de antes (só bordas);</li>
 *   <li>o fator vai de 0,92 a 1,50: só reordena candidatos dentro de cada
 *       passada, não ressuscita candidatos abaixo dos portões de área.
 *       O teto 1,50 é o necessário para um cartão com foto e texto vencer
 *       um papel sólido maior ao lado — os buracos contam contra o cartão
 *       no escore — e continua exigindo um candidato real de bordas;</li>
 *   <li>com pista válida, a mediana do sinal dentro e fora da máscara
 *       acrescenta limiares à busca: sem eles o Otsu pode deixar um
 *       cartão escuro do mesmo lado que o fundo e ele nunca viraria
 *       candidato. Os limiares só abrem a porta — os portões de área,
 *       preenchimento, bordas e contraste continuam decidindo;</li>
 *   <li>o fundo da mesma cor não cria falso positivo sozinho: uma máscara
 *       que cobre o quadro inteiro é inválida, e um candidato sem
 *       sobreposição com a cor só perde 8% de escore.</li>
 * </ul>
 *
 * <p>Classe pura, sem nada de Android: dá para testar em JVM
 * ({@code ColorDetectionTest}).
 */
final class ColorHint {

    /** Faixa de matiz (escala OpenCV 0–179) + pisos de saturação/valor (0–255). */
    static final class HueRange {
        final int hueMin, hueMax, minSat, minVal;

        HueRange(int hueMin, int hueMax, int minSat, int minVal) {
            this.hueMin = hueMin;
            this.hueMax = hueMax;
            this.minSat = minSat;
            this.minVal = minVal;
        }

        boolean matches(int hue, int sat, int val) {
            return hue >= hueMin && hue <= hueMax && sat >= minSat && val >= minVal;
        }
    }

    /**
     * Calibração (1.60). Matiz na escala OpenCV 0–179 (verde puro = 60,
     * azul puro = 120):
     * <ul>
     *   <li>VERDE 50–90: o verde da CIN Nacional fica perto de 70; a faixa
     *       dá tolerância para o deslocamento que sombra, lâmpada
     *       amarelada (empurra o verde para o amarelo, até ~50) e sol
     *       provocam, do verde-amarelado ao verde-azulado. O amarelo
     *       (30) fica fora.</li>
     *   <li>AZUL 100–130: o azul da CNH cartão e da capa do passaporte
     *       brasileiro fica perto de 120; a faixa vai do azul-esverdeado
     *       ao azul-violeta.</li>
     * </ul>
     * Pisos (S ≥ 60, V ≥ 40): ignoram cinza, branco e preto — papel
     * branco, mesa cinza e sombra não entram na máscara; só cor saturada.
     */
    static final HueRange GREEN = new HueRange(50, 90, 60, 40);
    static final HueRange BLUE = new HueRange(100, 130, 60, 40);

    /** Faixa esperada para o tipo de documento, ou null sem cor conhecida. */
    static HueRange rangeFor(boolean documentSelected, RealSizeDoc doc) {
        if (!documentSelected || doc == null) return null;
        switch (doc) {
            case CIN_CARTAO: return GREEN;
            case CNH_CARTAO:
            case PASSAPORTE: return BLUE;
            default: return null;
        }
    }

    private final boolean valid;
    /** Caixa da região de cor, em coordenadas normalizadas [x0, y0, x1, y1] (0–1). */
    private final float[] box;
    /** Máscara fechada (mesmo tamanho do quadro usado para construí-la). */
    private final boolean[] mask;

    private ColorHint(boolean valid, float[] box, boolean[] mask) {
        this.valid = valid;
        this.box = box;
        this.mask = mask;
    }

    /** Verdadeiro quando a máscara passou nos portões (ver o cabeçalho). */
    boolean valid() { return valid; }

    /** Cópia da caixa da região de cor, ou null sem pista válida. */
    float[] box() { return box == null ? null : box.clone(); }

    /** Máscara fechada da pista, ou null sem pista válida. */
    boolean[] mask() { return mask; }

    /**
     * Constrói a pista a partir de pixels ARGB: máscara da faixa de matiz,
     * fechamento morfológico (fecha os buracos de foto/texto/brasão na
     * frente do documento) e o maior componente conexo. Inválida quando a
     * máscara está vazia, cobre pouco (&lt; 3%) ou quase tudo (&gt; 85% —
     * fundo da mesma cor), quando a caixa é pouco preenchida (&lt; 30% —
     * mancha espalhada, não documento) ou quando é pequena demais
     * (&lt; 8% de cada lado do quadro).
     */
    static ColorHint fromRgb(int[] rgb, int width, int height, HueRange range) {
        if (rgb == null || range == null || width < 8 || height < 8
                || rgb.length < width * height) {
            return new ColorHint(false, null, null);
        }
        boolean[] mask = mask(rgb, width, height, range);
        close(mask, width, height);
        close(mask, width, height);
        int[] component = largestComponent(mask, width, height);
        if (component == null) return new ColorHint(false, null, null);
        int count = component[0];
        int boxWidth = component[3] - component[1] + 1;
        int boxHeight = component[4] - component[2] + 1;
        double coverage = (double) count / (width * height);
        double fill = (double) count / (boxWidth * boxHeight);
        if (coverage < 0.03 || coverage > 0.85 || fill < 0.30
                || boxWidth < width * 0.08 || boxHeight < height * 0.08) {
            return new ColorHint(false, null, null);
        }
        float[] box = new float[] {
            component[1] / (float) width, component[2] / (float) height,
            (component[3] + 1) / (float) width, (component[4] + 1) / (float) height };
        return new ColorHint(true, box, mask);
    }

    /**
     * Fator de escore para um candidato (cantos normalizados 0–1), pela
     * fração da área do candidato dentro da região de cor: 1,50 a partir
     * de 90% (é o documento esperado), 1,20 a partir de 60%, 1,0 entre
     * 35% e 60% e 0,92 abaixo de 35%. Sem pista válida, 1,0 — a detecção
     * não muda. O fator só reordena candidatos dentro de cada passada de
     * {@code DocumentEdges.search}; nunca rejeita nem cria candidato.
     */
    double factor(float[] corners) {
        if (!valid || corners == null || corners.length != 8) return 1;
        float cx0 = 1, cy0 = 1, cx1 = 0, cy1 = 0;
        for (int i = 0; i < 4; i++) {
            cx0 = Math.min(cx0, corners[2 * i]);
            cy0 = Math.min(cy0, corners[2 * i + 1]);
            cx1 = Math.max(cx1, corners[2 * i]);
            cy1 = Math.max(cy1, corners[2 * i + 1]);
        }
        double candidateWidth = Math.max(0, cx1 - cx0);
        double candidateHeight = Math.max(0, cy1 - cy0);
        if (candidateWidth <= 0 || candidateHeight <= 0) return 1;
        double ix0 = Math.max(cx0, box[0]), iy0 = Math.max(cy0, box[1]);
        double ix1 = Math.min(cx1, box[2]), iy1 = Math.min(cy1, box[3]);
        double overlap = Math.max(0, ix1 - ix0) * Math.max(0, iy1 - iy0)
                / (candidateWidth * candidateHeight);
        if (overlap >= 0.9) return 1.50;
        if (overlap >= 0.6) return 1.20;
        if (overlap >= 0.35) return 1.0;
        return 0.92;
    }

    /** Máscara da faixa de matiz (HSV, matiz na escala OpenCV 0–179). */
    static boolean[] mask(int[] rgb, int width, int height, HueRange range) {
        boolean[] out = new boolean[width * height];
        for (int i = 0; i < out.length; i++) {
            int pixel = rgb[i];
            int red = (pixel >> 16) & 255, green = (pixel >> 8) & 255, blue = pixel & 255;
            int max = Math.max(red, Math.max(green, blue));
            int min = Math.min(red, Math.min(green, blue));
            if (max == 0 || max == min) continue; // preto ou cinza: sem matiz
            int sat = (max - min) * 255 / max;
            int hue;
            if (max == red) hue = ((60 * (green - blue) / (max - min) + 360) % 360) / 2;
            else if (max == green) hue = (60 * (blue - red) / (max - min) + 120) / 2;
            else hue = (60 * (red - green) / (max - min) + 240) / 2;
            out[i] = range.matches(hue, sat, max);
        }
        return out;
    }

    /** Fechamento morfológico 3×3 (dilata e depois erode): fecha buracos de até ~2 px. */
    static void close(boolean[] mask, int width, int height) {
        boolean[] dilated = new boolean[mask.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!mask[y * width + x]) continue;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, ny = y + dy;
                        if (nx >= 0 && nx < width && ny >= 0 && ny < height) {
                            dilated[ny * width + nx] = true;
                        }
                    }
                }
            }
        }
        boolean[] closed = new boolean[mask.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                boolean all = true;
                for (int dy = -1; dy <= 1 && all; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, ny = y + dy;
                        // Fora do quadro conta como verdadeiro (replica a
                        // borda): um documento encostado na borda não é
                        // corroído pelo fechamento.
                        if (nx < 0 || nx >= width || ny < 0 || ny >= height) continue;
                        if (!dilated[ny * width + nx]) { all = false; break; }
                    }
                }
                closed[y * width + x] = all;
            }
        }
        System.arraycopy(closed, 0, mask, 0, mask.length);
    }

    /** Maior componente conexo (4-vizinhança): {pixels, x0, y0, x1, y1} ou null. */
    private static int[] largestComponent(boolean[] mask, int width, int height) {
        boolean[] visited = new boolean[mask.length];
        int[] queue = new int[mask.length];
        int[] best = null;
        for (int start = 0; start < mask.length; start++) {
            if (visited[start] || !mask[start]) continue;
            int head = 0, tail = 0;
            queue[tail++] = start;
            visited[start] = true;
            int count = 0, x0 = width, y0 = height, x1 = -1, y1 = -1;
            while (head < tail) {
                int index = queue[head++];
                int x = index % width, y = index / width;
                count++;
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
                if (x > 0) {
                    int n = index - 1;
                    if (!visited[n] && mask[n]) { visited[n] = true; queue[tail++] = n; }
                }
                if (x < width - 1) {
                    int n = index + 1;
                    if (!visited[n] && mask[n]) { visited[n] = true; queue[tail++] = n; }
                }
                if (y > 0) {
                    int n = index - width;
                    if (!visited[n] && mask[n]) { visited[n] = true; queue[tail++] = n; }
                }
                if (y < height - 1) {
                    int n = index + width;
                    if (!visited[n] && mask[n]) { visited[n] = true; queue[tail++] = n; }
                }
            }
            if (best == null || count > best[0]) best = new int[] {count, x0, y0, x1, y1};
        }
        return best;
    }
}
