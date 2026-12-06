package br.folha.scanner;

/**
 * P5-final: mede, em JVM, o que a segunda passada do inspectCrop muda.
 * Antes (1.48) = {@link DocumentEdges#detectPhoto} só a 480 px no lado maior;
 * depois (1.49) = se a 480 px retornar null, tentar a 720 px antes de desistir.
 * O teste rende cenas sintéticas (base 1200x900, como a bateria P0), reduz por
 * média de bloco para 480 e 720 px e roda detectPhoto nas duas escalas.
 *
 * É medição, não asserção: imprime uma linha por cenário e termina com código 0
 * mesmo quando nada é detectado — a falha é o dado. Formato:
 *   NOME 480=SIM erro=0.3% 720=SIM erro=0.2%
 *   NOME 480=NAO 720=SIM erro=0.8% RESGATE-720
 * "RESGATE-720" é o cenário que a 1.48 perdia e a segunda passada recupera.
 * O retry nunca muda um sucesso a 480 px (só roda quando a primeira falha).
 */
final class MultiScaleRetryTest {
    private static final int BASE_W = 1200;
    private static final int BASE_H = 900;

    public static void main(String[] args) {
        System.out.println("RETRY-720 antes=detectPhoto a 480 px (1.48) depois=480 px, se null 720 px (1.49)");
        int total = 0, before = 0, after = 0, rescues = 0;
        for (Scene scene : scenes()) {
            total++;
            Result at480 = run(scene, 480);
            Result at720 = run(scene, 720);
            boolean rescued = !at480.detected && at720.detected;
            if (at480.detected) before++;
            if (at480.detected || at720.detected) after++;
            if (rescued) rescues++;
            System.out.println(scene.name + " 480=" + (at480.detected ? "SIM" : "NAO")
                    + " erro=" + fmt(at480) + " 720=" + (at720.detected ? "SIM" : "NAO")
                    + " erro=" + fmt(at720) + (rescued ? " RESGATE-720" : ""));
        }
        System.out.println("RESUMO-RETRY cenarios=" + total + " antes480=" + before
                + " depois480ou720=" + after + " resgates720=" + rescues);
    }

    private static String fmt(Result result) {
        return result.detected ? String.format(java.util.Locale.ROOT, "%.1f%%", result.maxError) : "-";
    }

    private static Result run(Scene scene, int longest) {
        int width = longest;
        int height = Math.max(1, Math.round(BASE_H * (float) longest / BASE_W));
        int[] small = downsampleBox(scene.image, BASE_W, BASE_H, width, height);
        DocumentEdges.PhotoContour contour = DocumentEdges.detectPhoto(small, width, height);
        if (contour == null) return new Result(false, -1);
        // O detector ordena os cantos a partir do superior esquerdo; num losango
        // (ROTACAO-45) o empate entre o vértice de cima e o da esquerda pode
        // girar a ordem — comparar com o melhor deslocamento cíclico, não com
        // o índice cru, para não medir erro de ordenação como erro de canto.
        double worst = Double.MAX_VALUE;
        for (int shift = 0; shift < 4; shift++) {
            double candidate = 0;
            for (int i = 0; i < 4; i++) {
                int j = (i + shift) % 4;
                double dx = (contour.points[2 * j] - scene.truth[2 * i]) * width;
                double dy = (contour.points[2 * j + 1] - scene.truth[2 * i + 1]) * height;
                candidate = Math.max(candidate, Math.hypot(dx, dy) / width * 100);
            }
            worst = Math.min(worst, candidate);
        }
        return new Result(true, worst);
    }

    private static final class Result {
        final boolean detected;
        final double maxError;
        Result(boolean detected, double maxError) { this.detected = detected; this.maxError = maxError; }
    }

    private static final class Scene {
        final String name;
        final int[] image;
        final float[] truth;
        Scene(String name, int[] image, float[] truth) { this.name = name; this.image = image; this.truth = truth; }
    }

    // ---------------------------------------------------------------- cenas

    private static java.util.List<Scene> scenes() {
        java.util.List<Scene> out = new java.util.ArrayList<>();
        out.add(controle());
        out.add(sombra());
        out.add(poucoContraste());
        out.add(corSoCor());
        out.add(texturizado());
        out.add(pequena());
        out.add(pequena7());
        out.add(naBorda());
        out.add(rotacao45());
        out.add(bordaCurva());
        out.add(reflexo());
        out.add(tremida());
        out.add(tremidaForte());
        return out;
    }

