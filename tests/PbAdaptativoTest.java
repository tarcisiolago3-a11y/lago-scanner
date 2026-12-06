package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * PB Adaptativo (1.56): limiar adaptativo de Bradley sobre grayscale
 * 8-bit, imagem integral em float32, fator 0,85 (o parâmetro recuperado
 * do ThresholdIntegral do CamScanner 7.30.5, relatório Hopper §3.4).
 * Pixel é tinta se valor &lt; 0,85 × média local da janela; senão, papel.
 * Raio da janela = max(8, minDim/16) — o parâmetro inteiro do nativo não
 * foi recuperado; fica em constante nomeada para ajuste futuro.
 *
 * A exportação em PDF/JPEG com Bitmap de verdade NÃO roda em JVM
 * (android.graphics.Bitmap no android.jar é um stub): o caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho — aqui a matemática pura e
 * a persistência são verificadas.
 */
public final class PbAdaptativoTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(PbAdaptativoTest::factorIs085);
        failures += run(PbAdaptativoTest::radiusRule);
        failures += run(PbAdaptativoTest::thresholdPixelBoundary);
        failures += run(PbAdaptativoTest::gradientInkAndPaper);
        failures += run(PbAdaptativoTest::filterPersistsPerPage);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) do PB Adaptativo falharam.");
        System.out.println("PB Adaptativo: 5 cenários passaram.");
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

    /** O fator é exatamente 0,85 — o parâmetro recuperado do nativo. */
    private static void factorIs085() {
        check(Math.abs(AdaptiveBinarizer.THRESHOLD_FACTOR - 0.85) < 1e-9,
                "O fator do limiar deve ser exatamente 0,85 (é "
                        + AdaptiveBinarizer.THRESHOLD_FACTOR + ").");
        System.out.println("  fator: 0,85 exato.");
    }

    /** O raio é max(8, minDim/16): 8 no mínimo, 30 na prévia, 187 numa foto de 3000 px. */
    private static void radiusRule() {
        check(AdaptiveBinarizer.windowRadius(100) == 8, "raio: minDim 100 -> 8 (mínimo).");
        check(AdaptiveBinarizer.windowRadius(160) == 10, "raio: minDim 160 -> 10.");
        check(AdaptiveBinarizer.windowRadius(480) == 30, "raio: minDim 480 -> 30.");
        check(AdaptiveBinarizer.windowRadius(3000) == 187, "raio: minDim 3000 -> 187.");
        check(AdaptiveBinarizer.windowRadius(4800) == 300, "raio: minDim 4800 -> 300.");
        System.out.println("  raio: 100->8, 160->10, 480->30, 3000->187, 4800->300.");
    }

    /** A fronteira do limiar: abaixo de 0,85 × média é tinta; em cima, é papel. */
    private static void thresholdPixelBoundary() {
        check(AdaptiveBinarizer.thresholdPixel(100, 200f) == 0,
                "limiar: 100 < 0,85×200 (170) deve ser tinta.");
        check(AdaptiveBinarizer.thresholdPixel(169, 200f) == 0,
                "limiar: 169 < 170 deve ser tinta.");
        check(AdaptiveBinarizer.thresholdPixel(170, 200f) == 255,
                "limiar: 170 = 0,85×200 não é tinta (é papel).");
        check(AdaptiveBinarizer.thresholdPixel(180, 200f) == 255,
                "limiar: 180 > 170 deve ser papel.");
        check(AdaptiveBinarizer.thresholdPixel(0, 200f) == 0,
                "limiar: 0 é tinta.");
        check(AdaptiveBinarizer.thresholdPixel(255, 200f) == 255,
                "limiar: 255 é papel.");
        System.out.println("  fronteira: 100->tinta, 169->tinta, 170->papel, 180->papel.");
    }

    /**
     * Iluminação desigual: o mesmo texto numa área clara e noutra
     * sombreada. O papel tem gradiente 240 -> 150; a tinta (cinza 40)
     * fica preta nas duas regiões e o papel fica branco nas duas — o
     * limiar se adapta à luz local. A saída é binária (só 0 ou 255).
     */
    private static void gradientInkAndPaper() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                page[y * width + x] = gray(240 - (90 * x / width));
            }
        }
        for (int y = 20; y < 100; y++) {
            page[y * width + 30] = gray(40);
            page[y * width + 31] = gray(40);
            page[y * width + 170] = gray(40);
            page[y * width + 171] = gray(40);
        }
        int beforeSpread = PaperCleanup.luminance(page[60 * width + 10])
                - PaperCleanup.luminance(page[60 * width + 190]);
        int[] out = applyAdaptive(page, width, height);
        int paperLeft = PaperCleanup.luminance(out[60 * width + 10]);
        int paperMid = PaperCleanup.luminance(out[60 * width + 100]);
        int paperRight = PaperCleanup.luminance(out[60 * width + 190]);
        int inkLeft = PaperCleanup.luminance(out[60 * width + 30]);
        int inkRight = PaperCleanup.luminance(out[60 * width + 170]);
        boolean binary = true;
        for (int pixel : out) {
            int value = PaperCleanup.luminance(pixel);
            if (value != 0 && value != 255) { binary = false; break; }
        }
        System.out.println("  iluminação: fundo antes varia " + beforeSpread + " níveis (240->150); depois, papel "
                + "esq. " + paperLeft + ", meio " + paperMid + ", dir. " + paperRight + "; tinta esq. "
                + inkLeft + ", tinta dir. " + inkRight + "; saída binária: " + binary + ".");
        check(paperLeft == 255 && paperMid == 255 && paperRight == 255,
                "PB Adaptativo: o papel deve ficar branco nas três regiões.");
        check(inkLeft == 0 && inkRight == 0,
                "PB Adaptativo: a tinta deve ficar preta na área clara e na sombreada.");
        check(binary, "PB Adaptativo: a saída deve ser binária (só 0 ou 255).");
    }

    /**
     * Fluxo completo em JVM: lote com PB Adaptativo, ordem e filtro por
     * página sobrevivem ao save/load (persistência por nome em batch.json).
     * A exportação em PDF/JPEG com Bitmap real não roda em JVM (stub) e
     * fica para o aparelho.
     */
    private static void filterPersistsPerPage() throws Exception {
        File root = Files.createTempDirectory("pbadaptativo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            check(ScanFilters.PB_ADAPTATIVO.ordinal() == 14,
                    "PB Adaptativo deve manter a posição 14 (os antigos não se deslocam).");
            check(ScanFilters.PB_ADAPTATIVO.colorFilter() == null,
                    "PB Adaptativo é adaptativo: colorFilter() deve ser nulo.");
            check(ScanFilters.PB_ADAPTATIVO.title.equals("PB Adaptativo"),
                    "O título do PB Adaptativo na tira é 'PB Adaptativo'.");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.PB_ADAPTATIVO, ScanFilters.CLEAN));
            check(batch.pages.size() == 2, "Lote criado com 2 páginas.");
            check(batch.pages.get(0).filter == ScanFilters.PB_ADAPTATIVO,
                    "A 1ª página guarda PB Adaptativo.");
            check(batch.pages.get(1).filter == ScanFilters.CLEAN,
                    "A 2ª página guarda Papel limpo.");
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"PB_ADAPTATIVO\""),
                    "batch.json persiste o filtro pelo nome PB_ADAPTATIVO.");
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.pages.get(0).filter == ScanFilters.PB_ADAPTATIVO,
                    "PB Adaptativo da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.CLEAN,
                    "Papel limpo da 2ª página sobrevive ao save/load.");
            System.out.println("  fluxo: 2 páginas (PB Adaptativo + Papel limpo), ordem e filtros "
                    + "sobrevivem ao save/load; exportação PDF/JPEG só no aparelho (Bitmap é stub em JVM).");
        } finally {
            deleteTree(root);
        }
    }

    /** Aplica o PB Adaptativo a uma imagem em int[] (o mesmo fluxo em streaming do ScanFilters). */
    private static int[] applyAdaptive(int[] page, int width, int height) {
        int radius = AdaptiveBinarizer.windowRadius(Math.min(width, height));
        AdaptiveBinarizer binarizer = new AdaptiveBinarizer(width, height, radius);
        int[] out = new int[width * height];
        int[] gray = new int[width];
        int[] rowOut = new int[width];
        int nextOutput = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) gray[x] = PaperCleanup.luminance(page[y * width + x]);
            binarizer.feedRow(y, gray);
            while (nextOutput < height && binarizer.canOutput(nextOutput)) {
                for (int x = 0; x < width; x++) {
                    gray[x] = PaperCleanup.luminance(page[nextOutput * width + x]);
                }
                binarizer.outputRow(nextOutput, gray, rowOut);
                System.arraycopy(rowOut, 0, out, nextOutput * width, width);
                nextOutput++;
            }
        }
        return out;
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
