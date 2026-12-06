package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Regressão do bug da 1.46 (dobra do meio da borda da 1.45): na 1.45 o
 * contorno era interpolado no espaço dos cantos e ainda projetado (projeção
 * dupla), e o arraste misturava o meio reto dos cantos com o ponto unitário.
 * Tudo aqui roda em JVM: a matemática pura vive em PageGeometry/BookCurve e
 * a persistência em BatchStore, então nada precisa de classes Android — a
 * homografia usada é a de PageGeometry (a mesma de setPolyToPoly) e a sua
 * inversa é resolvida localmente.
 */
public final class EdgeBendProjectionTest {
    public static void main(String[] args) throws Exception {
        singleProjectionWithZeroBendsMatchesStraightQuad();
        oldPipelineDiffersFromStraightQuad();
        dragRoundTripOnTiltedQuad();
        dragRoundTripWithBookCurve();
        renderGridMatchesDrawnOutlineAndInteriorIsCalm();
        migrationV1ConvertsOnce();
        migrationV1InvalidConvertsToZero();
        System.out.println("Projeção única da dobra passou.");
    }

    /** Quadrilátero inclinado parecido com a DANFE do print do usuário. */
    private static final float[] TILTED = {0.15f, 0.25f, 0.80f, 0.18f, 0.88f, 0.82f, 0.08f, 0.90f};

    /** Pipeline do desenho da 1.46: ponto unitário dobrado → curva → UMA projeção. */
    private static float[] drawPipeline(float[] corners, float[] bends, BookCurve curve, int side, float t) {
        double[] h = PageGeometry.unitToCornersHomography(corners);
        float[] point = PageGeometry.bentEdgePoint(bends, side, t);
        curve.bend(point);
        return PageGeometry.mapHomography(h, point);
    }

    /** Borda reta da 1.44: interpolação direta dos cantos, sem projeção. */
    private static float[] straightEdge(float[] corners, int side, float t) {
        int a = side * 2, b = ((side + 1) % 4) * 2;
        return new float[] {
            corners[a] * (1 - t) + corners[b] * t,
            corners[a + 1] * (1 - t) + corners[b + 1] * t
        };
    }

    /** Distância de um ponto ao segmento (a, b). */
    private static double distanceToSegment(float[] p, float[] a, float[] b) {
        double dx = b[0] - a[0], dy = b[1] - a[1];
        double lengthSq = dx * dx + dy * dy;
        double t = lengthSq == 0 ? 0
                : Math.max(0, Math.min(1, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / lengthSq));
        return Math.hypot(p[0] - (a[0] + t * dx), p[1] - (a[1] + t * dy));
    }

    private static void singleProjectionWithZeroBendsMatchesStraightQuad() {
        float[] bends = new float[8];
        double maxDeviation = 0;
        for (int side = 0; side < 4; side++) {
            for (float t = 0; t <= 1.001f; t += 1 / 16f) {
                float[] drawn = drawPipeline(TILTED, bends, BookCurve.FLAT, side, t);
                // A projeção leva a reta unitária na reta entre os cantos: o
                // ponto desenhado tem que estar SOBRE o segmento (a
                // parametrização ao longo dele é perspectiva, não afim, por
                // isso não se compara com a interpolação linear no mesmo t).
                float[] a = {TILTED[side * 2], TILTED[side * 2 + 1]};
                int next = (side + 1) % 4;
                float[] b = {TILTED[next * 2], TILTED[next * 2 + 1]};
                maxDeviation = Math.max(maxDeviation, distanceToSegment(drawn, a, b));
            }
        }
        check(maxDeviation < 0.001f,
                "Com dobras zeradas, o contorno desenhado está sobre a borda reta "
                        + "(desvio máximo " + maxDeviation + ").");
        // Inclusive nos cantos: o contorno passa pelos círculos dos cantos.
        for (int side = 0; side < 4; side++) {
            float[] start = drawPipeline(TILTED, bends, BookCurve.FLAT, side, 0);
            check(close(start, new float[]{TILTED[side * 2], TILTED[side * 2 + 1]}),
                    "Lado " + side + ": o contorno começa exatamente no canto.");
        }
    }

