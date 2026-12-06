package br.folha.scanner;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/**
 * Testa a dobra do meio da borda (1.45, corrigida na 1.46) em JVM: a matemática pura vive em
 * PageGeometry/BookCurve e a persistência em BatchStore.Edit, então nada
 * aqui precisa de classes Android.
 */
public final class EdgeBendTest {
    public static void main(String[] args) throws Exception {
        bendIsZeroAtEndsAndMaxAtMiddle();
        deformFieldMatchesOutlineOnBoundary();
        deformFieldIsIdentityWithoutBends();
        smallBendIsValidHugeBendIsNot();
        rotateBendsMatchesRotatedCorners();
        rotateBendsFourTimesIsIdentity();
        unbendInvertsBend();
        bendsSurviveSaveLoad();
        legacyEditWithoutBendsLoadsAsStraight();
        System.out.println("Dobra do meio da borda passou.");
    }

    private static void bendIsZeroAtEndsAndMaxAtMiddle() {
        // Na 1.46 o contorno vive no quadrado unitário: os cantos são os do
        // quadrado, não os da foto.
        float[][] unit = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        float[] bends = {0.05f, -0.03f, 0, 0, 0, 0, 0, 0};
        for (int side = 0; side < 4; side++) {
            float[] start = PageGeometry.bentEdgePoint(bends, side, 0);
            float[] end = PageGeometry.bentEdgePoint(bends, side, 1);
            check(close(start, unit[side]),
                    "Lado " + side + ": desvio zero no início da borda.");
            check(close(end, unit[(side + 1) % 4]),
                    "Lado " + side + ": desvio zero no fim da borda.");
        }
        float[] mid = PageGeometry.edgeMidpoint(bends, 0);
        check(close(mid, new float[]{0.55f, -0.03f}),
                "Lado superior: no meio, o desvio é o deslocamento cheio (0.5+0.05, 0-0.03).");
        float[] quarter = PageGeometry.bentEdgePoint(bends, 0, 0.25f);
        float expected = (float) Math.sin(Math.PI * 0.25);
        check(Math.abs(quarter[0] - (0.25f + 0.05f * expected)) < 0.001f
                        && Math.abs(quarter[1] - (-0.03f * expected)) < 0.001f,
                "A dobra cresce com sin(pi*t): em t=0.25 vale sin(45°) do máximo.");
    }

    private static void deformFieldMatchesOutlineOnBoundary() {
        float[] bends = {0.05f, -0.03f, -0.02f, 0.04f, 0.01f, 0.02f, 0.03f, -0.01f};
        // Em cada borda, o campo interior coincide com o contorno desenhado:
        // os dois partem do mesmo quadrado unitário.
        for (int side = 0; side < 4; side++) {
            for (float t = 0; t <= 1.001f; t += 0.25f) {
                float[] onEdge = edgePointOnUnitSquare(side, t);
                float[] deformed = {onEdge[0], onEdge[1]};
                PageGeometry.deformPoint(bends, deformed);
                float[] outline = PageGeometry.bentEdgePoint(bends, side, t);
                check(close(deformed, outline),
                        "Lado " + side + " t=" + t + ": campo interior e contorno coincidem na borda.");
            }
        }
        // Os cantos não se movem com a dobra.
        for (float[] corner : new float[][]{{0, 0}, {1, 0}, {1, 1}, {0, 1}}) {
            float[] point = {corner[0], corner[1]};
            PageGeometry.deformPoint(bends, point);
            check(close(point, corner), "A dobra não desloca os cantos.");
        }
    }

    private static float[] edgePointOnUnitSquare(int side, float t) {
        switch (side) {
            case 0: return new float[]{t, 0};
            case 1: return new float[]{1, t};
            case 2: return new float[]{1 - t, 1};
            default: return new float[]{0, 1 - t};
        }
    }

    private static void deformFieldIsIdentityWithoutBends() {
        float[] point = {0.37f, 0.62f};
        PageGeometry.deformPoint(null, point);
        check(close(point, new float[]{0.37f, 0.62f}), "Sem dobras, o campo é identidade (nulo).");
        PageGeometry.deformPoint(new float[8], point);
        check(close(point, new float[]{0.37f, 0.62f}), "Sem dobras, o campo é identidade (zeros).");
        check(!PageGeometry.hasEdgeBends(null) && !PageGeometry.hasEdgeBends(new float[8]),
                "hasEdgeBends é falso sem deslocamento.");
        check(PageGeometry.hasEdgeBends(new float[]{0, 0, 0, 0, 0, 0, 0, 0.001f}),
                "hasEdgeBends é verdadeiro com qualquer deslocamento.");
    }

    private static void smallBendIsValidHugeBendIsNot() {
        float[] corners = {0.1f, 0.2f, 0.9f, 0.15f, 0.95f, 0.85f, 0.05f, 0.9f};
        check(PageGeometry.validBentOutline(corners, new float[8]),
                "Contorno sem dobra é válido.");
        check(PageGeometry.validBentOutline(corners, new float[]{0.05f, -0.03f, 0, 0, 0, 0, 0, 0}),
                "Dobra pequena para dentro é um polígono válido.");
        check(PageGeometry.validBentOutline(corners, new float[]{0, 0.5f, 0, 0, 0, 0, 0, 0}),
                "Dobra de 0.5 para baixo no meio superior ainda é válida.");
        check(!PageGeometry.validBentOutline(corners, new float[]{0, 0.5f, -0.4f, 0.1f, 0, 0, 0, 0}),
                "Dobras opostas que cruzam o contorno são inválidas.");
        check(!PageGeometry.validBentOutline(corners, new float[]{0, -0.8f, 0, 0, 0, 0, 0, 0}),
                "Dobra que empurra o meio para fora da foto é inválida.");
        check(!PageGeometry.validBentOutline(new float[]{0, 0, 1, 1, 1, 0, 0, 1}, new float[8]),
                "Cantos em gravata-borboleta continuam inválidos com a guarda da dobra.");
    }

