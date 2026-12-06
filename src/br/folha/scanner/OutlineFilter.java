package br.folha.scanner;

/**
 * Filtro temporal por canto do contorno ao vivo (1.49, P3). Lógica pura, sem
 * nada de Android, para poder ser testada em JVM ({@code OutlineFilterTest}).
 *
 * <p>Substitui a mistura única de {@code Outline.update} (0,45 antigo +
 * 0,55 novo, com portão "perto" de 0,095 por coordenada) por:
 * <ul>
 *   <li>EMA por canto com ganho adaptativo: tremor pequeno (movimento
 *       &le; 0,005) é suavizado com ganho 0,35; movimento médio usa 0,55
 *       (o mesmo de antes); movimento grande, mas ainda "perto", usa 0,75
 *       para acompanhar a folha sem atraso visível.</li>
 *   <li>Rejeição de salto por canto: um canto que salta mais que
 *       {@link #JUMP} enquanto os outros três estão estáveis (movimento
 *       &le; {@link #OTHERS_STABLE}) é segurado — o valor antigo é mantido —
 *       e só é adotado após {@link #CONFIRM_FRAMES} quadros seguidos com o
 *       mesmo valor (dentro de {@link #HELD_TOLERANCE}), ou após
 *       {@link #HELD_TIMEOUT_FRAMES} quadros segurados (1.55, D3: com
 *       jitter a confirmação nunca chegava e o canto travava para sempre).
 *       Um salto de um canto só é o sintoma típico de o detector trocar a
 *       borda da folha pela borda da mesa ou por uma sombra.</li>
 *   <li>Posição nova (quadrilátero inteiro longe do atual) continua
 *       precisando de 2 detecções seguidas próximas ({@code pending}), e
 *       2 falhas seguidas ({@code update(null)}) apagam o contorno — o
 *       mesmo comportamento de antes. Enquanto a posição nova não confirma,
 *       o último contorno confirmado continua visível (1.55, D4): antes, a
 *       oscilação entre dois candidatos zerava o contorno para sempre.</li>
 * </ul>
 * O contorno filtrado vive em {@link #corners}; {@code null} equivale a
 * "sem contorno". {@code LiveScanActivity} alimenta o {@code StableCapture}
 * com este contorno filtrado, não com o resultado cru da detecção.
 */
final class OutlineFilter {
    /** Portão "perto" herdado de Outline.update: salto máximo por coordenada. */
    static final float NEAR = 0.095f;
    /** Salto de um canto só, com os outros estáveis, que é segurado. */
    static final float JUMP = 0.03f;
    /** Os outros cantos são considerados estáveis até este movimento. */
    static final float OTHERS_STABLE = 0.01f;
    /** Quadros seguidos com o mesmo valor segurado até adotá-lo. */
    static final int CONFIRM_FRAMES = 2;
    /** Tolerância para considerar que o valor segurado se confirmou. */
    static final float HELD_TOLERANCE = 0.01f;
    /** Quadros seguidos com o canto segurado até adotá-lo de qualquer jeito
     * (1.55, D3): com jitter, a confirmação nunca chegava e o canto ficava
     * segurado para sempre. 5 quadros ≈ 1 s no throttle de 190 ms. */
    static final int HELD_TIMEOUT_FRAMES = 5;
    /** Falhas seguidas até apagar o contorno. */
    static final int MISS_LIMIT = 2;

    /** Contorno filtrado, ou null quando não há contorno. */
    float[] corners;
    private float[] pending;
    private int misses;
    /** Valor segurado por canto (só vale onde {@code held[c]} é true). */
    private final float[] heldValue = new float[8];
    private final boolean[] held = new boolean[4];
    private final int[] heldConfirmations = new int[4];
    /** Quadros seguidos com o canto segurado (1.55, D3). */
    private final int[] heldFrames = new int[4];

