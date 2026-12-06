package br.folha.scanner;

/**
 * Testa o arraste do meio da borda (1.47) em JVM: arrastar o quadrado do
 * meio de uma borda move a borda INTEIRA, reta — os dois cantos vizinhos
 * andam juntos pelo mesmo deslocamento, sem dobrar. A matemática pura vive
 * em PageGeometry (moveEdge/clearEdgeBend), então nada aqui precisa de
 * classes Android; o CropView só converte o dedo para o espaço dos cantos
 * e aplica o resultado.
 */
public final class EdgeMoveTest {
    public static void main(String[] args) {
        moveTopEdgeMovesBothCornersBySameDelta();
        eachSideMovesOnlyItsTwoCorners();
        movedEdgeStaysStraight();
        invalidMoveIsRefusedAndInputUnchanged();
        moveOutOfPhotoIsClamped();
        clearEdgeBendZeroesOnlyThatSide();
        midpointLandsOnFingerTarget();
        System.out.println("Mover a borda inteira passou.");
    }

    /** Quadrilátero inclinado típico, o mesmo dos testes de dobra. */
    private static float[] corners() {
        return new float[]{0.1f, 0.2f, 0.9f, 0.15f, 0.95f, 0.85f, 0.05f, 0.9f};
    }

    private static void moveTopEdgeMovesBothCornersBySameDelta() {
        float[] before = corners();
        float[] next = PageGeometry.moveEdge(before, 0, 0.05f, -0.02f);
        check(next != null, "Mover a borda superior por (0.05, -0.02) é válido.");
        check(close(next[0], 0.15f) && close(next[1], 0.18f),
                "Canto 0 anda junto com o deslocamento (0.1+0.05, 0.2-0.02).");
        check(close(next[2], 0.95f) && close(next[3], 0.13f),
                "Canto 1 anda junto com o mesmo deslocamento (0.9+0.05, 0.15-0.02).");
        check(close(next[4], 0.95f) && close(next[5], 0.85f)
                        && close(next[6], 0.05f) && close(next[7], 0.9f),
                "Os outros dois cantos não se movem.");
        check(PageGeometry.validCrop(next), "O quadrilátero movido continua válido.");
    }

    private static void eachSideMovesOnlyItsTwoCorners() {
        // Lados: 0 superior (cantos 0→1), 1 direito (1→2), 2 inferior (2→3), 3 esquerdo (3→0).
        int[][] sides = {{0, 1}, {1, 2}, {2, 3}, {3, 0}};
        for (int side = 0; side < 4; side++) {
            float[] before = corners();
            float[] next = PageGeometry.moveEdge(before, side, 0.01f, 0.02f);
            check(next != null, "Lado " + side + ": deslocamento pequeno é válido.");
            for (int corner = 0; corner < 4; corner++) {
                boolean moved = corner == sides[side][0] || corner == sides[side][1];
                check(close(next[corner * 2], before[corner * 2] + (moved ? 0.01f : 0f))
                                && close(next[corner * 2 + 1], before[corner * 2 + 1] + (moved ? 0.02f : 0f)),
                        "Lado " + side + ": canto " + corner + (moved ? " anda (0.01, 0.02)." : " não se move."));
            }
        }
    }

    private static void movedEdgeStaysStraight() {
        float[] before = corners();
        float[] next = PageGeometry.moveEdge(before, 2, -0.03f, 0.04f);
        check(next != null, "Mover a borda inferior é válido.");
        // Borda reta por construção: o meio da borda movida é a média dos
        // dois cantos movidos, e vale o meio antigo mais o deslocamento.
        float[] oldMid = {(before[4] + before[6]) / 2, (before[5] + before[7]) / 2};
        float[] newMid = {(next[4] + next[6]) / 2, (next[5] + next[7]) / 2};
        check(close(newMid[0], oldMid[0] - 0.03f) && close(newMid[1], oldMid[1] + 0.04f),
                "O meio da borda inferior anda exatamente o deslocamento, sem abaular.");
    }

    private static void invalidMoveIsRefusedAndInputUnchanged() {
        float[] before = corners();
        float[] snapshot = before.clone();
        // Empurrar a borda esquerda 0.9 para a direita cruza a borda direita:
        // o quadrilátero deixaria de ser válido.
        float[] refused = PageGeometry.moveEdge(before, 3, 0.9f, 0);
        check(refused == null, "Movimento que cruzaria o quadrilátero é recusado (null).");
        check(close(before, snapshot), "Movimento recusado não altera os cantos.");
        // Descer a borda superior 0.8 achata a página até invalidar.
        check(PageGeometry.moveEdge(before, 0, 0, 0.8f) == null,
                "Movimento que achataria a página é recusado.");
    }