    /**
     * Réplica da fórmula da 1.45 (interpolar os cantos e projetar de novo):
     * tem que diferir da borda reta no quadrilátero inclinado — é o teste que
     * confirma que a projeção dupla era o bug. Se um dia a diferença sumir, a
     * réplica está errada, não a correção.
     */
    private static void oldPipelineDiffersFromStraightQuad() {
        double[] h = PageGeometry.unitToCornersHomography(TILTED);
        float[] bends = new float[8];
        double maxDeviation = 0;
        for (int side = 0; side < 4; side++) {
            for (float t = 0; t <= 1.001f; t += 1 / 16f) {
                int a = side * 2, b = ((side + 1) % 4) * 2;
                float[] point = {
                    TILTED[a] * (1 - t) + TILTED[b] * t,
                    TILTED[a + 1] * (1 - t) + TILTED[b + 1] * t
                };
                float[] drawn = PageGeometry.mapHomography(h, point);
                float[] cornerA = {TILTED[a], TILTED[a + 1]};
                float[] cornerB = {TILTED[b], TILTED[b + 1]};
                maxDeviation = Math.max(maxDeviation, distanceToSegment(drawn, cornerA, cornerB));
            }
        }
        check(maxDeviation > 0.05,
                "A fórmula da 1.45 sai " + maxDeviation + " da borda reta "
                        + "(é o bug: projeção dupla).");
    }

    private static void dragRoundTripOnTiltedQuad() {
        dragRoundTrip(BookCurve.FLAT, "plana");
    }

    private static void dragRoundTripWithBookCurve() {
        dragRoundTrip(new BookCurve(false, 0.12f, -0.07f), "livro horizontal");
        dragRoundTrip(new BookCurve(true, -0.2f, 0.2f), "livro vertical");
    }

    /**
     * Ida-e-volta do arraste: dada uma dobra conhecida, desenha o meio da
     * borda (o dedo), aplica a matemática do arraste (inversa da projeção,
     * unbend, menos o meio reto unitário) e confere que a dobra recuperada é
     * a mesma e que o meio redesenhado cai na posição do dedo.
     */
    private static void dragRoundTrip(BookCurve curve, String label) {
        double[] h = PageGeometry.unitToCornersHomography(TILTED);
        double[] inverse = invertHomography(h);
        float[][] wanted = {
            {0.05f, -0.06f, 0, 0, 0, 0, 0, 0},
            {0, 0, -0.07f, 0.04f, 0, 0, 0, 0},
            {0, 0, 0, 0, 0.03f, 0.08f, 0, 0},
            {0, 0, 0, 0, 0, 0, 0.06f, -0.05f},
            new float[8]
        };
        for (float[] bends : wanted) {
            for (int side = 0; side < 4; side++) {
                // Posição do dedo: o meio desenhado com essa dobra.
                float[] finger = drawPipeline(TILTED, bends, curve, side, 0.5f);
                // Matemática do arraste (CropView.onTouchEvent).
                float[] point = PageGeometry.mapHomography(inverse, finger);
                curve.unbend(point);
                float[] mid = PageGeometry.straightUnitMidpoint(side);
                float[] recovered = bends.clone();
                recovered[side * 2] = clampBend(point[0] - mid[0]);
                recovered[side * 2 + 1] = clampBend(point[1] - mid[1]);
                check(close(recovered, bends),
                        "Arraste (" + label + ") lado " + side + ": a dobra recuperada é a desenhada.");
                float[] redrawn = drawPipeline(TILTED, recovered, curve, side, 0.5f);
                check(distance(redrawn, finger) < 0.001f,
                        "Arraste (" + label + ") lado " + side + ": o meio redesenhado cai no dedo.");
            }
        }
    }

