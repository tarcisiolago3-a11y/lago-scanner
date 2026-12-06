package br.folha.scanner;

import java.util.Arrays;

/**
 * Refina os quatro cantos de uma página em uma imagem de luminância de resolução maior.
 * A detecção inicial roda em ~360 px ao vivo e ~480 px no recorte final; aqui cada lado
 * é medido com precisão de subpixel,
 * ajustado por uma reta robusta (inclinação e posição) e os cantos são recalculados
 * pela interseção das retas. Se algo parecer inconsistente, os cantos originais são mantidos.
 */
final class CornerRefiner {
    private static final int SAMPLES = 36;

    private CornerRefiner() {}

    /** @param corners oito valores normalizados (x, y de cada canto, sentido horário a partir do superior esquerdo). */
    static float[] refine(int[] luma, int width, int height, float[] corners) {
        if (!PageGeometry.validCrop(corners) || width < 64 || height < 64 || luma.length < width * height) return corners;
        double[] p = new double[8];
        for (int i = 0; i < 8; i += 2) {
            p[i] = corners[i] * width;
            p[i + 1] = corners[i + 1] * height;
        }
        double reach = 0.008 * Math.max(width, height) + 3;
        double[][] lines = new double[4][];
        for (int i = 0; i < 4; i++) {
            int a = i * 2, b = ((i + 1) % 4) * 2;
            lines[i] = fitEdge(luma, width, height, p[a], p[a + 1], p[b], p[b + 1], reach);
        }
        double[] result = new double[8];
        for (int i = 0; i < 4; i++) {
            double[] before = lines[(i + 3) % 4], after = lines[i];
            double[] point = intersect(before, after);
            double ox = p[i * 2], oy = p[i * 2 + 1];
            if (point == null || Math.hypot(point[0] - ox, point[1] - oy) > reach * 2.5) point = new double[] {ox, oy};
            result[i * 2] = Math.max(0, Math.min(width, point[0]));
            result[i * 2 + 1] = Math.max(0, Math.min(height, point[1]));
        }
        float[] refined = new float[8];
        for (int i = 0; i < 8; i += 2) {
            refined[i] = (float) (result[i] / width);
            refined[i + 1] = (float) (result[i + 1] / height);
        }
        return PageGeometry.validCrop(refined) ? refined : corners;
    }

