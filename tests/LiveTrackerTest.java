package br.folha.scanner;

import java.util.Arrays;

/**
 * 1.49 (P7): o rastreador segura o quadrilátero certo com deriva pequena e
 * ignora um distrator; sem folha ou com salto grande, devolve null para a
 * busca completa assumir.
 */
public final class LiveTrackerTest {
    private static final int WIDTH = 360, HEIGHT = 270;
    private static final float[] TRUE = {60f / WIDTH, 40f / HEIGHT, 300f / WIDTH, 40f / HEIGHT,
            300f / WIDTH, 230f / HEIGHT, 60f / WIDTH, 230f / HEIGHT};

    public static void main(String[] args) {
        verifyTracksSmallDrift();
        verifySequenceWithDrift();
        verifyIgnoresDistractor();
        verifyVanishedReturnsNull();
        verifyFarJumpReturnsNull();
        verifyGhostFrameReturnsNull();
        verifyLightTablePageStillTracked();
        System.out.println("LiveTracker: deriva, sequência, distrator, sumiço, salto, fantasma e mesa clara passaram.");
    }

    private static void verifyTracksSmallDrift() {
        int[] pixels = pageImage(60, 40, 300, 230, 235, 90);
        float[] previous = shifted(TRUE, 3f / WIDTH, 2f / HEIGHT);
        float[] tracked = LiveTracker.track(pixels, WIDTH, HEIGHT, previous);
        assertTrue(tracked != null, "Rastreador devia refinar perto da posição anterior.");
        assertTrue(maxError(tracked, TRUE) < 0.01f,
                "Rastreador devia voltar para a borda real, erro " + maxError(tracked, TRUE));
    }

    private static void verifySequenceWithDrift() {
        float[] previous = shifted(TRUE, 3f / WIDTH, 2f / HEIGHT);
        for (int step = 0; step < 5; step++) {
            int left = 60 + step, right = 300 + step;
            int[] pixels = pageImage(left, 40, right, 230, 235, 90);
            float[] expected = {left / (float) WIDTH, 40f / HEIGHT, right / (float) WIDTH, 40f / HEIGHT,
                    right / (float) WIDTH, 230f / HEIGHT, left / (float) WIDTH, 230f / HEIGHT};
            float[] tracked = LiveTracker.track(pixels, WIDTH, HEIGHT, previous);
            assertTrue(tracked != null, "Rastreador perdeu a folha no passo " + step + " da deriva.");
            assertTrue(maxError(tracked, expected) < 0.01f,
                    "Deriva de 1 px por quadro devia ser acompanhada no passo " + step
                            + ", erro " + maxError(tracked, expected));
            previous = tracked;
        }
    }

    private static void verifyIgnoresDistractor() {
        // Segunda folha menor e MAIS clara que a verdadeira, em outro lugar.
        int[] pixels = pageImage(60, 40, 300, 230, 235, 90);
        paintRect(pixels, 5, 100, 55, 200, 250);
        float[] previous = shifted(TRUE, 3f / WIDTH, 2f / HEIGHT);
        float[] tracked = LiveTracker.track(pixels, WIDTH, HEIGHT, previous);
        assertTrue(tracked != null, "Rastreador devia manter a folha com um distrator no quadro.");
        assertTrue(maxError(tracked, TRUE) < 0.01f,
                "Rastreador trocou a folha pelo distrator, erro " + maxError(tracked, TRUE));
    }

    private static void verifyVanishedReturnsNull() {
        int[] pixels = new int[WIDTH * HEIGHT];
        Arrays.fill(pixels, 0xff000000 | 120 * 0x010101);
        assertTrue(LiveTracker.track(pixels, WIDTH, HEIGHT, TRUE) == null,
                "Sem folha no quadro, o rastreador devia devolver null.");
    }

    private static void verifyFarJumpReturnsNull() {
        // A folha andou 25 px (> 0,03 do quadro): fora do alcance do refinamento.
        int[] pixels = pageImage(85, 40, 325, 230, 235, 90);
        assertTrue(LiveTracker.track(pixels, WIDTH, HEIGHT, TRUE) == null,
                "Salto grande devia devolver null para a busca completa assumir.");
    }

    /** D6 (1.55): moldura clara de 10 px onde a página estava, com o
     * interior igual ao exterior (120): o contorno é fantasma — o interior
     * não é papel mais claro que o entorno — e o rastreador solta. */
    private static void verifyGhostFrameReturnsNull() {
        int[] pixels = new int[WIDTH * HEIGHT];
        Arrays.fill(pixels, 0xff000000 | 120 * 0x010101);
        paintRect(pixels, 60, 40, 300, 50, 235);   // faixa de cima
        paintRect(pixels, 60, 220, 300, 230, 235); // faixa de baixo
        paintRect(pixels, 60, 40, 70, 230, 235);   // faixa da esquerda
        paintRect(pixels, 290, 40, 300, 230, 235); // faixa da direita
        assertTrue(LiveTracker.track(pixels, WIDTH, HEIGHT, TRUE) == null,
                "Moldura clara com interior igual ao exterior é fantasma e devia soltar.");
    }

    /** D6 (1.55): página sobre mesa clara (200 contra 180) ainda é folha:
     * o interior é 20 níveis mais claro que o entorno e o rastreador mantém. */
    private static void verifyLightTablePageStillTracked() {
        int[] pixels = pageImage(60, 40, 300, 230, 200, 180);
        float[] previous = shifted(TRUE, 3f / WIDTH, 2f / HEIGHT);
        float[] tracked = LiveTracker.track(pixels, WIDTH, HEIGHT, previous);
        assertTrue(tracked != null, "Página sobre mesa clara devia continuar rastreada.");
        assertTrue(maxError(tracked, TRUE) < 0.01f,
                "Página sobre mesa clara devia refinar para a borda real, erro " + maxError(tracked, TRUE));
    }

    private static int[] pageImage(int left, int top, int right, int bottom, int inside, int outside) {
        int[] pixels = new int[WIDTH * HEIGHT];
        Arrays.fill(pixels, 0xff000000 | outside * 0x010101);
        paintRect(pixels, left, top, right, bottom, inside);
        return pixels;
    }

    private static void paintRect(int[] pixels, int left, int top, int right, int bottom, int level) {
        for (int y = top; y < bottom; y++) {
            Arrays.fill(pixels, y * WIDTH + left, y * WIDTH + right, 0xff000000 | level * 0x010101);
        }
    }

    private static float[] shifted(float[] corners, float dx, float dy) {
        float[] result = corners.clone();
        for (int i = 0; i < 8; i += 2) { result[i] += dx; result[i + 1] += dy; }
        return result;
    }

    private static float maxError(float[] a, float[] b) {
        float worst = 0;
        for (int i = 0; i < 8; i++) worst = Math.max(worst, Math.abs(a[i] - b[i]));
        return worst;
    }

    private static void assertTrue(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
