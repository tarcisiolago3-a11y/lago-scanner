package br.folha.scanner;

/**
 * Cadeia de detecção de um quadro (1.55, C1): nenhuma etapa pode lançar —
 * uma exceção em LiveTracker.track, DocumentEdges.detect ou no acesso ao
 * sinal vira null registrado no log, em vez de matar a thread do detector
 * e travar o analyzing para sempre. Amostra nula, quadro vazio, página
 * clara na luma e página só no croma (fallback) são os quatro caminhos.
 */
public final class FrameDetectionTest {
    private static final int SIDE = 360;

    public static void main(String[] args) {
        verifyNullSampleReturnsNull();
        verifyBlankFrameReturnsNull();
        verifyClearPageIsDetected();
        verifyChromaFallbackDetects();
        System.out.println("FrameDetector: nulo, vazio, página na luma e fallback cromático passaram.");
    }

    /** Amostra nula (o gatilho do C1): NPE dentro da cadeia vira null, sem lançar. */
    private static void verifyNullSampleReturnsNull() {
        float[] result = FrameDetector.detect(null, null, null);
        check(result == null, "Amostra nula devia devolver null, sem lançar.");
    }

    private static void verifyBlankFrameReturnsNull() {
        PreviewLuma sample = lumaFrame(128, null);
        check(FrameDetector.detect(sample, null, null) == null, "Quadro vazio não tem página.");
    }

    /** Página clara sobre fundo escuro: a cadeia acha os cantos. */
    private static void verifyClearPageIsDetected() {
        PreviewLuma sample = lumaFrame(80, new int[]{60, 50, 300, 310});
        float[] result = FrameDetector.detect(sample, null, null);
        check(result != null, "Página clara devia ser detectada.");
        float[] truth = {60f / SIDE, 50f / SIDE, 300f / SIDE, 50f / SIDE,
                300f / SIDE, 310f / SIDE, 60f / SIDE, 310f / SIDE};
        check(maxDeviation(result, truth) < 0.08f,
                "Cantos detectados deviam ficar perto da página (desvio " + maxDeviation(result, truth) + ").");
    }

    /** Página invisível na luma (mesmo cinza que o fundo) e visível só no
     * croma: o fallback cromático acha (1.49, P2, preservado pelo C1). */
    private static void verifyChromaFallbackDetects() {
        byte[] frame = new byte[SIDE * SIDE * 3 / 2];
        for (int i = 0; i < SIDE * SIDE; i++) frame[i] = (byte) 134; // luma uniforme
        for (int i = SIDE * SIDE; i < frame.length; i++) frame[i] = (byte) 128; // UV neutro
        int uvBase = SIDE * SIDE;
        for (int y = 50; y < 310; y++) {
            for (int x = 60; x < 300; x += 2) {
                int uv = uvBase + (y / 2) * SIDE + x;
                frame[uv] = (byte) 200; // V saturado dentro da página
                frame[uv + 1] = (byte) 60; // U saturado dentro da página
            }
        }
        PreviewLuma luma = PreviewLuma.read(frame, SIDE, SIDE, 0);
        PreviewLuma chroma = PreviewLuma.readChroma(frame, SIDE, SIDE, 0);
        check(chroma != null, "O quadro de teste devia ter plano cromático.");
        float[] result = FrameDetector.detect(luma, chroma, null);
        check(result != null, "Página só no croma devia ser detectada pelo fallback.");
    }

    /** Quadro NV21: Y com fundo cinza e retângulo claro opcional; UV neutro. */
    private static PreviewLuma lumaFrame(int background, int[] rect) {
        byte[] frame = new byte[SIDE * SIDE * 3 / 2];
        for (int i = 0; i < SIDE * SIDE; i++) frame[i] = (byte) background;
        for (int i = SIDE * SIDE; i < frame.length; i++) frame[i] = (byte) 128;
        if (rect != null) {
            for (int y = rect[1]; y < rect[3]; y++) {
                for (int x = rect[0]; x < rect[2]; x++) frame[y * SIDE + x] = (byte) 235;
            }
        }
        return PreviewLuma.read(frame, SIDE, SIDE, 0);
    }

    private static float maxDeviation(float[] a, float[] b) {
        float worst = 0;
        for (int i = 0; i < 8; i++) worst = Math.max(worst, Math.abs(a[i] - b[i]));
        return worst;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