    /** Página clara inclinada com bom contraste: o caso que já funciona. */
    private static Scene controle() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 1);
        return new Scene("CONTROLE", canvas.px, page);
    }

    /** Sombra em gradiente sobre página e fundo (fator 1,0 -> 0,55 na diagonal). */
    private static Scene sombra() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(90);
        canvas.fillPolygon(page, gray(235));
        canvas.applyGradientShadow(.55);
        canvas.addSpeckle(3, 2);
        return new Scene("SOMBRA", canvas.px, page);
    }

    /** Pouco contraste: dispersão claro-escuro ~10 (página 196, fundo 186). */
    private static Scene poucoContraste() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(186);
        canvas.fillPolygon(page, gray(196));
        canvas.addSpeckle(2, 3);
        return new Scene("POUCO-CONTRASTE", canvas.px, page);
    }

    /** Branco-sobre-branco com diferença só de cor (mesma luminância). */
    private static Scene corSoCor() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fill(0xffe25c6e);
        canvas.fillPolygon(page, gray(134));
        canvas.addSpeckle(2, 4);
        return new Scene("COR-SO-COR", canvas.px, page);
    }

    /** Fundo claro marmorizado com listras e letras escuras (caso DANFE/tecido). */
    private static Scene texturizado() {
        float[] page = {0.17f, 0.10f, 0.79f, 0.12f, 0.77f, 0.82f, 0.15f, 0.84f};
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillFabric(205, 5);
        int black = rgb(35, 35, 35);
        canvas.fillRect(0, .30f, 1, .335f, black);
        canvas.fillRect(0, .58f, 1, .615f, black);
        canvas.fillRect(.86f, .24f, 1, .90f, gray(172));
        canvas.fillRect(0, .92f, 1, 1, gray(50));
        canvas.fillPolygon(page, gray(238));
        canvas.addSpeckle(4, 6);
        return new Scene("TEXTURIZADO", canvas.px, page);
    }

    /** Página pequena, ~5% da área do quadro. */
    private static Scene pequena() {
        float[] page = tiltedRect(.5f, .49f, .25f, .20f, 6);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 7);
        return new Scene("PEQUENA", canvas.px, page);
    }

    /** Página a ~7% da área: logo abaixo do portão de 8% do detector. */
    private static Scene pequena7() {
        float[] page = tiltedRect(.5f, .49f, .30f, .24f, 6);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 17);
        return new Scene("PEQUENA-7PCT", canvas.px, page);
    }

    /** Página encostando na borda do quadro (margem ~2%). */
    private static Scene naBorda() {
        float[] page = tiltedRect(.5f, .5f, .96f, .94f, 4);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 8);
        return new Scene("NA-BORDA", canvas.px, page);
    }

    /** Página girada 45° (losango). */
    private static Scene rotacao45() {
        float[] page = {.5f, .05f, .95f, .5f, .5f, .95f, .05f, .5f};
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 9);
        return new Scene("ROTACAO-45", canvas.px, page);
    }

    /** Borda inferior curva (arco para fora, flecha ~5,5% da altura); o
     * gabarito continua sendo os 4 cantos geométricos. */
    private static Scene bordaCurva() {
        float[] corners = {0.16f, 0.12f, 0.82f, 0.10f, 0.84f, 0.86f, 0.14f, 0.84f};
        float[] poly = curvedBottom(corners, .055f, 16);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(poly, gray(235));
        canvas.addSpeckle(3, 10);
        return new Scene("BORDA-CURVA", canvas.px, corners);
    }

    /** Polígono com a aresta inferior substituída por um arco para fora. */
    private static float[] curvedBottom(float[] corners, float sag, int segments) {
        float[] poly = new float[2 * (4 + segments)];
        poly[0] = corners[0]; poly[1] = corners[1];
        poly[2] = corners[2]; poly[3] = corners[3];
        poly[4] = corners[4]; poly[5] = corners[5];
        for (int i = 0; i < segments; i++) {
            double t = (i + 1) / (double) (segments + 1);
            double x = corners[4] + (corners[6] - corners[4]) * t;
            double y = corners[5] + (corners[7] - corners[5]) * t + sag * 4 * t * (1 - t);
            poly[6 + 2 * i] = (float) x;
            poly[7 + 2 * i] = (float) y;
        }
        poly[6 + 2 * segments] = corners[6]; poly[7 + 2 * segments] = corners[7];
        return poly;
    }

    /** Reflexo claro cruzando a aresta direita em diagonal. */
    private static Scene reflexo() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        float midX = (page[2] + page[4]) / 2, midY = (page[3] + page[5]) / 2;
        canvas.glare(midX, midY, .89f, -.45f, .05f, 252, .92);
        canvas.addSpeckle(3, 11);
        return new Scene("REFLEXO", canvas.px, page);
    }

    /** Foto tremida/desfocada: desfoque de caixa, raio 5 px na base, 2 passadas. */
    private static Scene tremida() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 12);
        canvas.blur(5, 2);
        return new Scene("TREMIDA", canvas.px, page);
    }

    /** Desfoque mais forte: raio 9 px na base, 2 passadas. */
    private static Scene tremidaForte() {
        float[] page = tiltedRect(.5f, .5f, .62f, .74f, 8);
        Canvas canvas = new Canvas(BASE_W, BASE_H);
        canvas.fillGray(85);
        canvas.fillPolygon(page, gray(235));
        canvas.addSpeckle(3, 22);
        canvas.blur(9, 2);
        return new Scene("TREMIDA-FORTE", canvas.px, page);
    }

    // ------------------------------------------------------------- geometria

    /** Retângulo centrado, girado em graus, em coordenadas unitárias. */
    private static float[] tiltedRect(float cx, float cy, float w, float h, double degrees) {
        double angle = Math.toRadians(degrees);
        double cos = Math.cos(angle), sin = Math.sin(angle);
        float[] corners = new float[8];
        double[][] offsets = {{-w / 2, -h / 2}, {w / 2, -h / 2}, {w / 2, h / 2}, {-w / 2, h / 2}};
        for (int i = 0; i < 4; i++) {
            double dx = offsets[i][0], dy = offsets[i][1];
            corners[2 * i] = (float) (cx + dx * cos - dy * sin);
            corners[2 * i + 1] = (float) (cy + dx * sin + dy * cos);
        }
        return corners;
    }

    private static int gray(int value) { return 0xff000000 | value * 0x010101; }

    private static int rgb(int r, int g, int b) { return 0xff000000 | (r << 16) | (g << 8) | b; }

    private static int[] downsampleBox(int[] src, int sw, int sh, int dw, int dh) {
        int[] out = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            int y0 = y * sh / dh, y1 = Math.max(y0 + 1, (y + 1) * sh / dh);
            for (int x = 0; x < dw; x++) {
                int x0 = x * sw / dw, x1 = Math.max(x0 + 1, (x + 1) * sw / dw);
                long r = 0, g = 0, b = 0, n = 0;
                for (int sy = y0; sy < y1; sy++) for (int sx = x0; sx < x1; sx++) {
                    int pixel = src[sy * sw + sx];
                    r += (pixel >> 16) & 255; g += (pixel >> 8) & 255; b += pixel & 255; n++;
                }
                out[y * dw + x] = 0xff000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
            }
        }
        return out;
    }

    /** Canvas mínimo: preenchimento, polígono, ruído determinístico, sombra, reflexo e desfoque. */
    private static final class Canvas {
        final int width, height;
        final int[] px;

        Canvas(int width, int height) {
            this.width = width;
            this.height = height;
            this.px = new int[width * height];
        }

        void fill(int color) { java.util.Arrays.fill(px, color); }

        void fillGray(int value) { fill(gray(value)); }

        void fillRect(float x0, float y0, float x1, float y1, int color) {
            int xa = Math.max(0, (int) (x0 * width)), xb = Math.min(width, (int) Math.ceil(x1 * width));
            int ya = Math.max(0, (int) (y0 * height)), yb = Math.min(height, (int) Math.ceil(y1 * height));
            for (int y = ya; y < yb; y++) for (int x = xa; x < xb; x++) px[y * width + x] = color;
        }

        void fillPolygon(float[] poly, int color) {
            int n = poly.length / 2;
            float minX = 1, maxX = 0, minY = 1, maxY = 0;
            for (int i = 0; i < n; i++) {
                minX = Math.min(minX, poly[2 * i]); maxX = Math.max(maxX, poly[2 * i]);
                minY = Math.min(minY, poly[2 * i + 1]); maxY = Math.max(maxY, poly[2 * i + 1]);
            }
            int xa = Math.max(0, (int) (minX * width)), xb = Math.min(width, (int) Math.ceil(maxX * width));
            int ya = Math.max(0, (int) (minY * height)), yb = Math.min(height, (int) Math.ceil(maxY * height));
            for (int y = ya; y < yb; y++) for (int x = xa; x < xb; x++) {
                if (inside(poly, (x + .5f) / width, (y + .5f) / height)) px[y * width + x] = color;
            }
        }

        private static boolean inside(float[] poly, float x, float y) {
            int n = poly.length / 2;
            boolean inside = false;
            for (int i = 0, j = n - 1; i < n; j = i++) {
                float xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
            }
            return inside;
        }

        /** Fundo marmorizado claro, como tecido estampado. */
        void fillFabric(int base, int seed) {
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                int wave = (int) (14 * Math.sin(x * .011 + seed) * Math.sin(y * .017 + seed * 2)
                        + 10 * Math.sin((x + y) * .004 + seed));
                int value = Math.max(0, Math.min(255, base + wave + hash(x, y, seed) % 9 - 4));
                px[y * width + x] = gray(value);
            }
        }

        void addSpeckle(int amplitude, int seed) {
            for (int i = 0; i < px.length; i++) {
                int delta = hash(i % width, i / width, seed) % (2 * amplitude + 1) - amplitude;
                int pixel = px[i];
                int r = clamp(((pixel >> 16) & 255) + delta);
                int g = clamp(((pixel >> 8) & 255) + delta);
                int b = clamp((pixel & 255) + delta);
                px[i] = 0xff000000 | r << 16 | g << 8 | b;
            }
        }

        void applyGradientShadow(double darkest) {
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                double t = (x / (double) width + y / (double) height) / 2;
                double factor = 1 - (1 - darkest) * t;
                int pixel = px[y * width + x];
                int r = clamp((int) (((pixel >> 16) & 255) * factor));
                int g = clamp((int) (((pixel >> 8) & 255) * factor));
                int b = clamp((int) ((pixel & 255) * factor));
                px[y * width + x] = 0xff000000 | r << 16 | g << 8 | b;
            }
        }

        void glare(float cx, float cy, float dx, float dy, float widthFrac, int luma, double strength) {
            float len = (float) Math.hypot(dx, dy);
            dx /= len; dy /= len;
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                float pxf = x / (float) width, pyf = y / (float) height;
                float along = (pxf - cx) * dx + (pyf - cy) * dy;
                float across = Math.abs((pxf - cx) * -dy + (pyf - cy) * dx);
                if (across > widthFrac) continue;
                double w = Math.max(0, 1 - Math.abs(along) / .45) * (1 - across / widthFrac);
                if (w <= 0) continue;
                int pixel = px[y * width + x];
                int r = clamp((int) (((pixel >> 16) & 255) * (1 - w * strength) + luma * w * strength));
                int g = clamp((int) (((pixel >> 8) & 255) * (1 - w * strength) + luma * w * strength));
                int b = clamp((int) ((pixel & 255) * (1 - w * strength) + luma * w * strength));
                px[y * width + x] = 0xff000000 | r << 16 | g << 8 | b;
            }
        }

        void blur(int radius, int passes) {
            for (int p = 0; p < passes; p++) {
                int[] copy = px.clone();
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    long r = 0, g = 0, b = 0, n = 0;
                    for (int dy = -radius; dy <= radius; dy += radius) {
                        int sy = Math.max(0, Math.min(height - 1, y + dy));
                        for (int dx = -radius; dx <= radius; dx += radius) {
                            int sx = Math.max(0, Math.min(width - 1, x + dx));
                            int pixel = copy[sy * width + sx];
                            r += (pixel >> 16) & 255; g += (pixel >> 8) & 255; b += pixel & 255; n++;
                        }
                    }
                    px[y * width + x] = 0xff000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
                }
            }
        }

        private static int hash(int x, int y, int seed) {
            int h = (x * 374761393 + y * 668265263 + seed * 974634211) ^ (seed * 1442695041);
            h = (h ^ (h >> 13)) * 1274126177;
            return (h ^ (h >> 16)) & 0x7fffffff;
        }

        private static int clamp(int value) { return Math.max(0, Math.min(255, value)); }
    }
}
