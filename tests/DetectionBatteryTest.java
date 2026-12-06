package br.folha.scanner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Bateria de cenários sintéticos com gabarito (P0 da revisão de detecção,
 * DETECCAO-REVISA0.md, seção 3). Mede, por cenário e por escala, se o
 * detector achou a página e o erro máximo dos cantos em % da largura.
 *
 * Escalas:
 * - live: lado maior ~200 px, {@link DocumentEdges#detect} (só luma), como
 *   PreviewLuma faz hoje na prévia da câmera (amostragem de ponto mais
 *   próximo, sem média).
 * - final: lado maior 480 px, {@link DocumentEdges#detectPhoto} (luma com
 *   fallback cromático), como PagePreparation.inspectCrop faz (média de
 *   bloco, aproximando o Bitmap.createScaledBitmap com filtro).
 *
 * As cenas são renderizadas numa base de 1200x900 e reduzidas para cada
 * escala. Tudo é determinístico: o ruído usa hash de (x, y, semente), sem
 * Random. Nenhum arquivo em src/ é tocado por este teste.
 *
 * A bateria é medição, não asserção: ela sempre termina com código 0 e
 * imprime uma linha por cenário, mesmo quando o detector falha — a falha
 * é o dado. Formato por cenário:
 *   NOME live=SIM erro=0.4% final=SIM erro=0.3%
 *   NOME live=NAO erro=- final=SIM(crom) erro=1.2%
 * "(crom)" marca quando o caminho final só achou pelo sinal cromático.
 * Cenários com erro > 5% ou sem detecção ganham uma linha extra com os
 * cantos detectados e o gabarito, para diagnóstico.
 */
public final class DetectionBatteryTest {
    private static final int BASE_W = 1200;
    private static final int BASE_H = 900;
    private static final int LIVE_LONGEST = 200;   // teto do PreviewLuma
    private static final int FINAL_LONGEST = 480;  // teto do inspectCrop

    public static void main(String[] args) {
        System.out.println("BATERIA-DETECCAO base=1.48 (codigo nao modificado)");
        System.out.println("live: DocumentEdges.detect a ~200 px (so luma, como a previa)");
        System.out.println("final: DocumentEdges.detectPhoto a 480 px (luma + fallback cromatico, como inspectCrop)");
        int total = 0, liveOk = 0, finalOk = 0;
        double liveWorst = 0, finalWorst = 0;
        for (Scenario scenario : scenarios()) {
            total++;
            Result live = run(scenario, LIVE_LONGEST, false);
            Result fin = run(scenario, FINAL_LONGEST, true);
            if (live.detected) {
                liveOk++;
                liveWorst = Math.max(liveWorst, live.maxError);
            }
            if (fin.detected) {
                finalOk++;
                finalWorst = Math.max(finalWorst, fin.maxError);
            }
            System.out.println(scenario.name + " live=" + (live.detected ? "SIM" : "NAO")
                    + " erro=" + fmt(live) + " final=" + (fin.detected ? "SIM" : "NAO")
                    + (fin.chromatic ? "(crom)" : "") + " erro=" + fmt(fin));
            if (!live.detected || live.maxError > 5 || !fin.detected || fin.maxError > 5) {
                System.out.println("  detalhe " + scenario.name
                        + " live=" + corners(live.detectedCorners)
                        + " final=" + corners(fin.detectedCorners)
                        + " gabarito=" + corners(scenario.truth));
            }
        }
        System.out.println("RESUMO live=" + liveOk + "/" + total + " final=" + finalOk + "/" + total
                + " pior-erro-live=" + pct(liveWorst) + " pior-erro-final=" + pct(finalWorst));
    }

    private static String fmt(Result result) {
        return result.detected ? String.format(java.util.Locale.ROOT, "%.1f%%", result.maxError) : "-";
    }

    private static String pct(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f%%", value);
    }

    private static String corners(float[] points) {
        if (points == null) return "-";
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < 8; i++) {
            if (i > 0) out.append(i % 2 == 0 ? " " : ",");
            out.append(String.format(java.util.Locale.ROOT, "%.3f", points[i]));
        }
        return out.append("]").toString();
    }

    private static Result run(Scenario scenario, int longest, boolean photo) {
        int width = longest;
        int height = Math.max(1, Math.round(BASE_H * (float) longest / BASE_W));
        int[] small = photo
                ? downsampleBox(scenario.image, BASE_W, BASE_H, width, height)
                : downsampleNearest(scenario.image, BASE_W, BASE_H, width, height);
        float[] detected;
        boolean chromatic = false;
        if (photo) {
            DocumentEdges.PhotoContour contour = DocumentEdges.detectPhoto(small, width, height);
            detected = contour == null ? null : contour.points;
            chromatic = contour != null && contour.chromatic;
        } else {
            detected = DocumentEdges.detect(small, width, height);
        }
        if (detected == null) return new Result(false, false, -1, null);
        // O quadrilátero é o mesmo qualquer que seja o canto listado primeiro
        // (no losango de 45° o "superior esquerdo" empata); compara pela
        // melhor rotação cíclica da ordem dos cantos.
        double worst = Double.MAX_VALUE;
        for (int shift = 0; shift < 4; shift++) {
            double rotationWorst = 0;
            for (int i = 0; i < 4; i++) {
                int j = (i + shift) % 4;
                double dx = (detected[2 * j] - scenario.truth[2 * i]) * width;
                double dy = (detected[2 * j + 1] - scenario.truth[2 * i + 1]) * height;
                rotationWorst = Math.max(rotationWorst, Math.hypot(dx, dy) / width * 100);
            }
            worst = Math.min(worst, rotationWorst);
        }
        return new Result(true, chromatic, worst, detected);
    }

    private static final class Result {
        final boolean detected, chromatic;
        final double maxError;
        final float[] detectedCorners;
        Result(boolean detected, boolean chromatic, double maxError, float[] detectedCorners) {
            this.detected = detected;
            this.chromatic = chromatic;
            this.maxError = maxError;
            this.detectedCorners = detectedCorners;
        }
    }

    private static final class Scenario {
        final String name;
        final int[] image;
        final float[] truth;
        Scenario(String name, int[] image, float[] truth) {
            this.name = name;
            this.image = image;
            this.truth = truth;
        }
    }

    // ---------------------------------------------------------------- cenários

    private static List<Scenario> scenarios() {
        List<Scenario> out = new ArrayList<>();
        out.add(controle());
        out.add(sombra());
        out.add(poucoContraste());
        out.add(corSoCor());
        out.add(texturizado());
        out.add(pequena());
        out.add(naBorda());
        out.add(rotacao45());
        out.add(bordaCurva());
        out.add(reflexo());
        out.add(tremida());
        return out;
    }

    /** Página clara inclinada com bom contraste: o caso que já funciona. */
    private static Scenario controle() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 1);
        return new Scenario("CONTROLE", canvas.px, page);
    }

    /** Sombra em gradiente sobre página e fundo (fator 1,0 -> 0,42 na diagonal). */
    private static Scenario sombra() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(90);
        canvas.fillPolygon(page, gray(235));
        canvas.applyGradientShadow(.42);
        canvas.addSpeckle(3, 2);
        return new Scenario("SOMBRA", canvas.px, page);
    }

    /** Pouco contraste: dispersão claro-escuro ~9 (página 195, fundo 186). */
    private static Scenario poucoContraste() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(186);
        canvas.fillPolygon(page, gray(195));
        canvas.addSpeckle(1, 3);
        return new Scenario("POUCO-CONTRASTE", canvas.px, page);
    }

    /** Branco-sobre-branco com diferença só de cor: mesa vermelha com a mesma
     * luminância do papel cinza (luma 134 nos dois), como em PerspectiveTest. */
    private static Scenario corSoCor() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fill(0xffe25c6e);
        canvas.fillPolygon(page, gray(134));
        canvas.addSpeckle(2, 4);
        return new Scenario("COR-SO-COR", canvas.px, page);
    }

    /**
     * O caso dos prints do usuário (1048549_4_gi1f.jpg, 1048548_5_xzo1.jpg,
     * 1048547_6_m9qs.jpg): DANFE branca sobre tecido estampado. O tecido é
     * claro perto da folha (luma ~212, perto do papel 238) e escurece para
     * longe dela (~155), com letras grandes escuras, listras pretas, selo
     * vermelho e faixa escura embaixo. O fundo claro junto à folha se funde
     * com ela em alguns limiares e o casco sai muito maior que a página —
     * ou nada é detectado. A faixa clara é pintada POR CIMA da estampa
     * (como o tecido claro ao redor da folha nos prints) para a borda do
     * conjunto folha+faixa ser limpa.
     */
    private static Scenario texturizado() {
        float[] page = {0.17f, 0.13f, 0.79f, 0.15f, 0.77f, 0.85f, 0.15f, 0.87f};
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillFabric(155, 3);
        int darkRed = rgb(140, 35, 35);
        int black = rgb(35, 35, 35);
        // Letras grandes no canto superior esquerdo ("E" em blocos).
        canvas.fillRect(.03f, .03f, .07f, .23f, darkRed);
        canvas.fillRect(.03f, .03f, .20f, .07f, darkRed);
        canvas.fillRect(.03f, .11f, .17f, .15f, darkRed);
        canvas.fillRect(.03f, .19f, .20f, .23f, darkRed);
        // Letras grandes no canto superior direito ("H" em blocos).
        canvas.fillRect(.72f, .03f, .76f, .22f, black);
        canvas.fillRect(.88f, .03f, .92f, .22f, black);
        canvas.fillRect(.72f, .11f, .92f, .15f, black);
        // Listras pretas horizontais, como as do tecido.
        canvas.fillRect(0, .30f, 1, .335f, black);
        canvas.fillRect(0, .58f, 1, .615f, black);
        // Faixa bege mais escura na lateral direita.
        canvas.fillRect(.86f, .24f, 1, .90f, gray(160));
        // Selo circular vermelho abaixo da folha.
        canvas.circleOutline(.70f, .88f, .07f, .018f, darkRed);
        // Faixa escura na parte inferior do quadro.
        canvas.fillRect(0, .92f, 1, 1, gray(50));
        canvas.fillHaloBand(page, 212);
        canvas.fillPolygon(page, gray(238));
        canvas.textLines(page);
        canvas.addSpeckle(4, 6);
        return new Scenario("TEXTURIZADO", canvas.px, page);
    }

    /** Página pequena, ~5% da área do quadro. */
    private static Scenario pequena() {
        float[] page = tiltedRect(.5f, .49f, .25f, .20f, 6);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 7);
        return new Scenario("PEQUENA", canvas.px, page);
    }

    /** Página encostando na borda do quadro (margem ~2%). */
    private static Scenario naBorda() {
        float[] page = tiltedRect(.5f, .5f, .96f, .94f, 4);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 8);
        return new Scenario("NA-BORDA", canvas.px, page);
    }

    /** Página girada 45° (losango). */
    private static Scenario rotacao45() {
        float[] page = {.5f, .05f, .95f, .5f, .5f, .95f, .05f, .5f};
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 9);
        return new Scenario("ROTACAO-45", canvas.px, page);
    }

    /** Borda inferior curva (arco para fora, flecha ~5,5% da altura); o
     * gabarito continua sendo os 4 cantos geométricos. */
    private static Scenario bordaCurva() {
        float[] corners = {0.16f, 0.12f, 0.82f, 0.10f, 0.84f, 0.86f, 0.14f, 0.84f};
        float[] poly = curvedBottom(corners, .055f, 16);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(poly, gray(235));
        canvas.addSpeckle(3, 10);
        return new Scenario("BORDA-CURVA", canvas.px, corners);
    }

    /** Reflexo claro (luma ~252) cruzando a aresta direita em diagonal. */
    private static Scenario reflexo() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        float midX = (page[2] + page[4]) / 2, midY = (page[3] + page[5]) / 2;
        canvas.glare(midX, midY, .89f, -.45f, .03f, 252, .88);
        canvas.addSpeckle(3, 11);
        return new Scenario("REFLEXO", canvas.px, page);
    }

    /** Foto tremida/desfocada: desfoque de caixa, raio 5 px na base, 2 passadas. */
    private static Scenario tremida() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 12);
        canvas.blur(5, 2);
        return new Scenario("TREMIDA", canvas.px, page);
    }

    // ------------------------------------------------------------- geometria

    /** Retângulo centrado, inclinado; cantos em sentido horário a partir do superior esquerdo. */
    private static float[] tiltedRect(float cx, float cy, float w, float h, double angleDeg) {
        double a = Math.toRadians(angleDeg), c = Math.cos(a), s = Math.sin(a);
        float[][] off = {{-w / 2, -h / 2}, {w / 2, -h / 2}, {w / 2, h / 2}, {-w / 2, h / 2}};
        float[] result = new float[8];
        for (int i = 0; i < 4; i++) {
            result[2 * i] = (float) (cx + off[i][0] * c - off[i][1] * s);
            result[2 * i + 1] = (float) (cy + off[i][0] * s + off[i][1] * c);
        }
        return result;
    }

    /** Polígono da página com a aresta inferior (cantos 2 -> 3) substituída
     * por um arco para fora, de flecha {@code sagitta} (fração da altura). */
    private static float[] curvedBottom(float[] corners, float sagitta, int steps) {
        List<Float> points = new ArrayList<>();
        points.add(corners[0]);
        points.add(corners[1]);
        points.add(corners[2]);
        points.add(corners[3]);
        points.add(corners[4]);
        points.add(corners[5]);
        double nx = corners[7] - corners[5], ny = -(corners[6] - corners[4]);
        double norm = Math.hypot(nx, ny);
        nx /= norm;
        ny /= norm;
        for (int i = 1; i < steps; i++) {
            double t = (double) i / steps;
            double bulge = sagitta * 4 * t * (1 - t);
            points.add((float) (corners[4] + (corners[6] - corners[4]) * t + nx * bulge));
            points.add((float) (corners[5] + (corners[7] - corners[5]) * t + ny * bulge));
        }
        points.add(corners[6]);
        points.add(corners[7]);
        float[] result = new float[points.size()];
        for (int i = 0; i < result.length; i++) result[i] = points.get(i);
        return result;
    }

    private static boolean inside(float x, float y, float[] poly) {
        boolean in = false;
        int n = poly.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
            if ((yi > y) != (yj > y)) {
                float xint = xi + (y - yi) * (xj - xi) / (yj - yi);
                if (xint > x) in = !in;
            }
        }
        return in;
    }

    // ------------------------------------------------------------ reamostragem

    /** Amostragem de ponto mais próximo, como PreviewLuma.read. */
    private static int[] downsampleNearest(int[] src, int sw, int sh, int dw, int dh) {
        int[] out = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            int sy = (2 * y + 1) * sh / (2 * dh);
            for (int x = 0; x < dw; x++) {
                int sx = (2 * x + 1) * sw / (2 * dw);
                out[y * dw + x] = src[sy * sw + sx];
            }
        }
        return out;
    }

    /** Média de bloco, aproximando o Bitmap.createScaledBitmap com filtro. */
    private static int[] downsampleBox(int[] src, int sw, int sh, int dw, int dh) {
        int[] out = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            int y0 = y * sh / dh, y1 = Math.max(y0 + 1, (y + 1) * sh / dh);
            for (int x = 0; x < dw; x++) {
                int x0 = x * sw / dw, x1 = Math.max(x0 + 1, (x + 1) * sw / dw);
                long r = 0, g = 0, b = 0;
                int n = 0;
                for (int sy = y0; sy < y1; sy++) {
                    for (int sx = x0; sx < x1; sx++) {
                        int p = src[sy * sw + sx];
                        r += (p >> 16) & 255;
                        g += (p >> 8) & 255;
                        b += p & 255;
                        n++;
                    }
                }
                out[y * dw + x] = 0xff000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ cores

    private static int gray(int level) {
        return rgb(level, level, level);
    }

    private static int rgb(int r, int g, int b) {
        return 0xff000000 | (r & 255) << 16 | (g & 255) << 8 | (b & 255);
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    /** Ruído determinístico em [-1, 1] a partir de (x, y, semente). */
    private static double hashNoise(int x, int y, int seed) {
        int h = x * 374761393 + y * 668265263 + seed * 1442695041;
        h = (h ^ (h >> 13)) * 1274126177;
        h ^= h >> 16;
        return ((h & 0xffff) / 32767.5) - 1;
    }

    // ------------------------------------------------------------------ canvas

    private static final class Canvas {
        final int w, h;
        final int[] px;

        Canvas(int w, int h) {
            this.w = w;
            this.h = h;
            px = new int[w * h];
        }

        void fill(int color) {
            Arrays.fill(px, color);
        }

        void fillGray(int level) {
            fill(gray(level));
        }

        /** Tecido claro marmorizado: base + senos de baixa frequência + ruído. */
        void fillFabric(int base, int speckle) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    double mottle = 13 * Math.sin(2 * Math.PI * (2.0 * x / w + 1.3 * y / h))
                            + 9 * Math.sin(2 * Math.PI * (4.7 * x / w - 3.1 * y / h + .7));
                    int level = clamp((int) Math.round(base + mottle + speckle * hashNoise(x, y, 5)));
                    px[y * w + x] = gray(level);
                }
            }
        }

        /**
         * Faixa clara ao redor da página: pinta só os pixels a até 6% da
         * largura da página, com nível {@code near} e marmorizado. Por cima
         * da estampa, a borda do conjunto folha+faixa fica limpa.
         */
        void fillHaloBand(float[] page, int near) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    double distance = distanceToPolygon(x + .5, y + .5, page) / w;
                    if (distance >= .06) continue;
                    double mottle = 6 * Math.sin(2 * Math.PI * (2.0 * x / w + 1.3 * y / h))
                            + 4 * Math.sin(2 * Math.PI * (4.7 * x / w - 3.1 * y / h + .7));
                    px[y * w + x] = gray(clamp((int) Math.round(near + mottle
                            + 3 * hashNoise(x, y, 5))));
                }
            }
        }

        /** Menor distância (em px) do ponto ao polígono (0 dentro dele). */
        private double distanceToPolygon(double x, double y, float[] poly) {
            if (inside((float) (x / w), (float) (y / h), poly)) return 0;
            double best = Double.MAX_VALUE;
            int n = poly.length / 2;
            for (int i = 0; i < n; i++) {
                double ax = poly[2 * i] * w, ay = poly[2 * i + 1] * h;
                double bx = poly[2 * ((i + 1) % n)] * w, by = poly[2 * ((i + 1) % n) + 1] * h;
                double dx = bx - ax, dy = by - ay;
                double lengthSq = dx * dx + dy * dy;
                double t = lengthSq == 0 ? 0 : ((x - ax) * dx + (y - ay) * dy) / lengthSq;
                t = Math.max(0, Math.min(1, t));
                double ex = ax + dx * t, ey = ay + dy * t;
                best = Math.min(best, Math.hypot(x - ex, y - ey));
            }
            return best;
        }

        void fillRect(float x0, float y0, float x1, float y1, int color) {
            int ix0 = Math.max(0, (int) (x0 * w)), iy0 = Math.max(0, (int) (y0 * h));
            int ix1 = Math.min(w, (int) Math.ceil(x1 * w)), iy1 = Math.min(h, (int) Math.ceil(y1 * h));
            for (int y = iy0; y < iy1; y++) Arrays.fill(px, y * w + ix0, y * w + ix1, color);
        }

        void circleOutline(float cx, float cy, float radius, float stroke, int color) {
            int ix0 = Math.max(0, (int) ((cx - radius - stroke) * w));
            int iy0 = Math.max(0, (int) ((cy - radius - stroke) * h));
            int ix1 = Math.min(w, (int) Math.ceil((cx + radius + stroke) * w));
            int iy1 = Math.min(h, (int) Math.ceil((cy + radius + stroke) * h));
            for (int y = iy0; y < iy1; y++) {
                for (int x = ix0; x < ix1; x++) {
                    double dx = (x + .5) / w - cx, dy = (y + .5) / h - cy;
                    double d = Math.hypot(dx, dy);
                    if (Math.abs(d - radius) <= stroke / 2) px[y * w + x] = color;
                }
            }
        }

        void fillPolygon(float[] poly, int color) {
            float minX = 1, minY = 1, maxX = 0, maxY = 0;
            for (int i = 0; i < poly.length; i += 2) {
                minX = Math.min(minX, poly[i]);
                maxX = Math.max(maxX, poly[i]);
                minY = Math.min(minY, poly[i + 1]);
                maxY = Math.max(maxY, poly[i + 1]);
            }
            int ix0 = Math.max(0, (int) (minX * w)), iy0 = Math.max(0, (int) (minY * h));
            int ix1 = Math.min(w, (int) Math.ceil(maxX * w)), iy1 = Math.min(h, (int) Math.ceil(maxY * h));
            for (int y = iy0; y < iy1; y++) {
                for (int x = ix0; x < ix1; x++) {
                    if (inside((x + .5f) / w, (y + .5f) / h, poly)) px[y * w + x] = color;
                }
            }
        }

        /** Linhas finas de texto dentro da página (estilo DANFE). */
        void textLines(float[] page) {
            float minX = 1, minY = 1, maxX = 0, maxY = 0;
            for (int i = 0; i < 8; i += 2) {
                minX = Math.min(minX, page[i]);
                maxX = Math.max(maxX, page[i]);
                minY = Math.min(minY, page[i + 1]);
                maxY = Math.max(maxY, page[i + 1]);
            }
            int ix0 = (int) (minX * w) + 60, ix1 = (int) (maxX * w) - 60;
            int iy0 = (int) (minY * h) + 40, iy1 = (int) (maxY * h) - 40;
            for (int y = iy0; y < iy1; y += 18) {
                for (int yy = y; yy < Math.min(y + 2, iy1); yy++) {
                    for (int x = ix0; x < ix1; x++) {
                        if (inside((x + .5f) / w, (yy + .5f) / h, page)) px[yy * w + x] = gray(75);
                    }
                }
            }
        }

        /** Sombra em gradiente: fator 1,0 no canto superior esquerdo até
         * {@code darkest} no canto inferior direito, com perfil quadrático
         * (a correção de luz do detector só remove plano linear). */
        void applyGradientShadow(double darkest) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    double t = .65 * x / w + .35 * y / h;
                    double factor = 1 - (1 - darkest) * t * t;
                    int i = y * w + x, p = px[i];
                    px[i] = rgb(clamp((int) (((p >> 16) & 255) * factor)),
                            clamp((int) (((p >> 8) & 255) * factor)),
                            clamp((int) ((p & 255) * factor)));
                }
            }
        }

        /** Faixa clara (reflexo) ao longo da reta de normal (nx, ny) que passa
         * por (cx, cy); {@code half} é a meia-largura em fração da largura. */
        void glare(float cx, float cy, float nx, float ny, float half, int target, double strength) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    float pxn = (x + .5f) / w, pyn = (y + .5f) / h;
                    float d = Math.abs((pxn - cx) * nx + (pyn - cy) * ny);
                    if (d >= half) continue;
                    double t = strength * (1 - d / half);
                    int i = y * w + x, p = px[i];
                    px[i] = rgb(clamp((int) (((p >> 16) & 255) + (target - ((p >> 16) & 255)) * t)),
                            clamp((int) (((p >> 8) & 255) + (target - ((p >> 8) & 255)) * t)),
                            clamp((int) ((p & 255) + (target - (p & 255)) * t)));
                }
            }
        }

        void addSpeckle(int amplitude, int seed) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int delta = (int) Math.round(amplitude * hashNoise(x, y, seed));
                    if (delta == 0) continue;
                    int i = y * w + x, p = px[i];
                    px[i] = rgb(clamp(((p >> 16) & 255) + delta),
                            clamp(((p >> 8) & 255) + delta), clamp((p & 255) + delta));
                }
            }
        }

        /** Desfoque de caixa separável, raio {@code radius} px, {@code passes} vezes. */
        void blur(int radius, int passes) {
            int[] tmp = new int[px.length];
            for (int pass = 0; pass < passes; pass++) {
                boxBlurHorizontal(px, tmp, radius);
                boxBlurVertical(tmp, px, radius);
            }
        }

        private void boxBlurHorizontal(int[] src, int[] dst, int radius) {
            for (int y = 0; y < h; y++) {
                long r = 0, g = 0, b = 0;
                int base = y * w;
                for (int x = -radius; x <= radius; x++) {
                    int p = src[base + clampRange(x, 0, w - 1)];
                    r += (p >> 16) & 255;
                    g += (p >> 8) & 255;
                    b += p & 255;
                }
                int window = 2 * radius + 1;
                for (int x = 0; x < w; x++) {
                    dst[base + x] = rgb((int) (r / window), (int) (g / window), (int) (b / window));
                    int out = src[base + clampRange(x - radius, 0, w - 1)];
                    int in = src[base + clampRange(x + radius + 1, 0, w - 1)];
                    r += ((in >> 16) & 255) - ((out >> 16) & 255);
                    g += ((in >> 8) & 255) - ((out >> 8) & 255);
                    b += (in & 255) - (out & 255);
                }
            }
        }

        private void boxBlurVertical(int[] src, int[] dst, int radius) {
            for (int x = 0; x < w; x++) {
                long r = 0, g = 0, b = 0;
                for (int y = -radius; y <= radius; y++) {
                    int p = src[clampRange(y, 0, h - 1) * w + x];
                    r += (p >> 16) & 255;
                    g += (p >> 8) & 255;
                    b += p & 255;
                }
                int window = 2 * radius + 1;
                for (int y = 0; y < h; y++) {
                    dst[y * w + x] = rgb((int) (r / window), (int) (g / window), (int) (b / window));
                    int out = src[clampRange(y - radius, 0, h - 1) * w + x];
                    int in = src[clampRange(y + radius + 1, 0, h - 1) * w + x];
                    r += ((in >> 16) & 255) - ((out >> 16) & 255);
                    g += ((in >> 8) & 255) - ((out >> 8) & 255);
                    b += (in & 255) - (out & 255);
                }
            }
        }

        private static int clampRange(int value, int low, int high) {
            return Math.max(low, Math.min(high, value));
        }
    }
}
