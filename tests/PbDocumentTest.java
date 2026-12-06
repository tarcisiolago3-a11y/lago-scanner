package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * PB Documento (1.50): curva tonal, normalização de iluminação, traços
 * finos e persistência do filtro por página.
 *
 * A curva é exata (limites 150/240, expoente 1/1,2); o que os cenários
 * medem é a normalização flat-field e o comportamento em traços fracos.
 * A exportação em PDF/JPEG com Bitmap de verdade NÃO roda em JVM
 * (android.graphics.Bitmap no android.jar é um stub): o caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho — aqui a persistência e a
 * lógica por linhas são verificadas.
 */
public final class PbDocumentTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(PbDocumentTest::curveIsExact);
        failures += run(PbDocumentTest::illuminationIsNormalized);
        failures += run(PbDocumentTest::fineTracesAreCompared);
        failures += run(PbDocumentTest::filterPersistsPerPage);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) do PB Documento falharam.");
        System.out.println("PB Documento: 4 cenários passaram.");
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

    /** A curva é a especificada: seis valores exatos, monotônica, faixa 0–255. */
    private static void curveIsExact() {
        check(PaperCleanup.pbDocumentCurve(0) == 0, "curva: 0 -> 0.");
        check(PaperCleanup.pbDocumentCurve(150) == 0, "curva: 150 -> 0.");
        check(PaperCleanup.pbDocumentCurve(151) == 6, "curva: 151 -> 6 (saiu "
                + PaperCleanup.pbDocumentCurve(151) + ").");
        check(PaperCleanup.pbDocumentCurve(239) == 253, "curva: 239 -> 253 (saiu "
                + PaperCleanup.pbDocumentCurve(239) + ").");
        check(PaperCleanup.pbDocumentCurve(240) == 255, "curva: 240 -> 255.");
        check(PaperCleanup.pbDocumentCurve(255) == 255, "curva: 255 -> 255.");
        int previous = -1;
        for (int tone = 0; tone < 256; tone++) {
            int out = PaperCleanup.pbDocumentCurve(tone);
            check(out >= 0 && out <= 255, "curva: saída fora de 0–255 no tom " + tone + ".");
            check(out >= previous, "curva: não monotônica no tom " + tone + " (" + out + " < " + previous + ").");
            previous = out;
        }
        System.out.println("  curva: 0->0, 150->0, 151->6, 239->253, 240->255, 255->255; monotônica em 0–255.");
    }

    /**
     * Iluminação: o mesmo texto numa área clara e noutra sombreada. O papel
     * tem gradiente 240 -> 150; antes, o fundo varia 90 níveis; depois, o
     * papel fica branco nas duas regiões e a tinta (cinza 40) preta nas duas.
     */
    private static void illuminationIsNormalized() {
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
        int[] out = applyPb(page, width, height);
        int paperLeft = PaperCleanup.luminance(out[60 * width + 10]);
        int paperMid = PaperCleanup.luminance(out[60 * width + 100]);
        int paperRight = PaperCleanup.luminance(out[60 * width + 190]);
        int inkLeft = PaperCleanup.luminance(out[60 * width + 30]);
        int inkRight = PaperCleanup.luminance(out[60 * width + 170]);
        int afterSpread = Math.max(paperLeft, Math.max(paperMid, paperRight))
                - Math.min(paperLeft, Math.min(paperMid, paperRight));
        System.out.println("  iluminação: fundo antes varia " + beforeSpread + " níveis (240->150); depois varia "
                + afterSpread + " (papel esq. " + paperLeft + ", meio " + paperMid + ", dir. " + paperRight
                + "); tinta esq. " + inkLeft + ", tinta dir. " + inkRight + ".");
        check(paperLeft == 255 && paperMid == 255 && paperRight == 255,
                "PB Documento: o papel deve ficar branco nas três regiões.");
        check(inkLeft == 0 && inkRight == 0,
                "PB Documento: a tinta deve ficar preta na área clara e na sombreada.");
    }

    /**
     * Traços finos: compara Original, Preto e branco e PB Documento em
     * lápis claro, texto pequeno (1 px) e impressão desbotada. O PB
     * Documento é mais exigente com traço fraco que o Preto e branco — a
     * curva só escurece o que está bem abaixo do papel local — e isso fica
     * registrado aqui em números, sem mudar a curva.
     */
    private static void fineTracesAreCompared() {
        int width = 144, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        for (int y = 20; y < 100; y++) {
            page[y * width + 40] = gray(205);
            page[y * width + 41] = gray(205);
            page[y * width + 80] = gray(215);
            page[y * width + 81] = gray(215);
            page[y * width + 110] = gray(60); // texto pequeno, traço de 1 px
            page[y * width + 120] = gray(170);
            page[y * width + 121] = gray(170);
            page[y * width + 122] = gray(170); // impressão desbotada
        }
        page[60 * width + 60] = 0xfff1d34b; // marca-texto amarelo (só medido)
        int[] pb = applyPb(page, width, height);
        int[] bw = applyBw(page, width, height);
        int row = 60 * width;
        int pbPencil205 = PaperCleanup.luminance(pb[row + 40]);
        int bwPencil205 = PaperCleanup.luminance(bw[row + 40]);
        int pbPencil215 = PaperCleanup.luminance(pb[row + 80]);
        int bwPencil215 = PaperCleanup.luminance(bw[row + 80]);
        int pbSmall = PaperCleanup.luminance(pb[row + 110]);
        int bwSmall = PaperCleanup.luminance(bw[row + 110]);
        int pbFaded = PaperCleanup.luminance(pb[row + 121]);
        int bwFaded = PaperCleanup.luminance(bw[row + 121]);
        int pbPaper = PaperCleanup.luminance(pb[row + 10]);
        int pbYellow = PaperCleanup.luminance(pb[row + 60]);
        int bwYellow = PaperCleanup.luminance(bw[row + 60]);
        System.out.println("  traços finos (Original -> PB Doc / Preto e branco): lápis 205 -> "
                + pbPencil205 + " / " + bwPencil205 + "; lápis 215 -> " + pbPencil215 + " / " + bwPencil215
                + "; texto 1 px (60) -> " + pbSmall + " / " + bwSmall + "; impressão desbotada (170) -> "
                + pbFaded + " / " + bwFaded + "; papel -> " + pbPaper
                + "; marca-texto amarelo -> " + pbYellow + " / " + bwYellow + " (só medido).");
        check(pbPaper == 255, "PB Documento: o papel deve ficar branco.");
        check(pbSmall == 0 && bwSmall == 0, "Texto pequeno de 1 px deve ficar preto nos dois filtros.");
        check(pbPencil205 <= 215, "PB Documento: o lápis 205 não pode sumir (saiu " + pbPencil205 + ").");
        check(pbPencil215 <= 235, "PB Documento: o lápis 215 não pode sumir (saiu " + pbPencil215 + ").");
        check(bwPencil205 <= 160 && bwPencil215 <= 200,
                "Preto e branco: o lápis fraco continua visível (205 -> " + bwPencil205
                        + ", 215 -> " + bwPencil215 + ").");
        check(pbFaded >= 90 && pbFaded <= 120,
                "PB Documento: a impressão desbotada fica cinza intermediário (saiu " + pbFaded + ").");
        check(bwFaded == 0, "Preto e branco: a impressão desbotada fica preta.");
    }

    /**
     * Fluxo completo em JVM: duas páginas com filtros diferentes, ordem e
     * filtro por página sobrevivem ao save/load (persistência por nome em
     * batch.json); editPage sincroniza o filtro. A exportação em PDF/JPEG
     * com Bitmap real não roda em JVM (stub) e fica para o aparelho.
     */
    private static void filterPersistsPerPage() throws Exception {
        File root = Files.createTempDirectory("pbdocument-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            check(ScanFilters.PB_DOCUMENT.ordinal() == 11,
                    "PB Documento deve manter a posição 11 (os filtros novos não deslocam os antigos).");
            check(ScanFilters.PB_DOCUMENT.colorFilter() == null,
                    "PB Documento é adaptativo: colorFilter() deve ser nulo.");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.PB_DOCUMENT, ScanFilters.BLACK_WHITE));
            check(batch.pages.size() == 2, "Lote criado com 2 páginas.");
            check(batch.pages.get(0).filter == ScanFilters.PB_DOCUMENT,
                    "A 1ª página guarda PB Documento.");
            check(batch.pages.get(1).filter == ScanFilters.BLACK_WHITE,
                    "A 2ª página guarda Preto e branco.");
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"PB_DOCUMENT\""),
                    "batch.json persiste o filtro pelo nome PB_DOCUMENT.");
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.pages.get(0).filter == ScanFilters.PB_DOCUMENT,
                    "PB Documento da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.BLACK_WHITE,
                    "Preto e branco da 2ª página sobrevive ao save/load.");
            check(loaded.pages.get(0).source.getName().equals(batch.pages.get(0).source.getName())
                    && loaded.pages.get(1).source.getName().equals(batch.pages.get(1).source.getName()),
                    "A ordem das páginas sobrevive ao save/load.");
            float[] corners = {0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f};
            BatchStore.Batch edited = store.editPage(loaded, 1,
                    new BatchStore.Edit(corners, 0, ScanFilters.PB_DOCUMENT));
            check(store.load(edited.id()).pages.get(1).filter == ScanFilters.PB_DOCUMENT,
                    "editPage sincroniza o filtro da 2ª página para PB Documento.");
            System.out.println("  fluxo: 2 páginas (PB Documento + Preto e branco), ordem e filtros "
                    + "sobrevivem ao save/load; exportação PDF/JPEG só no aparelho (Bitmap é stub em JVM).");
        } finally {
            deleteTree(root);
        }
    }

    private static int[] applyPb(int[] page, int width, int height) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            cleanup.applyPbDocumentRow(row, y, height);
            System.arraycopy(row, 0, out, y * width, width);
        }
        return out;
    }

    private static int[] applyBw(int[] page, int width, int height) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            cleanup.applyBlackWhiteRow(row, y, height);
            System.arraycopy(row, 0, out, y * width, width);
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
