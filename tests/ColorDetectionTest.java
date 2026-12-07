package br.folha.scanner;

/**
 * Detecção por cor (1.60): a cor do documento conhecido (CIN verde,
 * CNH/passaporte azul) é uma pista auxiliar na detecção de bordas — nunca
 * o único detector. Cobre o mapeamento tipo→cor, a máscara HSV, o
 * fechamento morfológico, os portões da pista (vazia, fundo da mesma cor,
 * fator), a amostra RGB do quadro NV21 (PreviewHue) e um cenário
 * sintético em que a pista decide entre o cartão verde e um papel branco
 * maior — sem ela, o papel vence; com ela, o cartão vence.
 */
public final class ColorDetectionTest {
    private static final int BASE_W = 1200;
    private static final int BASE_H = 900;

    public static void main(String[] args) {
        verifyRangeFor();
        verifyMask();
        verifyMorphologyClosesHoles();
        verifyEmptyMaskFallsBack();
        verifySameColorBackgroundIsInvalid();
        verifyFactor();
        verifyPreviewHue();
        verifyGreenCardBeatsWhitePaper();
        System.out.println("Detecção por cor: mapeamento, máscara, morfologia, fallback, "
                + "fundo da mesma cor, fator, amostra NV21 e cartão verde passaram.");
    }

    private static void verifyRangeFor() {
        check(ColorHint.rangeFor(true, RealSizeDoc.CIN_CARTAO) == ColorHint.GREEN,
                "CIN cartão devia pedir verde.");
        check(ColorHint.rangeFor(true, RealSizeDoc.CNH_CARTAO) == ColorHint.BLUE,
                "CNH cartão devia pedir azul.");
        check(ColorHint.rangeFor(true, RealSizeDoc.PASSAPORTE) == ColorHint.BLUE,
                "Passaporte devia pedir azul.");
        for (RealSizeDoc doc : new RealSizeDoc[] {
                RealSizeDoc.CIN_PAPEL_FECHADO, RealSizeDoc.CIN_PAPEL_ABERTO,
                RealSizeDoc.CNH_PAPEL_DOBRADA, RealSizeDoc.CNH_PAPEL_ABERTA,
                RealSizeDoc.CARTAO, RealSizeDoc.MANUAL}) {
            check(ColorHint.rangeFor(true, doc) == null,
                    doc + " não devia ter pista de cor.");
        }
        check(ColorHint.rangeFor(false, RealSizeDoc.CIN_CARTAO) == null,
                "Sem documento selecionado não há pista, mesmo com a CIN guardada.");
        check(ColorHint.rangeFor(true, null) == null, "Documento nulo não tem pista.");
    }

    /** A máscara acerta a cor conhecida e ignora as outras — e tolera o deslocamento de matiz da luz. */
    private static void verifyMask() {
        int[] px = new int[] {
            rgb(30, 150, 70),   // verde da CIN
            rgb(180, 40, 40),   // vermelho (fora)
            rgb(150, 150, 150), // cinza (sem saturação)
            rgb(30, 60, 140),   // azul do passaporte
            rgb(60, 150, 40),   // verde deslocado para o amarelo (+luz quente)
            rgb(20, 140, 110),  // verde deslocado para o azulado (-luz fria)
        };
        boolean[] green = ColorHint.mask(px, 6, 1, ColorHint.GREEN);
        check(green[0] && !green[1] && !green[2] && !green[3] && green[4] && green[5],
                "Máscara verde devia pegar os três verdes e ignorar o resto.");
        boolean[] blue = ColorHint.mask(px, 6, 1, ColorHint.BLUE);
        check(!blue[0] && !blue[1] && !blue[2] && blue[3] && !blue[4] && !blue[5],
                "Máscara azul devia pegar só o azul.");
    }