    private static void moveOutOfPhotoIsClamped() {
        float[] before = corners();
        // Subir a borda superior 0.18: o canto 1 sairia da foto (0.15-0.18 < 0).
        // D10 (1.55): o limite vale para a borda INTEIRA — o canto 1 só tem
        // 0.15 de folga, então a borda toda anda -0.15 e fica reta; antes,
        // cada canto era limitado sozinho e a borda entortava (canto 0 a
        // 0.02, canto 1 a 0).
        float[] next = PageGeometry.moveEdge(before, 0, 0, -0.18f);
        check(next != null, "Subir a borda superior 0.18 continua válido com clamp.");
        check(close(next[1], 0.05f), "Canto 0 anda só o que a borda pode (0.2-0.15).");
        check(close(next[3], 0f), "Canto 1 é limitado à borda da foto (y=0), não sai dela.");
        check(close(next[1] - before[1], next[3] - before[3]),
                "Os dois cantos andam o mesmo tanto: a borda continua reta.");
        check(PageGeometry.validCrop(next), "O quadrilátero com clamp continua válido.");
    }

    private static void clearEdgeBendZeroesOnlyThatSide() {
        float[] bends = {0.05f, -0.03f, -0.02f, 0.04f, 0.01f, 0.02f, 0.03f, -0.01f};
        check(PageGeometry.clearEdgeBend(bends, 1),
                "Zerar a dobra do lado direito devolve true (havia dobra).");
        check(close(bends[2], 0f) && close(bends[3], 0f),
                "A dobra do lado arrastado zera.");
        check(close(bends[0], 0.05f) && close(bends[1], -0.03f)
                        && close(bends[4], 0.01f) && close(bends[5], 0.02f)
                        && close(bends[6], 0.03f) && close(bends[7], -0.01f),
                "As dobras salvas dos outros lados continuam como estão.");
        check(!PageGeometry.clearEdgeBend(bends, 1),
                "Zerar de novo um lado já reto devolve false.");
        check(!PageGeometry.clearEdgeBend(new float[8], 0),
                "Zerar um lado sem dobra devolve false.");
        check(!PageGeometry.clearEdgeBend(null, 0),
                "Zerar sem dobras não lança.");
    }

    private static void midpointLandsOnFingerTarget() {
        // O cálculo do arraste no CropView: o alvo do dedo (unitário, sem
        // curva) e o meio reto da borda são projetados para o espaço dos
        // cantos; a diferença é o deslocamento aplicado aos dois cantos.
        // O ponto que tem que cair sobre o alvo é o meio DESENHADO (o
        // quadrado): sob perspectiva ele não é o meio do segmento entre os
        // cantos — a homografia desloca o meio projetado (~0.0016 neste
        // quadrilátero) — e sim a projeção do meio unitário nos cantos novos.
        float[] before = corners();
        double[] homography = PageGeometry.unitToCornersHomography(before);
        check(homography != null, "A homografia do quadrilátero existe.");
        float[] targetUnit = {0.55f, -0.04f};
        float[] targetCorner = PageGeometry.mapHomography(homography, targetUnit);
        float[] midCorner = PageGeometry.mapHomography(homography,
                PageGeometry.straightUnitMidpoint(0));
        check(targetCorner != null && midCorner != null, "Alvo e meio projetam.");
        float[] next = PageGeometry.moveEdge(before, 0,
                targetCorner[0] - midCorner[0], targetCorner[1] - midCorner[1]);
        check(next != null, "Mover o meio superior até o alvo é válido.");
        double[] newHomography = PageGeometry.unitToCornersHomography(next);
        float[] drawnMid = PageGeometry.mapHomography(newHomography,
                PageGeometry.straightUnitMidpoint(0));
        check(close(drawnMid, targetCorner),
                "O meio desenhado da borda movida cai sobre o alvo do dedo (espaço dos cantos).");
    }

    private static boolean close(float actual, float expected) {
        return Math.abs(actual - expected) < 0.001f;
    }

    private static boolean close(float[] actual, float[] expected) {
        if (actual == null || expected == null || actual.length != expected.length) return false;
        for (int i = 0; i < actual.length; i++) if (!close(actual[i], expected[i])) return false;
        return true;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        System.out.println("  ok: " + message);
    }
}