    private static void rotateBendsMatchesRotatedCorners() {
        float[] corners = {0.1f, 0.2f, 0.9f, 0.15f, 0.95f, 0.85f, 0.05f, 0.9f};
        float[] bends = {0.05f, -0.03f, -0.02f, 0.04f, 0.01f, 0.02f, 0.03f, -0.01f};
        float[] rotatedBends = PageGeometry.rotateBends(bends);
        for (int side = 0; side < 4; side++) {
            float[] before = PageGeometry.edgeMidpoint(bends, side);
            // O mesmo giro aplicado aos cantos: (x, y) -> (1-y, x).
            float[] expected = {1 - before[1], before[0]};
            float[] after = PageGeometry.edgeMidpoint(rotatedBends, (side + 1) % 4);
            check(close(expected, after),
                    "Girar move o meio dobrado do lado " + side + " para o lado " + ((side + 1) % 4) + ".");
        }
    }

    private static void rotateBendsFourTimesIsIdentity() {
        float[] bends = {0.05f, -0.03f, -0.02f, 0.04f, 0.01f, 0.02f, 0.03f, -0.01f};
        float[] rotated = bends;
        for (int i = 0; i < 4; i++) rotated = PageGeometry.rotateBends(rotated);
        check(close(rotated, bends), "Quatro giros de 90° devolvem as dobras originais.");
    }

    private static void unbendInvertsBend() {
        BookCurve[] curves = {new BookCurve(false, 0.12f, -0.07f), new BookCurve(true, -0.2f, 0.2f)};
        float[][] samples = {{0.2f, 0.3f}, {0.5f, 0.5f}, {0.9f, 0.1f}, {0.05f, 0.95f}};
        for (BookCurve curve : curves) {
            for (float[] sample : samples) {
                float[] point = {sample[0], sample[1]};
                curve.bend(point);
                curve.unbend(point);
                check(close(point, sample), "unbend desfaz bend (curva " + curve.vertical + ").");
            }
        }
        BookCurve flat = BookCurve.FLAT;
        float[] point = {0.4f, 0.6f};
        flat.bend(point);
        flat.unbend(point);
        check(close(point, new float[]{0.4f, 0.6f}), "unbend da curva plana é identidade.");
    }

    private static void bendsSurviveSaveLoad() throws Exception {
        File root = Files.createTempDirectory("edgebend-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File photo = new File(root, "foto.jpg");
            Files.write(photo.toPath(), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 1, 2, 3});
            float[] corners = {0.1f, 0.2f, 0.9f, 0.15f, 0.95f, 0.85f, 0.05f, 0.9f};
            float[] bends = {0.05f, -0.03f, -0.02f, 0.04f, 0, 0, 0, 0};
            BatchStore.Edit edit = new BatchStore.Edit(corners, 1, ScanFilters.CLEAN,
                    BookCurve.FLAT, 0, bends);
            BatchStore.Batch batch = store.createSingle(photo, edit);
            BatchStore.Edit loaded = store.load(batch.id()).pages.get(0).edit;
            check(loaded != null && close(loaded.edgeBends, bends),
                    "As dobras sobrevivem ao save/load.");
            String json = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(json.contains("\"edgeBendsV2\""), "batch.json grava o campo edgeBendsV2.");
            check(!json.contains("\"edgeBends\":"), "batch.json não grava mais a chave antiga edgeBends.");
            // Edit sem dobras não grava o campo (lotes antigos continuam iguais).
            BatchStore.Edit flat = new BatchStore.Edit(corners, 0, ScanFilters.CLEAN);
            BatchStore.Batch plain = store.createSingle(photo, flat);
            String plainJson = new String(Files.readAllBytes(
                    new File(plain.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(!plainJson.contains("edgeBends"), "Edit sem dobra não grava edgeBends.");
            check(close(store.load(plain.id()).pages.get(0).edit.edgeBends, new float[8]),
                    "Edit sem dobra carrega com dobras zero.");
        } finally {
            deleteTree(root);
        }
    }

    private static void legacyEditWithoutBendsLoadsAsStraight() throws Exception {
        File root = Files.createTempDirectory("edgebend-legacy-test").toFile();
        try {
            String id = "33333333-4444-5555-6666-777777777777";
            File dir = new File(root, id);
            dir.mkdirs();
            new File(dir, "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            String json = "{\"updated\": 1, \"title\": \"antigo\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true, "
                    + "\"corners\": [0.1, 0.2, 0.9, 0.15, 0.95, 0.85, 0.05, 0.9], \"turns\": 0, "
                    + "\"filter\": \"CLEAN\"}]}";
            Files.write(new File(dir, "batch.json").toPath(), json.getBytes(StandardCharsets.UTF_8));
            BatchStore.Edit loaded = new BatchStore(root).load(id).pages.get(0).edit;
            check(loaded != null, "Lote antigo sem edgeBends carrega o edit.");
            check(close(loaded.edgeBends, new float[8]),
                    "Edição antiga sem o campo abre como borda reta (dobras zero).");
            check(PageGeometry.validBentOutline(loaded.corners, loaded.edgeBends),
                    "O contorno da edição antiga é válido.");
        } finally {
            deleteTree(root);
        }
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
