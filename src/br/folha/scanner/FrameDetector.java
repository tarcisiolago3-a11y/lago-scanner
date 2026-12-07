package br.folha.scanner;

/**
 * Detecção de um quadro ao vivo (1.55, C1). Lógica pura, sem nada de
 * Android além do Log, para poder ser testada em JVM
 * ({@code FrameDetectionTest}).
 *
 * <p>A cadeia é a mesma do {@code LiveScanActivity.frame()}:
 * <ol>
 *   <li>primeiro refina perto da posição anterior
 *       ({@code LiveTracker.track} — 1.49, P7); só busca do zero (flood
 *       fill) se o rastreador não verificar o contorno;</li>
 *   <li>se a luma não achar, tenta o sinal cromático do mesmo quadro
 *       (1.49, P2);</li>
 *   <li>se nada achar, segunda passada com portões relaxados (1.49, P5).</li>
 * </ol>
 * Nunca lança: uma exceção em qualquer etapa ({@code LiveTracker.track},
 * {@code DocumentEdges.detect} ou o acesso ao sinal) vira null e é
 * registrada no log. Antes, a exceção matava a thread do detector e o
 * {@code analyzing} da Activity ficava true para sempre — o {@code frame()}
 * retornava cedo em todos os quadros seguintes e a detecção travava até
 * reabrir a câmera. O {@code analyzing} em si volta a false no
 * {@code runOnUiThread} do frame(), antes de qualquer retorno.
 */
final class FrameDetector {
    private FrameDetector() {}

    /** Roda a cadeia de detecção de um quadro; null = nada detectado (ou falha — ver acima). */
    static float[] detect(PreviewLuma sample, PreviewLuma chroma, float[] previous) {
        return detect(sample, chroma, previous, null);
    }

    /**
     * Variante com pista de cor (1.60): {@code hint} null = sem pista
     * (comportamento atual). A pista vale nas três tentativas (luma, croma
     * e relaxada); o rastreador não a usa, porque ele só verifica a posição
     * anterior.
     */
    static float[] detect(PreviewLuma sample, PreviewLuma chroma, float[] previous, ColorHint hint) {
        try {
            float[] result = null;
            // 1.49 (P7): primeiro refina perto da posição anterior; só busca do
            // zero (flood fill) se o rastreador não verificar o contorno.
            if (previous != null) {
                result = LiveTracker.track(sample.pixels, sample.width, sample.height, previous);
            }
            if (result == null) {
                result = DocumentEdges.detect(sample.pixels, sample.width, sample.height, false, hint);
            }
            if (result == null && chroma != null) {
                // 1.49 (P2): fallback cromático, só quando a luma falha — igual
                // ao caminho final (detectPhoto). O sinal cromático guardado
                // como cinza funciona porque edgeSignal de um cinza devolve o
                // próprio valor.
                result = DocumentEdges.detect(chroma.pixels, chroma.width, chroma.height, false, hint);
            }
            if (result == null) {
                // 1.49 (P5): segunda passada com portões relaxados (área mínima
                // 3%, borda 80%, lado mínimo 10%) — encontra página pequena que
                // a busca normal rejeita. Só roda quando luma e croma falham.
                result = DocumentEdges.detect(sample.pixels, sample.width, sample.height, true, hint);
            }
            return result;
        } catch (RuntimeException exception) {
            android.util.Log.e("Folha", "Falha na detecção do quadro", exception);
            return null;
        }
    }
}
