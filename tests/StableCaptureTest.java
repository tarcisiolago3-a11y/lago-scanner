package br.folha.scanner;

/**
 * Carência de ausência do StableCapture (1.55, D5): um único quadro sem
 * detecção não apaga mais a âncora nem reinicia o temporizador de 1 s —
 * a carência de 550 ms, que só valia depois da captura, agora vale também
 * antes dela. Só uma ausência contínua de 550 ms apaga a âncora.
 */
public final class StableCaptureTest {
    private static final float[] CORNERS = {0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f};

    public static void main(String[] args) {
        verifySingleNullFrameKeepsAnchor();
        verifySustainedAbsenceClearsAnchor();
        verifyCaptureCycleStillWorks();
        System.out.println("StableCapture: quadro nulo isolado mantém a âncora; ausência longa apaga; ciclo passou.");
    }

    /** Um quadro nulo no meio da espera não reinicia o 1 s de estabilidade. */
    private static void verifySingleNullFrameKeepsAnchor() {
        StableCapture capture = new StableCapture();
        check(!capture.ready(CORNERS, 0, true), "1º quadro ancora, não dispara.");
        check(!capture.ready(CORNERS, 500, true), "500 ms ainda não disparam.");
        check(!capture.ready(null, 600, true), "quadro nulo não dispara.");
        check(capture.ready(CORNERS, 1100, true),
                "Após o quadro nulo isolado, 1100 ms sobre a mesma âncora deviam disparar (D5).");
    }

    /** Ausência contínua de 550 ms apaga a âncora e recomeça a contagem. */
    private static void verifySustainedAbsenceClearsAnchor() {
        StableCapture capture = new StableCapture();
        check(!capture.ready(CORNERS, 0, true), "1º quadro ancora, não dispara.");
        check(!capture.ready(null, 100, true), "ausência curta não dispara.");
        check(!capture.ready(null, 700, true), "600 ms de ausência apagam a âncora.");
        check(!capture.ready(CORNERS, 800, true),
                "Após a ausência longa, a folha re-ancora e não dispara de imediato.");
        check(capture.ready(CORNERS, 1900, true),
                "1100 ms sobre a nova âncora deviam disparar.");
    }

    /** O ciclo fotografar → trava → nova posição → disparar continua valendo. */
    private static void verifyCaptureCycleStillWorks() {
        StableCapture capture = new StableCapture();
        check(!capture.ready(CORNERS, 0, true), "1º quadro ancora.");
        check(capture.ready(CORNERS, 1100, true), "1100 ms disparam a 1ª foto.");
        check(!capture.ready(CORNERS, 1200, true), "Após fotografar, a mesma posição não dispara de novo.");
        float[] moved = {0.35f, 0.2f, 0.9f, 0.2f, 0.9f, 0.8f, 0.35f, 0.8f};
        check(!capture.ready(moved, 1300, true), "Nova posição re-ancora, não dispara.");
        check(capture.ready(moved, 2400, true), "1100 ms sobre a nova âncora disparam a 2ª foto.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