    /** Foto e linhas de texto furam a máscara; o fechamento volta a fechar o cartão. */
    private static void verifyMorphologyClosesHoles() {
        int w = 200, h = 120;
        int[] px = new int[w * h];
        java.util.Arrays.fill(px, gray(150));
        for (int y = 20; y < 100; y++) {
            for (int x = 30; x < 170; x++) px[y * w + x] = rgb(30, 150, 70);
        }
        // Foto branca e linhas de texto escuras dentro do cartão.
        for (int y = 30; y < 60; y++) {
            for (int x = 40; x < 70; x++) px[y * w + x] = gray(240);
        }
        for (int y : new int[] {70, 80, 90}) {
            for (int x = 80; x < 160; x++) px[y * w + x] = gray(60);
        }
        ColorHint hint = ColorHint.fromRgb(px, w, h, ColorHint.GREEN);
        check(hint.valid(), "Cartão verde com foto e texto devia dar pista válida.");
        float[] box = hint.box();
        check(box != null && box[0] < 0.20f && box[1] < 0.25f && box[2] > 0.80f && box[3] > 0.75f,
                "A caixa devia cobrir o cartão inteiro, buracos fechados (caixa " + boxString(box) + ").");
    }

    /** Sem a cor no quadro, a pista é inválida e o fator é 1,0 — a detecção não muda. */
    private static void verifyEmptyMaskFallsBack() {
        int w = 200, h = 120;
        int[] px = new int[w * h];
        java.util.Arrays.fill(px, gray(200));
        for (int y = 20; y < 100; y++) {
            for (int x = 30; x < 170; x++) px[y * w + x] = gray(235);
        }
        ColorHint hint = ColorHint.fromRgb(px, w, h, ColorHint.GREEN);
        check(!hint.valid(), "Sem verde no quadro a pista devia ser inválida.");
        check(hint.factor(new float[] {0.15f, 0.17f, 0.85f, 0.17f, 0.85f, 0.83f, 0.15f, 0.83f}) == 1.0,
                "Sem pista válida o fator devia ser 1,0.");
    }

    /** Fundo todo da mesma cor: a máscara cobre o quadro e é inválida — a cor sozinha não cria detecção. */
    private static void verifySameColorBackgroundIsInvalid() {
        int w = 200, h = 120;
        int[] px = new int[w * h];
        java.util.Arrays.fill(px, rgb(30, 150, 70));
        // Página branca pequena no meio: o verde cobre ~93% do quadro.
        for (int y = 40; y < 80; y++) {
            for (int x = 80; x < 120; x++) px[y * w + x] = gray(235);
        }
        ColorHint hint = ColorHint.fromRgb(px, w, h, ColorHint.GREEN);
        check(!hint.valid(), "Fundo todo verde devia invalidar a pista (cobertura > 85%).");
        check(hint.factor(new float[] {0.15f, 0.17f, 0.85f, 0.17f, 0.85f, 0.83f, 0.15f, 0.83f}) == 1.0,
                "Com a pista inválida o fator devia ser 1,0.");
    }

    /** O fator reforça quem se sobrepõe à cor e enfraquece quem não se sobrepõe — só ordena. */
    private static void verifyFactor() {
        int w = 200, h = 120;
        int[] px = new int[w * h];
        java.util.Arrays.fill(px, gray(150));
        for (int y = 20; y < 100; y++) {
            for (int x = 30; x < 170; x++) px[y * w + x] = rgb(30, 150, 70);
        }
        ColorHint hint = ColorHint.fromRgb(px, w, h, ColorHint.GREEN);
        check(hint.valid(), "O cartão verde devia dar pista válida para o fator.");
        float[] inside = {0.16f, 0.18f, 0.84f, 0.18f, 0.84f, 0.82f, 0.16f, 0.82f};
        float[] outside = {0.02f, 0.02f, 0.12f, 0.02f, 0.12f, 0.12f, 0.02f, 0.12f};
        float[] partial = {0.70f, 0.18f, 0.98f, 0.18f, 0.98f, 0.82f, 0.70f, 0.82f};
        float[] mostly = {0.05f, 0.18f, 0.75f, 0.18f, 0.75f, 0.82f, 0.05f, 0.82f};
        check(hint.factor(inside) == 1.50, "Candidato sobre a cor devia ganhar 1,50.");
        check(hint.factor(mostly) == 1.20, "Candidato quase todo sobre a cor devia ganhar 1,20.");
        check(hint.factor(outside) == 0.92, "Candidato fora da cor devia ficar com 0,92.");
        check(hint.factor(partial) == 1.0, "Candidato meio sobre a cor devia ficar com 1,0.");
    }