    /**
     * Cópia defensiva do contorno filtrado, ou null (1.55, C8): o frame()
     * roda na thread da câmera e lê o contorno enquanto a main thread o
     * atualiza — sem a cópia sob a trava, o clone podia misturar cantos
     * velhos e novos. O onDraw lê o campo direto (só a main thread o usa).
     */
    synchronized float[] snapshot() {
        return corners == null ? null : corners.clone();
    }

    synchronized void clear() {
        corners = null;
        pending = null;
        misses = 0;
        clearHeld();
    }

    synchronized void update(float[] detected) {
        if (detected == null) {
            pending = null;
            clearHeld();
            if (++misses >= MISS_LIMIT) corners = null;
            return;
        }
        misses = 0;
        if (corners != null && nearby(corners, detected)) {
            pending = null;
            updateNear(detected);
        } else if (pending != null && nearby(pending, detected)) {
            corners = detected.clone();
            pending = null;
            clearHeld();
        } else {
            // Posição nova: aguarda a confirmação do próximo quadro, mas o
            // último contorno confirmado continua visível (1.55, D4): antes,
            // cada quadro de oscilação entre dois candidatos zerava corners
            // e o contorno sumia para sempre enquanto a oscilação persistisse.
            pending = detected.clone();
            clearHeld();
        }
    }

    /** EMA por canto; um canto que salta sozinho é segurado até confirmar. */
    private void updateNear(float[] detected) {
        for (int corner = 0; corner < 4; corner++) {
            int x = corner * 2;
            float moveX = Math.abs(detected[x] - corners[x]);
            float moveY = Math.abs(detected[x + 1] - corners[x + 1]);
            float move = Math.max(moveX, moveY);
            float others = 0;
            for (int other = 0; other < 4; other++) {
                if (other == corner) continue;
                int o = other * 2;
                others = Math.max(others, Math.abs(detected[o] - corners[o]));
                others = Math.max(others, Math.abs(detected[o + 1] - corners[o + 1]));
            }
            if (move > JUMP && others <= OTHERS_STABLE) {
                holdCorner(corner, detected[x], detected[x + 1]);
                continue;
            }
            held[corner] = false;
            heldConfirmations[corner] = 0;
            heldFrames[corner] = 0;
            float alpha = move <= 0.005f ? 0.35f : move <= 0.02f ? 0.55f : 0.75f;
            corners[x] += alpha * (detected[x] - corners[x]);
            corners[x + 1] += alpha * (detected[x + 1] - corners[x + 1]);
        }
    }

    private void holdCorner(int corner, float x, float y) {
        int i = corner * 2;
        heldFrames[corner]++;
        if (held[corner]
                && Math.abs(x - heldValue[i]) <= HELD_TOLERANCE
                && Math.abs(y - heldValue[i + 1]) <= HELD_TOLERANCE) {
            heldConfirmations[corner]++;
        } else {
            heldValue[i] = x;
            heldValue[i + 1] = y;
            heldConfirmations[corner] = 1;
        }
        held[corner] = true;
        if (heldConfirmations[corner] >= CONFIRM_FRAMES || heldFrames[corner] >= HELD_TIMEOUT_FRAMES) {
            // Confirmado em quadros seguidos, ou tempo esgotado (1.55, D3):
            // com jitter a estimativa oscila mais que HELD_TOLERANCE e a
            // confirmação nunca chegava — o canto ficava segurado para
            // sempre e o quadrilátero permanentemente distorcido. Após
            // HELD_TIMEOUT_FRAMES, adota o valor mais recente: a estimativa
            // é o melhor que o detector tem, e o EMA dos quadros seguintes
            // continua suavizando.
            corners[i] = heldValue[i];
            corners[i + 1] = heldValue[i + 1];
            held[corner] = false;
            heldConfirmations[corner] = 0;
            heldFrames[corner] = 0;
        }
    }

    private void clearHeld() {
        for (int i = 0; i < 4; i++) {
            held[i] = false;
            heldConfirmations[i] = 0;
            heldFrames[i] = 0;
        }
    }

    private static boolean nearby(float[] first, float[] second) {
        for (int i = 0; i < 8; i++) if (Math.abs(first[i] - second[i]) > NEAR) return false;
        return true;
    }
}
