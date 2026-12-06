package br.folha.scanner;

import java.util.Arrays;
import java.util.List;

/**
 * Termos do escore de detecção (1.55, D2): o candidato folha+faixa clara
 * do tecido precisa perder para a página verdadeira. A borda aninhada
 * (nestedEdgeFactor) é o termo que vira o caso; a homogeneidade interior
 * (interiorFactor) penaliza interiores genuinamente heterogêneos.
 * Imagem sintética 200×200: fundo 60, faixa clara 190 (12 px) e página
 * 235 — a mesma geometria do TEXTURIZADO da bateria, em escala menor.
 */
public final class DocumentEdgesScoreTest {
    private static final int W = 200, H = 200;

    public static void main(String[] args) {
        verifyNestedEdgePenalizesFalseQuad();
        verifyNestedEdgeSparesTruePage();
        verifyInteriorPenalizesTexture();
        verifyInteriorSparesUniformPage();
        System.out.println("DocumentEdgesScore: borda aninhada penaliza o falso e poupa a página; interior idem.");
    }

    /** Falso quadrilátero (página + faixa clara): fator 0,6. */
    private static void verifyNestedEdgePenalizesFalseQuad() {
        int[] image = stripedPage();
        List<DocumentEdges.Point> falseQuad = quad(20, 20, 180, 180);
        double factor = DocumentEdges.nestedEdgeFactor(image, W, H, falseQuad);
        check(factor == 0.6, "falso quadrilátero devia ter fator 0,6, saiu " + factor);
    }

    /** A página verdadeira na mesma imagem: fator 1,0 (sem borda aninhada). */
    private static void verifyNestedEdgeSparesTruePage() {
        int[] image = stripedPage();
        List<DocumentEdges.Point> truePage = quad(32, 32, 180, 180);
        double factor = DocumentEdges.nestedEdgeFactor(image, W, H, truePage);
        check(factor == 1.0, "página verdadeira devia ter fator 1,0, saiu " + factor);
    }

    /** Interior texturizado (60–240): IQR grande, fator bem abaixo de 1. */
    private static void verifyInteriorPenalizesTexture() {
        int[] image = new int[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) image[y * W + x] = 60 + ((x * 7 + y * 13) % 180);
        }
        double factor = DocumentEdges.interiorFactor(image, W, H, quad(20, 20, 180, 180));
        check(factor <= 0.5, "interior texturizado devia ter fator <= 0,5, saiu " + factor);
    }

    /** Interior uniforme: IQR zero, fator 1,0. */
    private static void verifyInteriorSparesUniformPage() {
        int[] image = new int[W * H];
        Arrays.fill(image, 220);
        double factor = DocumentEdges.interiorFactor(image, W, H, quad(20, 20, 180, 180));
        check(factor >= 0.95, "interior uniforme devia ter fator >= 0,95, saiu " + factor);
    }

    /** Fundo 60; faixa clara 190 em cima e à esquerda; página 235. */
    private static int[] stripedPage() {
        int[] image = new int[W * H];
        Arrays.fill(image, 60);
        for (int y = 20; y < 180; y++) {
            for (int x = 20; x < 180; x++) image[y * W + x] = 190;
        }
        for (int y = 32; y < 180; y++) {
            for (int x = 32; x < 180; x++) image[y * W + x] = 235;
        }
        return image;
    }

    private static List<DocumentEdges.Point> quad(int left, int top, int right, int bottom) {
        return Arrays.asList(new DocumentEdges.Point(left, top), new DocumentEdges.Point(right, top),
                new DocumentEdges.Point(right, bottom), new DocumentEdges.Point(left, bottom));
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