    /** A amostra RGB do NV21 devolve a cor certa, na rotação 0 e na 90. */
    private static void verifyPreviewHue() {
        int side = 360;
        // Verde (30,150,70) em YCbCr BT.601: Y 105, U 108, V 75.
        byte[] frame = nv21Solid(side, side, 105, 108, 75);
        PreviewHue hue = PreviewHue.read(frame, side, side, 0);
        check(hue != null && hue.width == side && hue.height == side, "A amostra devia ter 360×360.");
        int pixel = hue.pixels[180 * side + 180];
        check(closeTo(pixel, 30, 150, 70, 10), "O centro devia ser o verde do quadro ("
                + rgbString(pixel) + ").");
        // Rotação 90: o quadrado verde do canto superior esquerdo do quadro
        // vai para o canto superior direito da amostra endireitada.
        // Azul (30,60,140): Y 60, U 173, V 107.
        byte[] rotated = nv21Rect(side, side, 20, 20, 100, 100, 105, 108, 75, 60, 173, 107);
        PreviewHue hue90 = PreviewHue.read(rotated, side, side, 90);
        check(hue90 != null, "A amostra girada devia existir.");
        int topRight = hue90.pixels[60 * hue90.width + 300];
        int topLeft = hue90.pixels[60 * hue90.width + 60];
        check(closeTo(topRight, 30, 150, 70, 12), "Após girar 90°, o verde devia estar no alto à direita ("
                + rgbString(topRight) + ").");
        check(closeTo(topLeft, 30, 60, 140, 12), "Após girar 90°, o azul devia estar no alto à esquerda ("
                + rgbString(topLeft) + ").");
    }

    /**
     * Cartão verde contra um papel branco maior, sobre mesa cinza: sem a
     * pista, o papel vence pelo tamanho; com a pista verde, o cartão vence.
     * O cartão tem foto e texto (buracos na máscara) e o papel é maior em
     * área — a pista decide só pelo ranking, dentro da mesma passada.
     */
    private static void verifyGreenCardBeatsWhitePaper() {
        Scene scene = greenCardScene();
        int finalW = 480, finalH = 360;
        int[] fin = downsampleBox(scene.image, BASE_W, BASE_H, finalW, finalH);
        ColorHint hint = ColorHint.fromRgb(fin, finalW, finalH, ColorHint.GREEN);
        check(hint.valid(), "A cena devia dar pista verde válida no final.");
        DocumentEdges.PhotoContour withHint = DocumentEdges.detectPhoto(fin, finalW, finalH, hint);
        DocumentEdges.PhotoContour noHint = DocumentEdges.detectPhoto(fin, finalW, finalH);
        double errHint = withHint == null ? -1 : maxCornerError(withHint.points, scene.truth, finalW);
        double errNoHint = noHint == null ? -1 : maxCornerError(noHint.points, scene.truth, finalW);
        System.out.println("  cenário final: com pista erro=" + fmtErr(errHint)
                + " sem pista erro=" + fmtErr(errNoHint));
        System.out.println("    com pista=" + cornersString(withHint == null ? null : withHint.points)
                + " sem pista=" + cornersString(noHint == null ? null : noHint.points)
                + " gabarito=" + cornersString(scene.truth));
        check(withHint != null && errHint >= 0 && errHint < 5,
                "Com a pista verde, o final devia achar o cartão (erro " + fmtErr(errHint) + ").");
        check(noHint == null || errNoHint < 0 || errNoHint >= 5,
                "Sem a pista, o final não devia achar o cartão (erro " + fmtErr(errNoHint) + ").");
        // Ao vivo: a amostra real é a do PreviewLuma (média de bloco, lado
        // maior 360 px) — simular com a mesma grade e o mesmo filtro, não
        // com vizinho mais próximo em 200 px (que quantiza os cantos e
        // falseia a proporção desprojetada do cartão).
        int liveW = 360, liveH = 216;
        int[] live = downsampleBox(scene.image, BASE_W, BASE_H, liveW, liveH);
        ColorHint liveHint = ColorHint.fromRgb(live, liveW, liveH, ColorHint.GREEN);
        check(liveHint.valid(), "A cena devia dar pista verde válida ao vivo.");
        float[] liveWith = DocumentEdges.detect(live, liveW, liveH, false, liveHint);
        float[] liveWithout = DocumentEdges.detect(live, liveW, liveH);
        double liveErrHint = liveWith == null ? -1 : maxCornerError(liveWith, scene.truth, liveW);
        double liveErrNoHint = liveWithout == null ? -1 : maxCornerError(liveWithout, scene.truth, liveW);
        System.out.println("  cenário ao vivo: com pista erro=" + fmtErr(liveErrHint)
                + " sem pista erro=" + fmtErr(liveErrNoHint));
        check(liveWith != null && liveErrHint >= 0 && liveErrHint < 5,
                "Com a pista verde, o ao vivo devia achar o cartão (erro " + fmtErr(liveErrHint) + ").");
        check(liveWithout == null || liveErrNoHint < 0 || liveErrNoHint >= 5,
                "Sem a pista, o ao vivo não devia achar o cartão (erro " + fmtErr(liveErrNoHint) + ").");
    }