    /**
     * O render em grade 16×16 (CropView.renderPage, ramo bent) tem que
     * reproduzir o contorno desenhado nas bordas e não deformar o interior
     * longe da borda dobrada.
     */
    private static void renderGridMatchesDrawnOutlineAndInteriorIsCalm() {
        float[] bends = {0.06f, -0.04f, 0, 0, 0, 0, 0, 0}; // só a borda superior
        double[] h = PageGeometry.unitToCornersHomography(TILTED);
        int cells = 16;
        // Nas bordas, cada canto de célula da grade é o ponto do contorno.
        for (int side = 0; side < 4; side++) {
            for (int k = 0; k <= cells; k++) {
                float t = k / (float) cells;
                float[] onEdge = edgePointOnUnitSquare(side, t);
                float[] grid = {onEdge[0], onEdge[1]};
                PageGeometry.deformPoint(bends, grid);
                BookCurve.FLAT.bend(grid);
                float[] mapped = PageGeometry.mapHomography(h, grid);
                float[] drawn = drawPipeline(TILTED, bends, BookCurve.FLAT, side, t);
                check(distance(mapped, drawn) < 0.001f,
                        "Grade lado " + side + " t=" + t + ": o render reproduz o contorno desenhado.");
            }
        }
        // Longe da borda dobrada o interior quase não se move: na borda oposta
        // (v=1) o deslocamento é zero; no centro, metade do da borda.
        float[] opposite = {0.5f, 1};
        PageGeometry.deformPoint(bends, opposite);
        check(close(opposite, new float[]{0.5f, 1}),
                "Na borda oposta à dobrada, o campo interior é zero.");
        float[] center = {0.5f, 0.5f};
        PageGeometry.deformPoint(bends, center);
        check(close(center, new float[]{0.53f, 0.48f}),
                "No centro, o deslocamento é metade do da borda (0.03, -0.02).");
        float[] nearOpposite = {0.5f, 0.9f};
        PageGeometry.deformPoint(bends, nearOpposite);
        check(close(nearOpposite, new float[]{0.506f, 0.896f}),
                "Perto da borda oposta, o deslocamento é só 10% do da borda.");
    }

    private static float[] edgePointOnUnitSquare(int side, float t) {
        switch (side) {
            case 0: return new float[]{t, 0};
            case 1: return new float[]{1, t};
            case 2: return new float[]{1 - t, 1};
            default: return new float[]{0, 1 - t};
        }
    }

