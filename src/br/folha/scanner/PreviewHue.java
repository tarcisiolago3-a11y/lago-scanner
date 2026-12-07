package br.folha.scanner;

/**
 * Amostra RGB de um quadro NV21, na mesma grade e rotação de
 * {@link PreviewLuma#read} (lado maior ~360 px), para a pista de cor
 * (1.60, {@link ColorHint}). A luma não tem matiz e o sinal cromático
 * ({@link PreviewLuma#readChroma}) só mede a força da cor, sem dizer
 * qual é — por isso o ao vivo precisa desta amostra.
 *
 * <p>A conversão YUV→RGB é BT.601 em ponto fixo (1,402 ≈ 359/256;
 * 0,344 ≈ 88/256; 0,714 ≈ 183/256; 1,772 ≈ 454/256). A amostragem é a
 * mesma de PreviewLuma: média 3×3 do Y ao redor do centro do bloco e
 * média 2×2 do UV nos centros dos quadrantes do bloco (o plano UV já é
 * metade da resolução), para a máscara de cor ficar na mesma grade da
 * detecção ao vivo.
 *
 * <p>Classe pura, sem nada de Android: dá para testar em JVM.
 */
final class PreviewHue {
    final int[] pixels;
    final int width, height;

    private PreviewHue(int width, int height) {
        this.width = width;
        this.height = height;
        pixels = new int[width * height];
    }

    /** Amostra RGB do quadro NV21, endireitada; null sem o plano UV completo. */
    static PreviewHue read(byte[] frame, int rawWidth, int rawHeight, int rotation) {
        if (frame == null || rawWidth <= 0 || rawHeight <= 0
                || frame.length < rawWidth * rawHeight * 3 / 2) return null;
        boolean sideways = rotation == 90 || rotation == 270;
        int orientedWidth = sideways ? rawHeight : rawWidth;
        int orientedHeight = sideways ? rawWidth : rawHeight;
        float scale = Math.min(1, PreviewLuma.MAX_SIDE / (float) Math.max(orientedWidth, orientedHeight));
        PreviewHue sample = new PreviewHue(Math.max(1, Math.round(orientedWidth * scale)),
                Math.max(1, Math.round(orientedHeight * scale)));
        double blockWidth = orientedWidth / (double) sample.width;
        double blockHeight = orientedHeight / (double) sample.height;
        double[] yOffsets = new double[] {-1.0 / 3, 0, 1.0 / 3};
        double[] uvOffsets = new double[] {-0.25, 0.25};
        for (int y = 0; y < sample.height; y++) {
            double centerY = (y + 0.5) * blockHeight;
            for (int x = 0; x < sample.width; x++) {
                double centerX = (x + 0.5) * blockWidth;
                int ySum = 0, yCount = 0, uSum = 0, vSum = 0, uvCount = 0;
                for (double dy : yOffsets) {
                    int uprightY = clamp((int) Math.round(centerY + dy * blockHeight - 0.5),
                            0, orientedHeight - 1);
                    for (double dx : yOffsets) {
                        int uprightX = clamp((int) Math.round(centerX + dx * blockWidth - 0.5),
                                0, orientedWidth - 1);
                        int rawX = uprightX, rawY = uprightY;
                        switch (rotation) {
                            case 90: rawX = uprightY; rawY = rawHeight - 1 - uprightX; break;
                            case 180: rawX = rawWidth - 1 - uprightX; rawY = rawHeight - 1 - uprightY; break;
                            case 270: rawX = rawWidth - 1 - uprightY; rawY = uprightX; break;
                            default: break;
                        }
                        ySum += frame[rawY * rawWidth + rawX] & 255;
                        yCount++;
                    }
                }
                for (double dy : uvOffsets) {
                    int uprightY = clamp((int) Math.round(centerY + dy * blockHeight - 0.5),
                            0, orientedHeight - 1);
                    for (double dx : uvOffsets) {
                        int uprightX = clamp((int) Math.round(centerX + dx * blockWidth - 0.5),
                                0, orientedWidth - 1);
                        int rawX = uprightX, rawY = uprightY;
                        switch (rotation) {
                            case 90: rawX = uprightY; rawY = rawHeight - 1 - uprightX; break;
                            case 180: rawX = rawWidth - 1 - uprightX; rawY = rawHeight - 1 - uprightY; break;
                            case 270: rawX = rawWidth - 1 - uprightY; rawY = uprightX; break;
                            default: break;
                        }
                        int uvOffset = rawWidth * rawHeight + (rawY / 2) * rawWidth + (rawX / 2) * 2;
                        if (uvOffset < 0 || uvOffset + 1 >= frame.length) continue;
                        vSum += frame[uvOffset] & 255;
                        uSum += frame[uvOffset + 1] & 255;
                        uvCount++;
                    }
                }
                int yy = yCount == 0 ? 0 : ySum / yCount;
                int u = (uvCount == 0 ? 128 : uSum / uvCount) - 128;
                int v = (uvCount == 0 ? 128 : vSum / uvCount) - 128;
                int red = clamp(yy + ((359 * v) >> 8));
                int green = clamp(yy - ((88 * u + 183 * v) >> 8));
                int blue = clamp(yy + ((454 * u) >> 8));
                sample.pixels[y * sample.width + x] = 0xff000000 | red << 16 | green << 8 | blue;
            }
        }
        return sample;
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }
}
