package br.folha.scanner;

/** 1.49 (P3): filtro temporal por canto — tremor, salto isolado, confirmação e falhas. */
public final class OutlineFilterTest {
    private static final float[] BASE = {0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f};

    public static void main(String[] args) {
        verifySmallTremorIsSmoothed();
        verifySingleCornerJumpIsHeld();
        verifyNewPositionNeedsTwoConfirmations();
        verifyTwoMissesClear();
        verifySlowDriftIsTracked();
        verifyHeldCornerAdoptsAfterTimeout();
        verifyOscillationKeepsLastConfirmed();
        System.out.println("OutlineFilter: tremor suavizado, salto isolado segurado, confirmação e falhas passaram.");
    }

    private static void verifySmallTremorIsSmoothed() {
        OutlineFilter filter = established();
        float worst = 0;
        for (int i = 0; i < 6; i++) {
            float jitter = (i % 2 == 0 ? 0.004f : -0.004f);
            filter.update(shifted(BASE, jitter, jitter));
            worst = Math.max(worst, maxDeviation(filter.corners, BASE));
        }
        assertTrue(worst < 0.003f, "Tremor de 0,004 devia sair suavizado, saiu " + worst);
    }

    private static void verifySingleCornerJumpIsHeld() {
        OutlineFilter filter = established();
        float[] jumped = BASE.clone();
        jumped[0] = 0.25f; // só o canto 0 salta 0,05 para a direita
        filter.update(jumped);
        assertTrue(Math.abs(filter.corners[0] - 0.2f) < 0.002f,
                "Salto de um canto só devia ser segurado no 1º quadro, ficou " + filter.corners[0]);
        assertTrue(maxDeviation(filter.corners, BASE) < 0.002f,
                "Os outros cantos não deviam se mexer com o salto isolado.");
        filter.update(jumped);
        assertTrue(Math.abs(filter.corners[0] - 0.25f) < 0.005f,
                "Salto confirmado em 2 quadros devia ser adotado, ficou " + filter.corners[0]);
    }

    private static void verifyNewPositionNeedsTwoConfirmations() {
        OutlineFilter filter = established();
        float[] far = shifted(BASE, 0.15f, 0);
        filter.update(far);
        // 1.55 (D4): a posição nova sem confirmação NÃO some mais da tela —
        // o último contorno confirmado continua visível enquanto aguarda.
        assertTrue(filter.corners != null && maxDeviation(filter.corners, BASE) < 0.001f,
                "Posição nova sem confirmação devia manter o contorno anterior visível.");
        filter.update(far);
        assertTrue(filter.corners != null && maxDeviation(filter.corners, far) < 0.001f,
                "Posição nova confirmada em 2 quadros devia ser adotada.");
    }

    /** 1.55 (D3): canto segurado com jitter é adotado após o timeout. */
    private static void verifyHeldCornerAdoptsAfterTimeout() {
        OutlineFilter filter = established();
        // O canto 0 salta e oscila além de HELD_TOLERANCE a cada quadro:
        // sem timeout, a confirmação nunca chegava e ele travava em 0,2.
        float[] jittered = BASE.clone();
        float[] jumps = {0.25f, 0.28f, 0.24f, 0.27f, 0.26f};
        for (int i = 0; i < 4; i++) {
            jittered[0] = jumps[i];
            filter.update(jittered.clone());
            assertTrue(Math.abs(filter.corners[0] - 0.2f) < 0.002f,
                    "Canto segurado não devia andar antes do timeout (quadro " + (i + 1) + ").");
        }
        jittered[0] = jumps[4];
        filter.update(jittered.clone());
        assertTrue(Math.abs(filter.corners[0] - 0.26f) < 0.005f,
                "Após " + OutlineFilter.HELD_TIMEOUT_FRAMES + " quadros segurados o canto devia ser "
                        + "adotado (último valor 0,26), ficou " + filter.corners[0]);
    }

    /** 1.55 (D4): alternar entre dois candidatos não zera o contorno. */
    private static void verifyOscillationKeepsLastConfirmed() {
        OutlineFilter filter = established();
        float[] a = shifted(BASE, 0.15f, 0);
        float[] b = shifted(BASE, -0.15f, 0);
        for (int i = 0; i < 6; i++) {
            filter.update((i % 2 == 0 ? a : b).clone());
            assertTrue(filter.corners != null,
                    "Oscilação entre candidatos não pode zerar o contorno (quadro " + (i + 1) + ").");
            assertTrue(maxDeviation(filter.corners, BASE) < 0.001f,
                    "Oscilação devia manter o último contorno confirmado visível.");
        }
        // E a adoção genuína continua funcionando: dois quadros iguais adotam.
        filter.update(a.clone());
        filter.update(a.clone());
        assertTrue(filter.corners != null && maxDeviation(filter.corners, a) < 0.001f,
                "Dois quadros iguais depois da oscilação deviam ser adotados.");
    }

    private static void verifyTwoMissesClear() {
        OutlineFilter filter = established();
        filter.update(null);
        assertTrue(filter.corners != null, "Uma falha só não apaga o contorno.");
        filter.update(null);
        assertTrue(filter.corners == null, "Duas falhas seguidas apagam o contorno.");
    }

    private static void verifySlowDriftIsTracked() {
        OutlineFilter filter = established();
        filter.update(shifted(BASE, 0.01f, 0.01f));
        assertTrue(filter.corners[0] > 0.203f && filter.corners[0] < 0.21f,
                "Deriva lenta devia ser acompanhada, canto 0 ficou " + filter.corners[0]);
    }

    /** Dois quadros iguais: o 1º vira pending, o 2º adota. */
    private static OutlineFilter established() {
        OutlineFilter filter = new OutlineFilter();
        filter.update(BASE.clone());
        filter.update(BASE.clone());
        assertTrue(filter.corners != null, "Base devia estar estabelecida após 2 quadros.");
        return filter;
    }

    private static float[] shifted(float[] corners, float dx, float dy) {
        float[] result = corners.clone();
        for (int i = 0; i < 8; i += 2) { result[i] += dx; result[i + 1] += dy; }
        return result;
    }

    private static float maxDeviation(float[] a, float[] b) {
        float worst = 0;
        for (int i = 0; i < 8; i++) worst = Math.max(worst, Math.abs(a[i] - b[i]));
        return worst;
    }

    private static void assertTrue(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
