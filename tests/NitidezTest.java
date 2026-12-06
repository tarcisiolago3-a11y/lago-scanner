package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Nitidez (1.56): unsharp mask por partes, inspirada no sharpEnhance do
 * CamScanner 7.30.5 (relatório Hopper §3.3). Ganho por partes sobre
 * d = src − ref (ref = box blur 3x3): d &lt; −20 dobra, −20…−10 mantém,
 * d &gt; −10 divide por 2; saída clamp(src + força × ganho, 0, 255); força
 * 1/2/4 por minDim (patamares 400/1600 px). A LUT do nativo não foi
 * extraída — aqui a LUT é a identidade com clamp (documentado no código).
 *
 * A exportação em PDF/JPEG com Bitmap de verdade NÃO roda em JVM
 * (android.graphics.Bitmap no android.jar é um stub): o caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho — aqui a matemática pura e
 * a persistência são verificadas.
 */
public final class NitidezTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(NitidezTest::gainPerPiece);
        failures += run(NitidezTest::clampAndStrength);
        failures += run(NitidezTest::edgeIsSharpened);
        failures += run(NitidezTest::filterPersistsPerPage);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) da Nitidez falharam.");
        System.out.println("Nitidez: 4 cenários passaram.");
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

    /** O ganho por partes é o especificado, nos três intervalos e nas bordas. */
    private static void gainPerPiece() {
        check(PaperCleanup.sharpenGain(-30) == -60, "ganho: -30 -> -60 (dobra).");
        check(PaperCleanup.sharpenGain(-21) == -42, "ganho: -21 -> -42 (dobra).");
        check(PaperCleanup.sharpenGain(-20) == -20, "ganho: -20 -> -20 (mantém, borda).");
        check(PaperCleanup.sharpenGain(-15) == -15, "ganho: -15 -> -15 (mantém).");
        check(PaperCleanup.sharpenGain(-10) == -10, "ganho: -10 -> -10 (mantém, borda).");
        check(PaperCleanup.sharpenGain(-9) == -5, "ganho: -9 -> -5 (metade, deslocamento aritmético).");
        check(PaperCleanup.sharpenGain(0) == 0, "ganho: 0 -> 0.");
        check(PaperCleanup.sharpenGain(10) == 5, "ganho: 10 -> 5 (metade).");
        check(PaperCleanup.sharpenGain(100) == 50, "ganho: 100 -> 50 (metade).");
        check(PaperCleanup.sharpenGain(255) == 127, "ganho: 255 -> 127 (metade).");
        System.out.println("  ganho: -30->-60, -20->-20, -15->-15, -10->-10, -9->-5, 0->0, 10->5, 100->50.");
    }

    /** O clamp segura os extremos e a força escala por minDim (1/2/4). */
    private static void clampAndStrength() {
        check(PaperCleanup.sharpenChannel(250, 200, 1) == 255,
                "clamp: 250 + 25 deve bater em 255 (saiu "
                        + PaperCleanup.sharpenChannel(250, 200, 1) + ").");
        check(PaperCleanup.sharpenChannel(5, 100, 1) == 0,
                "clamp: 5 - 190 deve bater em 0 (saiu "
                        + PaperCleanup.sharpenChannel(5, 100, 1) + ").");
        check(PaperCleanup.sharpenChannel(128, 128, 4) == 128,
                "Sem diferença (d = 0), a saída é a entrada, qualquer que seja a força.");
        check(PaperCleanup.sharpenStrength(300) == 1, "força: minDim 300 -> 1.");
        check(PaperCleanup.sharpenStrength(400) == 1, "força: minDim 400 -> 1 (patamar).");
        check(PaperCleanup.sharpenStrength(401) == 2, "força: minDim 401 -> 2.");
        check(PaperCleanup.sharpenStrength(1600) == 2, "força: minDim 1600 -> 2 (patamar).");
        check(PaperCleanup.sharpenStrength(1601) == 4, "força: minDim 1601 -> 4.");
        check(PaperCleanup.sharpenStrength(4800) == 4, "força: minDim 4800 -> 4.");
        System.out.println("  clamp: 250+25->255, 5-190->0; força: 300->1, 400->1, 401->2, 1600->2, 1601->4.");
    }

    /**
     * Borda conhecida: degrau 60 -> 200. O pixel escuro junto da borda
     * escurece (a referência inclui o lado claro), o pixel claro junto
     * da borda clareia, e o plano (longe da borda) não muda — d = 0.
     * A 1 px da borda o desfoque 3x3 ainda não alcança o outro lado, então
     * nada muda lá: o halo tem 1 px, sem contorno duplo.
     */
    private static void edgeIsSharpened() {
        int width = 60, height = 9;
        int[] row = new int[width];
        for (int x = 0; x < width; x++) row[x] = gray(x < 30 ? 60 : 200);
        int[] out = new int[width];
        PaperCleanup.applyNitidezRows(out, row, row, row, 1);
        int darkEdge = PaperCleanup.luminance(out[29]);
        int lightEdge = PaperCleanup.luminance(out[30]);
        int darkNear = PaperCleanup.luminance(out[28]);
        int lightNear = PaperCleanup.luminance(out[31]);
        int darkFlat = PaperCleanup.luminance(out[10]);
        int lightFlat = PaperCleanup.luminance(out[50]);
        System.out.println("  borda 60->200: escuro na borda " + darkEdge + " (era 60), claro na borda "
                + lightEdge + " (era 200); 1 px antes " + darkNear + ", 1 px depois " + lightNear
                + "; plano escuro " + darkFlat + ", plano claro " + lightFlat + ".");
        check(darkEdge == 0, "Nitidez: o pixel escuro na borda deve escurecer até 0 (saiu " + darkEdge + ").");
        check(lightEdge == 223, "Nitidez: o pixel claro na borda deve clarear para 223 (saiu "
                + lightEdge + ").");
        check(darkNear == 60 && lightNear == 200,
                "Nitidez: a 1 px da borda nada muda (halo de 1 px).");
        check(darkFlat == 60 && lightFlat == 200,
                "Nitidez: o plano não muda (d = 0).");
    }

    /**
     * Fluxo completo em JVM: lote com Nitidez, ordem e filtro por página
     * sobrevivem ao save/load (persistência por nome em batch.json). A
     * exportação em PDF/JPEG com Bitmap real não roda em JVM (stub) e fica
     * para o aparelho.
     */
    private static void filterPersistsPerPage() throws Exception {
        File root = Files.createTempDirectory("nitidez-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            check(ScanFilters.values()[ScanFilters.values().length - 1] == ScanFilters.NITIDEZ,
                    "Nitidez deve ser o último valor do enum.");
            check(ScanFilters.NITIDEZ.ordinal() == 17,
                    "Nitidez deve manter a posição 17 (os antigos não se deslocam).");
            check(ScanFilters.NITIDEZ.colorFilter() == null,
                    "Nitidez é adaptativa: colorFilter() deve ser nulo.");
            check(ScanFilters.NITIDEZ.title.equals("Nitidez"),
                    "O título da Nitidez na tira é 'Nitidez'.");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.NITIDEZ, ScanFilters.CLEAN));
            check(batch.pages.size() == 2, "Lote criado com 2 páginas.");
            check(batch.pages.get(0).filter == ScanFilters.NITIDEZ,
                    "A 1ª página guarda Nitidez.");
            check(batch.pages.get(1).filter == ScanFilters.CLEAN,
                    "A 2ª página guarda Papel limpo.");
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"NITIDEZ\""),
                    "batch.json persiste o filtro pelo nome NITIDEZ.");
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.pages.get(0).filter == ScanFilters.NITIDEZ,
                    "Nitidez da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.CLEAN,
                    "Papel limpo da 2ª página sobrevive ao save/load.");
            System.out.println("  fluxo: 2 páginas (Nitidez + Papel limpo), ordem e filtros "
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

    private static int gray(int value) {
        return 0xff000000 | value * 0x010101;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
