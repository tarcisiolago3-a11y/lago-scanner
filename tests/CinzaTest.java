package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Cinza (luma) (1.56): tons de cinza pela luminância padrão BT.601
 * (Y = 0,299·R + 0,587·G + 0,114·B). Implementação própria padrão — a
 * folha grey do CamScanner (caso 3 do switch, sub_123c0) NÃO foi
 * descompilada, então isto não é cópia dela. O app já tinha um "Cinza"
 * (GRAY, matriz de saturação 0 com coeficientes do Android); o novo se
 * chama "Cinza (luma)" na tira para os dois não terem o mesmo nome.
 *
 * A exportação em PDF/JPEG com Bitmap de verdade NÃO roda em JVM
 * (android.graphics.Bitmap no android.jar é um stub): o caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho — aqui a matemática pura e
 * a persistência são verificadas.
 */
public final class CinzaTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(CinzaTest::luminanceFormulaIsExact);
        failures += run(CinzaTest::outputIsGray);
        failures += run(CinzaTest::filterPersistsPerPage);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) do Cinza falharam.");
        System.out.println("Cinza: 3 cenários passaram.");
    }

    private static int run(ThrowingRunnable scenario) {
        try {
            scenario.run();
            return 0;
        } catch (AssertionError | Exception e) {
            System.out.println("  FALHOU: " + e.getMessage());
            return 1;
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    /** A luminância é a fórmula BT.601, com arredondamento para o inteiro mais próximo. */
    private static void luminanceFormulaIsExact() {
        check(PaperCleanup.cinzaLuminance(255, 0, 0) == 76,
                "luma: vermelho puro -> 76 (saiu " + PaperCleanup.cinzaLuminance(255, 0, 0) + ").");
        check(PaperCleanup.cinzaLuminance(0, 255, 0) == 150,
                "luma: verde puro -> 150 (saiu " + PaperCleanup.cinzaLuminance(0, 255, 0) + ").");
        check(PaperCleanup.cinzaLuminance(0, 0, 255) == 29,
                "luma: azul puro -> 29 (saiu " + PaperCleanup.cinzaLuminance(0, 0, 255) + ").");
        check(PaperCleanup.cinzaLuminance(128, 128, 128) == 128, "luma: cinza 128 -> 128.");
        check(PaperCleanup.cinzaLuminance(255, 255, 255) == 255, "luma: branco -> 255.");
        check(PaperCleanup.cinzaLuminance(0, 0, 0) == 0, "luma: preto -> 0.");
        check(PaperCleanup.cinzaLuminance(200, 60, 60) == 102,
                "luma: (200,60,60) -> 102 (saiu " + PaperCleanup.cinzaLuminance(200, 60, 60) + ").");
        check(PaperCleanup.cinzaLuminance(60, 80, 200) == 88,
                "luma: (60,80,200) -> 88 (saiu " + PaperCleanup.cinzaLuminance(60, 80, 200) + ").");
        System.out.println("  fórmula: (255,0,0)->76, (0,255,0)->150, (0,0,255)->29, (200,60,60)->102, "
                + "(60,80,200)->88, cinza 128->128.");
    }

    /** A saída é cinza em cada pixel (R=G=B) e vale a fórmula, em cores variadas. */
    private static void outputIsGray() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        int[][] samples = {
                {200, 60, 60}, {60, 80, 200}, {240, 200, 60}, {180, 40, 140},
                {40, 160, 90}, {230, 120, 30}, {90, 90, 180}, {255, 0, 0}, {0, 200, 200}
        };
        Arrays.fill(page, gray(240));
        for (int i = 0; i < samples.length; i++) {
            int x0 = 15 + i * 20;
            for (int y = 20; y < 100; y++) {
                for (int x = x0; x < x0 + 14; x++) {
                    page[y * width + x] = rgb(samples[i][0], samples[i][1], samples[i][2]);
                }
            }
        }
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            cleanup.applyCinzaRow(row, y, height);
            System.arraycopy(row, 0, out, y * width, width);
        }
        int worstDiff = 0;
        for (int i = 0; i < samples.length; i++) {
            int x = 15 + i * 20 + 7;
            int pixel = out[60 * width + x];
            int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
            check(r == g && g == b, "Cinza: a amostra " + i + " deve sair cinza (saiu "
                    + r + "," + g + "," + b + ").");
            int expected = PaperCleanup.cinzaLuminance(samples[i][0], samples[i][1], samples[i][2]);
            int diff = Math.abs(r - expected);
            if (diff > worstDiff) worstDiff = diff;
            check(r == expected, "Cinza: a amostra " + i + " deve valer a fórmula (" + expected
                    + ", saiu " + r + ").");
        }
        int paper = out[60 * width + 10];
        check(paper == 0xfff0f0f0, "Cinza: o papel 240 continua 240 (saiu " + paper + ").");
        System.out.println("  saída: 9 cores saem cinza (R=G=B) com a fórmula exata; papel 240 -> 240.");
    }

    /**
     * Fluxo completo em JVM: lote com Cinza, ordem e filtro por página
     * sobrevivem ao save/load (persistência por nome em batch.json). A
     * exportação em PDF/JPEG com Bitmap real não roda em JVM (stub) e fica
     * para o aparelho.
     */
    private static void filterPersistsPerPage() throws Exception {
        File root = Files.createTempDirectory("cinza-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            check(ScanFilters.CINZA.ordinal() == 15,
                    "Cinza deve manter a posição 15 (os antigos não se deslocam).");
            check(ScanFilters.CINZA.colorFilter() == null,
                    "Cinza é adaptativo: colorFilter() deve ser nulo.");
            check(ScanFilters.CINZA.title.equals("Cinza (luma)"),
                    "O título do Cinza na tira é 'Cinza (luma)' — o 'Cinza' simples já existe (GRAY).");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.CINZA, ScanFilters.CLEAN));
            check(batch.pages.size() == 2, "Lote criado com 2 páginas.");
            check(batch.pages.get(0).filter == ScanFilters.CINZA,
                    "A 1ª página guarda Cinza.");
            check(batch.pages.get(1).filter == ScanFilters.CLEAN,
                    "A 2ª página guarda Papel limpo.");
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"CINZA\""),
                    "batch.json persiste o filtro pelo nome CINZA.");
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.pages.get(0).filter == ScanFilters.CINZA,
                    "Cinza da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.CLEAN,
                    "Papel limpo da 2ª página sobrevive ao save/load.");
            System.out.println("  fluxo: 2 páginas (Cinza + Papel limpo), ordem e filtros "
                    + "sobrevivem ao save/load; exportação PDF/JPEG só no aparelho (Bitmap é stub em JVM).");
        } finally {
            deleteTree(root);
        }
    }

    private static File photo(File root, String name) throws Exception {
        File file = new File(root, name);
        Files.write(file.toPath(), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 1, 2, 3});
        return file;
    }

    private static void deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private static int rgb(int r, int g, int b) {
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private static int gray(int value) {
        return 0xff000000 | value * 0x010101;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
