package br.folha.scanner;

import java.util.Arrays;
import java.util.List;

/**
 * Refino por canto (1.55, D11): antes, um só canto falho (bordas quase
 * paralelas, fora do quadro ou virada não convexa) descartava o refino
 * dos outros três; agora, só o canto falho volta ao casco e os bons
 * ficam refinados. Casco 200×200 em (20,20)–(180,180).
 */
public final class DocumentEdgesRefineTest {
    private static final int W = 200, H = 200;

    public static void main(String[] args) {
        verifyAllCornersRefine();
        verifyFailedCornerKeepsHullOnly();
        verifyNonConvexCornerIsRepaired();
        System.out.println("DocumentEdgesRefine: todos refinam; canto falho volta só ele; virada não convexa é reparada.");
    }

    /** Bordas 2 px para dentro: os quatro cantos refinam. */
    private static void verifyAllCornersRefine() {
        List<DocumentEdges.Point> hull = quad();
        DocumentEdges.Edge[] edges = {
                edge(0, 1, 22), edge(1, 0, 178), edge(0, 1, 178), edge(1, 0, 22)};
        List<DocumentEdges.Point> refined = DocumentEdges.refine(hull, edges, W, H);
        check(point(refined, 0, 22, 22) && point(refined, 1, 178, 22)
                        && point(refined, 2, 178, 178) && point(refined, 3, 22, 178),
                "os quatro cantos deviam refinar para (22,22),(178,22),(178,178),(22,178), saiu " + refined);
    }

    /** Borda de cima fora do quadro (y=-10): só os dois cantos dela voltam
     * ao casco; os de baixo refinam. Antes, o refino inteiro caía. */
    private static void verifyFailedCornerKeepsHullOnly() {
        List<DocumentEdges.Point> hull = quad();
        DocumentEdges.Edge[] edges = {
                edge(0, 1, -10), edge(1, 0, 178), edge(0, 1, 178), edge(1, 0, 22)};
        List<DocumentEdges.Point> refined = DocumentEdges.refine(hull, edges, W, H);
        check(point(refined, 0, 20, 20) && point(refined, 1, 180, 20),
                "cantos da borda fora do quadro deviam voltar ao casco, saiu " + refined);
        check(point(refined, 2, 178, 178) && point(refined, 3, 22, 178),
                "cantos bons deviam continuar refinados, saiu " + refined);
    }

    /** Canto refinado para dentro do quadrilátero (não convexo): só ele
     * volta ao casco e os outros três ficam refinados. A borda de cima
     * passa por (22,22) e (100,120) e a direita por (100,120) e (178,178):
     * o canto 1 refina para (100,120), dentro do triângulo dos vizinhos
     * (cross -3120), e o reparo o devolve ao casco. */
    private static void verifyNonConvexCornerIsRepaired() {
        List<DocumentEdges.Point> hull = quad();
        DocumentEdges.Edge[] edges = {
                new DocumentEdges.Edge(49, -39, 220, 1),
                new DocumentEdges.Edge(29, -39, -1780, 1),
                edge(0, 1, 178), edge(1, 0, 22)};
        List<DocumentEdges.Point> refined = DocumentEdges.refine(hull, edges, W, H);
        check(point(refined, 1, 180, 20),
                "canto não convexo devia voltar ao casco (180,20), saiu " + refined);
        check(point(refined, 0, 22, 22) && point(refined, 2, 178, 178) && point(refined, 3, 22, 178),
                "os outros cantos deviam continuar refinados, saiu " + refined);
    }

    private static List<DocumentEdges.Point> quad() {
        return Arrays.asList(new DocumentEdges.Point(20, 20), new DocumentEdges.Point(180, 20),
                new DocumentEdges.Point(180, 180), new DocumentEdges.Point(20, 180));
    }

    /** Borda com normal (nx,ny) e distância d: nx*x + ny*y = d. */
    private static DocumentEdges.Edge edge(double nx, double ny, double distance) {
        return new DocumentEdges.Edge(nx, ny, distance, 1);
    }

    private static boolean point(List<DocumentEdges.Point> corners, int index, int x, int y) {
        return corners.get(index).x == x && corners.get(index).y == y;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
