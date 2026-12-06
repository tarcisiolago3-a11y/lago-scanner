package br.folha.scanner;

/**
 * A small, upright copy of one plane of an NV21 preview frame.
 *
 * <p>1.49 (P1): o lado maior vai a ~360 px (era 200 px) e a amostragem é por
 * média de bloco (3&times;3 ao redor do centro do retângulo-fonte) em vez de
 * ponto mais próximo, para não transformar ruído do sensor e linhas finas
 * impressas em falsas bordas. A correção de rotação (90/180/270) é a mesma
 * de antes. O throttle de 190 ms em {@code LiveScanActivity.frame()} não muda.
 *
 * <p>1.49 (P2): {@link #readChroma} devolve o sinal cromático do mesmo buffer
 * NV21, na mesma grade e rotação da amostra de luma, para o fallback
 * cromático ao vivo — o mesmo fallback que {@code DocumentEdges.detectPhoto}
 * já faz no caminho final. O plano VU intercalado fica após os
 * {@code w*h} bytes Y: V nos offsets pares, U nos ímpares. Croma por pixel
 * {@code = min(255, |U-128| + |V-128|)}, com média 2&times;2.
 */
final class PreviewLuma {
    /** Teto do lado maior da amostra (P1). */
    static final int MAX_SIDE = 360;

    final int[] pixels;
    final int width, height;

    private PreviewLuma(int width, int height) {
        this.width = width;
        this.height = height;
        pixels = new int[width * height];
    }

    /** Amostra de luminância (plano Y) do quadro NV21, endireitada. */
    static PreviewLuma read(byte[] frame, int rawWidth, int rawHeight, int rotation) {
        return readSignal(frame, rawWidth, rawHeight, rotation, false);
    }

    /**
     * Sinal cromático do mesmo quadro NV21, guardado como cinza na mesma
     * grade e rotação de {@link #read}. Funciona como entrada de
     * {@code DocumentEdges.detect} porque {@code edgeSignal} de um cinza
     * devolve o próprio valor. Null se o buffer não tiver o plano UV
     * completo. Só para o fallback (P2): a luma continua sendo a primeira
     * tentativa.
     */
    static PreviewLuma readChroma(byte[] frame, int rawWidth, int rawHeight, int rotation) {
        if (frame == null || rawWidth <= 0 || rawHeight <= 0
                || frame.length < rawWidth * rawHeight * 3 / 2) return null;
        return readSignal(frame, rawWidth, rawHeight, rotation, true);
    }

    private static PreviewLuma readSignal(byte[] frame, int rawWidth, int rawHeight,
                                          int rotation, boolean chroma) {
        if (frame == null || rawWidth <= 0 || rawHeight <= 0
                || frame.length < rawWidth * rawHeight) return null;
        boolean sideways = rotation == 90 || rotation == 270;
        int orientedWidth = sideways ? rawHeight : rawWidth;
        int orientedHeight = sideways ? rawWidth : rawHeight;
        float scale = Math.min(1, MAX_SIDE / (float) Math.max(orientedWidth, orientedHeight));
        PreviewLuma sample = new PreviewLuma(Math.max(1, Math.round(orientedWidth * scale)),
                Math.max(1, Math.round(orientedHeight * scale)));
        // Tamanho do retângulo-fonte de cada pixel de saída, em coordenadas endireitadas.
        double blockWidth = orientedWidth / (double) sample.width;
        double blockHeight = orientedHeight / (double) sample.height;
        // Luma: média 3x3 ao redor do centro do bloco. Croma: média 2x2 nos
        // centros dos quadrantes do bloco (o plano UV já é metade da resolução).
        double[] offsets = chroma
                ? new double[] {-0.25, 0.25}
                : new double[] {-1.0 / 3, 0, 1.0 / 3};
        for (int y = 0; y < sample.height; y++) {
            double centerY = (y + 0.5) * blockHeight;
            for (int x = 0; x < sample.width; x++) {
                double centerX = (x + 0.5) * blockWidth;
                int sum = 0, count = 0;
                for (double dy : offsets) {
                    int uprightY = clamp((int) Math.round(centerY + dy * blockHeight - 0.5),
                            0, orientedHeight - 1);
                    for (double dx : offsets) {
                        int uprightX = clamp((int) Math.round(centerX + dx * blockWidth - 0.5),
                                0, orientedWidth - 1);
                        int rawX = uprightX, rawY = uprightY;
                        switch (rotation) {
                            case 90: rawX = uprightY; rawY = rawHeight - 1 - uprightX; break;
                            case 180: rawX = rawWidth - 1 - uprightX; rawY = rawHeight - 1 - uprightY; break;
                            case 270: rawX = rawWidth - 1 - uprightY; rawY = uprightX; break;
                            default: break;
                        }
                        sum += chroma ? chromaAt(frame, rawWidth, rawHeight, rawX, rawY)
                                : frame[rawY * rawWidth + rawX] & 255;
                        count++;
                    }
                }
                int value = sum / count;
                sample.pixels[y * sample.width + x] = 0xff000000 | value * 0x010101;
            }
        }
        return sample;
    }

    /** Croma de um pixel Y do quadro NV21: |U-128| + |V-128|, limitado a 255. */
    private static int chromaAt(byte[] frame, int rawWidth, int rawHeight, int rawX, int rawY) {
        int uvOffset = rawWidth * rawHeight + (rawY / 2) * rawWidth + (rawX / 2) * 2;
        if (uvOffset < 0 || uvOffset + 1 >= frame.length) return 0;
        int v = frame[uvOffset] & 255;
        int u = frame[uvOffset + 1] & 255;
        return Math.min(255, Math.abs(u - 128) + Math.abs(v - 128));
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }
}