    /** Devolve uma reta {x0, y0, dx, dy}: ponto e direção unitária. */
    private static double[] fitEdge(int[] luma, int width, int height,
                                    double ax, double ay, double bx, double by, double reach) {
        double length = Math.hypot(bx - ax, by - ay);
        double dx = (bx - ax) / length, dy = (by - ay) / length;
        double nx = dy, ny = -dx; // normal para fora (cantos em sentido horário, y para baixo)
        double[] t = new double[SAMPLES], s = new double[SAMPLES], w = new double[SAMPLES];
        double[] responses = new double[SAMPLES];
        int[] signs = new int[SAMPLES];
        int count = 0;
        double signWeight = 0;
        for (int k = 0; k < SAMPLES; k++) {
            double u = 0.10 + 0.80 * k / (SAMPLES - 1);
            double cx = ax + (bx - ax) * u, cy = ay + (by - ay) * u;
            double bestScore = 0, bestShift = 0;
            double falloff = 2.0 + reach * .16;
            double[] profile = new double[(int) Math.round(reach * 4) + 1];
            for (int i = 0; i < profile.length; i++) {
                double shift = -reach + i * 0.5;
                profile[i] = gradient(luma, width, height, cx, cy, dx, dy, nx, ny, shift);
                // The coarse contour already found the page edge. Favor its vicinity
                // over a stronger printed line or a shadow farther inside the page.
                double distance = shift / falloff;
                double score = Math.abs(profile[i]) / (1 + distance * distance);
                if (score > bestScore) { bestScore = score; bestShift = shift; }
            }
            if (bestScore < 5) continue;
            int index = (int) Math.round((bestShift + reach) / 0.5);
            double best = profile[index];
            double offset = bestShift;
            if (index > 0 && index < profile.length - 1) {
                double l = Math.abs(profile[index - 1]), c = Math.abs(profile[index]), r = Math.abs(profile[index + 1]);
                double denominator = l - 2 * c + r;
                if (Math.abs(denominator) > 1e-9) offset += 0.5 * 0.5 * (l - r) / denominator;
            }
            t[count] = u * length;
            s[count] = offset;
            w[count] = Math.abs(best);
            signs[count] = best > 0 ? 1 : -1;
            signWeight += best > 0 ? w[count] : -w[count];
            count++;
        }
        double[] fallback = {ax, ay, dx, dy};
        if (count < 10) return fallback;
        int polarity = signWeight >= 0 ? 1 : -1;
        int kept = 0;
        for (int i = 0; i < count; i++) {
            if (signs[i] != polarity) continue;
            t[kept] = t[i]; s[kept] = s[i]; w[kept] = w[i];
            kept++;
        }
        if (kept < 10) return fallback;
        boolean[] use = new boolean[kept];
        Arrays.fill(use, true);
        double a = 0, b = 0;
        for (int round = 0; round < 5; round++) {
            double sw = 0, st = 0, ss = 0, stt = 0, sts = 0;
            int used = 0;
            for (int i = 0; i < kept; i++) {
                if (!use[i]) continue;
                sw += w[i]; st += w[i] * t[i]; ss += w[i] * s[i];
                stt += w[i] * t[i] * t[i]; sts += w[i] * t[i] * s[i];
                used++;
            }
            if (used < 8) return fallback;
            double det = sw * stt - st * st;
            if (Math.abs(det) < 1e-9) return fallback;
            b = (sw * sts - st * ss) / det;
            a = (ss - b * st) / sw;
            double[] residual = new double[kept];
            int n = 0;
            for (int i = 0; i < kept; i++) {
                residual[i] = Math.abs(s[i] - (a + b * t[i]));
                if (use[i]) n++;
            }
            double[] sorted = new double[n];
            int j = 0;
            for (int i = 0; i < kept; i++) if (use[i]) sorted[j++] = residual[i];
            Arrays.sort(sorted);
            double mad = sorted[n / 2];
            double limit = Math.max(0.8, 3.0 * 1.4826 * mad);
            boolean changed = false;
            for (int i = 0; i < kept; i++) {
                boolean keep = residual[i] <= limit;
                if (keep != use[i]) { use[i] = keep; changed = true; }
            }
            if (!changed) break;
        }
        int inliers = 0;
        for (boolean flag : use) if (flag) inliers++;
        if (inliers < Math.max(8, SAMPLES / 4) || Math.abs(b) > 0.12) return fallback;
        // Reta ajustada: posição ao longo da borda t com deslocamento a + b t na direção da normal.
        double x0 = ax + nx * a, y0 = ay + ny * a;
        double ux = dx + nx * b, uy = dy + ny * b;
        double norm = Math.hypot(ux, uy);
        return new double[] {x0, y0, ux / norm, uy / norm};
    }

    private static double[] intersect(double[] first, double[] second) {
        double determinant = first[2] * second[3] - first[3] * second[2];
        if (Math.abs(determinant) < 0.22) return null;
        double rx = second[0] - first[0], ry = second[1] - first[1];
        double along = (rx * second[3] - ry * second[2]) / determinant;
        return new double[] {first[0] + first[2] * along, first[1] + first[3] * along};
    }

    /** Diferença de brilho através da borda, com média em três posições ao longo dela. */
    private static double gradient(int[] luma, int width, int height, double cx, double cy,
                                   double dx, double dy, double nx, double ny, double shift) {
        double total = 0;
        int n = 0;
        for (int k = -1; k <= 1; k++) {
            double x = cx + dx * 2 * k + nx * shift, y = cy + dy * 2 * k + ny * shift;
            double outer = sample(luma, width, height, x + nx * 1.5, y + ny * 1.5);
            double inner = sample(luma, width, height, x - nx * 1.5, y - ny * 1.5);
            if (Double.isNaN(outer) || Double.isNaN(inner)) continue;
            total += outer - inner;
            n++;
        }
        return n == 0 ? 0 : total / n;
    }

    /** Interpolação bilinear; o centro do pixel i fica em i + 0,5. */
    private static double sample(int[] luma, int width, int height, double x, double y) {
        double fx = x - 0.5, fy = y - 0.5;
        int ix = (int) Math.floor(fx), iy = (int) Math.floor(fy);
        if (ix < 0 || iy < 0 || ix + 1 >= width || iy + 1 >= height) return Double.NaN;
        double tx = fx - ix, ty = fy - iy;
        int i = iy * width + ix;
        double top = luma[i] * (1 - tx) + luma[i + 1] * tx;
        double bottom = luma[i + width] * (1 - tx) + luma[i + width + 1] * tx;
        return top * (1 - ty) + bottom * ty;
    }
}