    // ------------------------------------------------------------------ cena

    private static final class Scene {
        final int[] image;
        final float[] truth;
        Scene(int[] image, float[] truth) { this.image = image; this.truth = truth; }
    }

    /** Mesa cinza 150; papel branco maior à esquerda; cartão verde inclinado à direita, com foto e texto. */
    private static Scene greenCardScene() {
        int[] px = new int[BASE_W * BASE_H];
        java.util.Arrays.fill(px, gray(150));
        addSpeckle(px, BASE_W, BASE_H, 2, 21);
        // Papel branco maior: x 0,05–0,42, y 0,06–0,46 (área ~14,8%).
        fillRect(px, BASE_W, BASE_H, 0.05f, 0.06f, 0.42f, 0.46f, gray(235));
        // Cartão verde: centro (0,63; 0,60), 0,34 × 0,356, 8° (área ~12,1%).
        // A proporção é a do cartão CIN (85,6×53,98 mm = 1,59) em pixels:
        // 0,34×600 = 204 px de largura, 204/1,59 = 128 px = 0,356 de altura.
        float[] card = tiltedRect(0.63f, 0.60f, 0.34f, 0.356f, 8);
        fillPolygon(px, BASE_W, BASE_H, card, rgb(30, 150, 70));
        // Foto branca e linhas de texto escuras dentro do cartão (só onde é cartão).
        fillRectInPolygon(px, BASE_W, BASE_H, card, 0.70f, 0.50f, 0.76f, 0.64f, gray(240));
        for (float y : new float[] {0.52f, 0.58f, 0.68f}) {
            fillRectInPolygon(px, BASE_W, BASE_H, card, 0.47f, y, 0.68f, y + 0.012f, gray(60));
        }
        addSpeckle(px, BASE_W, BASE_H, 2, 22);
        return new Scene(px, card);
    }

    // ------------------------------------------------------------- geometria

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

    private static void fillRect(int[] px, int w, int h, float x0, float y0, float x1, float y1, int color) {
        int ix0 = Math.max(0, (int) (x0 * w)), iy0 = Math.max(0, (int) (y0 * h));
        int ix1 = Math.min(w, (int) Math.ceil(x1 * w)), iy1 = Math.min(h, (int) Math.ceil(y1 * h));
        for (int y = iy0; y < iy1; y++) java.util.Arrays.fill(px, y * w + ix0, y * w + ix1, color);
    }