    /**
     * Migração 1.45 → 1.46: um batch.json sintético no formato 1.45 (chave
     * "edgeBends") carrega com as dobras convertidas
     * (b_nova = b_gravada + meioRetoCantos − meioRetoUnitário) e, ao salvar,
     * vira "edgeBendsV2" — carregar de novo não converte duas vezes.
     */
    private static void migrationV1ConvertsOnce() throws Exception {
        File root = Files.createTempDirectory("edgebend-migration-test").toFile();
        try {
            String id = "44444444-5555-6666-7777-888888888888";
            File dir = new File(root, id);
            dir.mkdirs();
            new File(dir, "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            // Dobras gravadas pela 1.45 (espaço misturado), por lado.
            String json = "{\"updated\": 1, \"title\": \"danfe\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true, "
                    + "\"corners\": [0.15, 0.25, 0.8, 0.18, 0.88, 0.82, 0.08, 0.9], \"turns\": 0, "
                    + "\"filter\": \"CLEAN\", \"edgeBends\": [0.03, -0.1, -0.05, 0.02, 0.01, 0.04, 0.02, -0.03]}]}";
            Files.write(new File(dir, "batch.json").toPath(), json.getBytes(StandardCharsets.UTF_8));
            BatchStore store = new BatchStore(root);
            BatchStore.Edit loaded = store.load(id).pages.get(0).edit;
            // Valores esperados calculados à mão: meioRetoCantos − meioRetoUnitário
            // lado 0: (0.475, 0.215) − (0.5, 0) = (−0.025, 0.215)
            // lado 1: (0.84, 0.5) − (1, 0.5) = (−0.16, 0)
            // lado 2: (0.48, 0.86) − (0.5, 1) = (−0.02, −0.14)
            // lado 3: (0.115, 0.575) − (0, 0.5) = (0.115, 0.075)
            float[] expected = {0.005f, 0.115f, -0.21f, 0.02f, -0.01f, -0.10f, 0.135f, 0.045f};
            check(loaded != null && close(loaded.edgeBends, expected),
                    "As dobras da 1.45 carregam convertidas para o espaço unitário.");
            check(PageGeometry.validBentOutline(loaded.corners, loaded.edgeBends),
                    "O contorno convertido é válido.");
            // Ao salvar, vira V2 e não é convertido de novo.
            BatchStore.Batch batch = store.load(id);
            BatchStore.Batch saved = store.editPage(batch, 0, loaded);
            String savedJson = new String(Files.readAllBytes(
                    new File(saved.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"edgeBendsV2\""), "O save grava edgeBendsV2.");
            check(!savedJson.contains("\"edgeBends\":"), "O save não regrava a chave antiga.");
            BatchStore.Edit reloaded = store.load(id).pages.get(0).edit;
            check(close(reloaded.edgeBends, expected),
                    "Carregar o lote salvo não converte as dobras duas vezes.");
        } finally {
            deleteTree(root);
        }
    }

    /**
     * Conversão que resultaria num contorno inválido (dobras opostas que se
     * cruzam depois de convertidas): as dobras são zeradas e os cantos
     * preservados.
     */
    private static void migrationV1InvalidConvertsToZero() throws Exception {
        File root = Files.createTempDirectory("edgebend-migration-zero-test").toFile();
        try {
            String id = "55555555-6666-7777-8888-999999999999";
            File dir = new File(root, id);
            dir.mkdirs();
            new File(dir, "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            String json = "{\"updated\": 1, \"title\": \"danfe\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true, "
                    + "\"corners\": [0.15, 0.25, 0.8, 0.18, 0.88, 0.82, 0.08, 0.9], \"turns\": 0, "
                    + "\"filter\": \"CLEAN\", \"edgeBends\": [0, 0.5, -0.5, 0, 0, 0, 0, 0]}]}";
            Files.write(new File(dir, "batch.json").toPath(), json.getBytes(StandardCharsets.UTF_8));
            BatchStore.Edit loaded = new BatchStore(root).load(id).pages.get(0).edit;
            check(loaded != null && close(loaded.edgeBends, new float[8]),
                    "Conversão inválida zera as dobras (cantos preservados).");
            check(close(loaded.corners, TILTED),
                    "Os cantos do lote são preservados mesmo com as dobras zeradas.");
        } finally {
            deleteTree(root);
        }
    }

    /** Inversa de uma homografia 3×3 pela adjunta. */
    private static double[] invertHomography(double[] h) {
        double a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7], i = h[8];
        double det = a * (e * i - f * hh) - b * (d * i - f * g) + c * (d * hh - e * g);
        if (det == 0) throw new AssertionError("Homografia sem inversa.");
        return new double[] {
            (e * i - f * hh) / det, (c * hh - b * i) / det, (b * f - c * e) / det,
            (f * g - d * i) / det, (a * i - c * g) / det, (c * d - a * f) / det,
            (d * hh - e * g) / det, (b * g - a * hh) / det, (a * e - b * d) / det};
    }

    private static float clampBend(float value) { return Math.max(-0.5f, Math.min(0.5f, value)); }

    private static double distance(float[] a, float[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    private static boolean close(float[] actual, float[] expected) {
        if (actual == null || expected == null || actual.length != expected.length) return false;
        for (int i = 0; i < actual.length; i++) {
            if (Math.abs(actual[i] - expected[i]) > 0.001f) return false;
        }
        return true;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        System.out.println("  ok: " + message);
    }

    private static void deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }
}
