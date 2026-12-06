package br.folha.scanner;

final class BookAnalysis {
    private BookAnalysis() {}

    /** Suggest a continuous dark gutter between lighter pages. */
    static float[] fold(int[] pixels, int width, int height) {
        if (width < 80 || height < 50) return null;
        int[] luma = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) luma[i] = PaperCleanup.luminance(pixels[i]);
        float[] best = null;
        double bestScore = 0;
        int spacing = Math.max(4, width / 27);
        int centerRadius = Math.max(1, width / 100);
        // Lombada: faixa e inclinação ampliadas (1.55, D9) — antes, só lombadas
        // quase verticais e centradas (24–76%, ±16 pp) eram encontradas; um livro
        // descentralizado ou girado nunca sugeria a divisão. A faixa agora é a
        // mesma dos SeekBars do diálogo (15–85%) e a inclinação chega a ±30 pp.
        // Os portões de suporte (≥14 de 19 linhas) e de escore (≥235) não mudam:
        // continuam barrando linhas escuras avulsas que não são lombada.
        for (int top = 15; top <= 85; top += 2) {
            for (int bottom = Math.max(15, top - 30); bottom <= Math.min(85, top + 30); bottom += 2) {
                int support = 0;
                double score = 0;
                for (int row = 0; row < 19; row++) {
                    double t = .08 + row * .84 / 18;
                    int y = (int)(t * height);
                    int x = (int)((top + (bottom - top) * t) * width / 100);
                    int middle = sample(luma, width, x, y, centerRadius);
                    int left = sample(luma, width, x - spacing, y, centerRadius);
                    int right = sample(luma, width, x + spacing, y, centerRadius);
                    int contrast = Math.min(left, right) - middle;
                    if (contrast >= 12) {
                        support++;
                        score += Math.min(contrast, 65);
                    }
                }
                if (support >= 14 && score > bestScore) {
                    bestScore = score;
                    best = new float[]{top / 100f, bottom / 100f};
                }
            }
        }
        return bestScore >= 235 ? best : null;
    }

    private static int sample(int[] luma, int width, int x, int y, int radius) {
        int sum = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -radius; dx <= radius; dx++) sum += luma[(y + dy) * width + x + dx];
        }
        return sum / (3 * (2 * radius + 1));
    }

    /** Estimate a gentle page bow by aligning repeated horizontal lines of dark ink. */
    static BookCurve curve(int[] pixels, int width, int height) {
        if (width < 65 || height < 90) return BookCurve.FLAT;
        int[] luma = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) luma[i] = PaperCleanup.luminance(pixels[i]);
        int[] ink = new int[luma.length];
        int marginX = width / 12, marginY = Math.max(3, height / 14);
        int gap = Math.max(2, Math.min(6, height / 65));
        int[] bands = new int[4];
        for (int y = marginY; y < height - marginY; y++) {
            for (int x = marginX; x < width - marginX; x++) {
                int p = y * width + x;
                int contrast = (luma[p - gap * width] + luma[p + gap * width]) / 2 - luma[p];
                if (contrast > 22 && luma[p] < 190) {
                    ink[p] = Math.min(96, contrast);
                    bands[y * 4 / height]++;
                }
            }
        }
        int supportedBands = 0;
        for (int count : bands) if (count >= width / 3) supportedBands++;
        if (supportedBands < 3) return BookCurve.FLAT;

        double flat = alignment(ink, width, height, marginX, marginY, 0);
        double highest = flat;
        float best = 0;
        for (int step = -10; step <= 10; step++) {
            if (step == 0) continue;
            float amplitude = step * .009f;
            double score = alignment(ink, width, height, marginX, marginY, amplitude);
            if (score > highest) {
                highest = score;
                best = amplitude;
            }
        }
        return Math.abs(best) >= .017f && highest > flat * 1.22
                ? new BookCurve(false, best, best) : BookCurve.FLAT;
    }

    private static double alignment(int[] ink, int width, int height, int marginX, int marginY, float amplitude) {
        int[] profile = new int[height + 2 * marginY];
        for (int x = marginX; x < width - marginX; x++) {
            float u = x / (float)(width - 1);
            int shift = Math.round(4 * u * (1 - u) * amplitude * height);
            for (int y = marginY; y < height - marginY; y++) {
                int row = Math.max(0, Math.min(profile.length - 1, marginY + y - shift));
                profile[row] += ink[y * width + x];
            }
        }
        double score = 0;
        for (int row = 1; row < profile.length; row++) {
            double edge = profile[row] - profile[row - 1];
            score += edge * edge;
        }
        return score;
    }
}