    private static void fillPolygon(int[] px, int w, int h, float[] poly, int color) {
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

    /** Retângulo pintado só onde cai dentro do polígono (foto/texto dentro do cartão). */
    private static void fillRectInPolygon(int[] px, int w, int h, float[] poly,
                                          float x0, float y0, float x1, float y1, int color) {
        int ix0 = Math.max(0, (int) (x0 * w)), iy0 = Math.max(0, (int) (y0 * h));
        int ix1 = Math.min(w, (int) Math.ceil(x1 * w)), iy1 = Math.min(h, (int) Math.ceil(y1 * h));
        for (int y = iy0; y < iy1; y++) {
            for (int x = ix0; x < ix1; x++) {
                if (inside((x + .5f) / w, (y + .5f) / h, poly)) px[y * w + x] = color;
            }
        }
    }

    private static void addSpeckle(int[] px, int w, int h, int amplitude, int seed) {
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

    private static double hashNoise(int x, int y, int seed) {
        int h = x * 374761393 + y * 668265263 + seed * 1442695041;
        h = (h ^ (h >> 13)) * 1274126177;
        h ^= h >> 16;
        return ((h & 0xffff) / 32767.5) - 1;
    }

    // ------------------------------------------------------------ reamostragem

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

    // ------------------------------------------------------------------- NV21

    /** Quadro NV21 sólido: Y uniforme e UV uniforme (V nos pares, U nos ímpares). */
    private static byte[] nv21Solid(int w, int h, int y, int u, int v) {
        byte[] frame = new byte[w * h * 3 / 2];
        java.util.Arrays.fill(frame, 0, w * h, (byte) y);
        for (int i = w * h; i < frame.length; i += 2) {
            frame[i] = (byte) v;
            frame[i + 1] = (byte) u;
        }
        return frame;
    }

    /** Quadro NV21 com um retângulo de uma cor sobre outra cor (YUV dados). */
    private static byte[] nv21Rect(int w, int h, int rx0, int ry0, int rx1, int ry1,
                                   int yIn, int uIn, int vIn, int yOut, int uOut, int vOut) {
        byte[] frame = new byte[w * h * 3 / 2];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean in = x >= rx0 && x < rx1 && y >= ry0 && y < ry1;
                frame[y * w + x] = (byte) (in ? yIn : yOut);
            }
        }
        for (int y = 0; y < h / 2; y++) {
            for (int x = 0; x < w / 2; x++) {
                boolean in = (2 * x) >= rx0 && (2 * x) < rx1 && (2 * y) >= ry0 && (2 * y) < ry1;
                int uv = w * h + y * w + x * 2;
                frame[uv] = (byte) (in ? vIn : vOut);
                frame[uv + 1] = (byte) (in ? uIn : uOut);
            }
        }
        return frame;
    }

    // ------------------------------------------------------------------- util

    /** Maior erro de canto, em % da largura, na melhor rotação cíclica (como a bateria). */
    private static double maxCornerError(float[] detected, float[] truth, int width) {
        if (detected == null) return -1;
        double worst = Double.MAX_VALUE;
        for (int shift = 0; shift < 4; shift++) {
            double rotationWorst = 0;
            for (int i = 0; i < 4; i++) {
                int j = (i + shift) % 4;
                double dx = (detected[2 * j] - truth[2 * i]) * width;
                double dy = (detected[2 * j + 1] - truth[2 * i + 1]) * width;
                rotationWorst = Math.max(rotationWorst, Math.hypot(dx, dy) / width * 100);
            }
            worst = Math.min(worst, rotationWorst);
        }
        return worst;
    }

    private static String cornersString(float[] points) {
        if (points == null) return "-";
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < 8; i++) {
            if (i > 0) out.append(i % 2 == 0 ? " " : ",");
            out.append(String.format(java.util.Locale.ROOT, "%.3f", points[i]));
        }
        return out.append("]").toString();
    }

    private static String fmtErr(double err) {
        return err < 0 ? "-" : String.format(java.util.Locale.ROOT, "%.1f%%", err);
    }

    private static String boxString(float[] box) {
        if (box == null) return "-";
        return String.format(java.util.Locale.ROOT, "[%.2f,%.2f,%.2f,%.2f]",
                box[0], box[1], box[2], box[3]);
    }

    private static boolean closeTo(int pixel, int r, int g, int b, int tol) {
        return Math.abs(((pixel >> 16) & 255) - r) <= tol
                && Math.abs(((pixel >> 8) & 255) - g) <= tol
                && Math.abs((pixel & 255) - b) <= tol;
    }

    private static String rgbString(int pixel) {
        return "(" + ((pixel >> 16) & 255) + "," + ((pixel >> 8) & 255) + "," + (pixel & 255) + ")";
    }

    private static int gray(int level) {
        return rgb(level, level, level);
    }

    private static int rgb(int r, int g, int b) {
        return 0xff000000 | (r & 255) << 16 | (g & 255) << 8 | (b & 255);
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
