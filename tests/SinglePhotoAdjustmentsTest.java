package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/**
 * Persistência dos ajustes do Edit na foto única / foto importada (1.54,
 * Frente 1): o Edit carrega Brilho / Contraste / Detalhe (0–100, 50 =
 * neutro), gravados em batch.json com chaves próprias ("editBrightness" /
 * "editContrast" / "editDetail") — nunca as chaves da Page, que já existem.
 * O createSingle transfere os ajustes do Edit para a Page do lote de 1
 * página; na página de lote, a Page é a única fonte de ajustes
 * (renderAdjustments), sem somar com o Edit guardado.
 */
public final class SinglePhotoAdjustmentsTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(SinglePhotoAdjustmentsTest::editRoundTrip);
        failures += run(SinglePhotoAdjustmentsTest::neutralWritesNoKeys);
        failures += run(SinglePhotoAdjustmentsTest::outOfRangeIsClampedOnLoad);
        failures += run(SinglePhotoAdjustmentsTest::createSingleTransfersAdjustments);
        failures += run(SinglePhotoAdjustmentsTest::createSingleNeutralStaysNeutral);
        failures += run(SinglePhotoAdjustmentsTest::editPageUsesEditAdjustments);
        failures += run(SinglePhotoAdjustmentsTest::renderAdjustmentsPicksOneSource);
        failures += run(SinglePhotoAdjustmentsTest::withAdjustmentsKeepsGeometry);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) da foto única falharam.");
        System.out.println("Ajustes da foto única: 8 cenários passaram.");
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

    /** Edit 70/60/80 sobrevive a save/load, com as chaves próprias no batch.json. */
    private static void editRoundTrip() throws Exception {
        File root = Files.createTempDirectory("single-photo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            BatchStore.Edit edit = adjustedEdit(70, 60, 80);
            BatchStore.Batch batch = store.append(null, Collections.singletonList(photo(root, "foto.jpg")),
                    Collections.singletonList(edit), null);
            String savedJson = readBatchJson(batch);
            check(savedJson.contains("\"editBrightness\":70")
                            && savedJson.contains("\"editContrast\":60")
                            && savedJson.contains("\"editDetail\":80"),
                    "batch.json contém editBrightness/editContrast/editDetail 70/60/80.");
            BatchStore.Edit loaded = store.load(batch.id()).pages.get(0).edit;
            check(loaded != null, "O Edit sobrevive ao save/load.");
            check(loaded.brightness == 70 && loaded.contrast == 60 && loaded.detail == 80,
                    "Edit 70/60/80 sobrevive ao save/load (saiu " + loaded.brightness + "/"
                            + loaded.contrast + "/" + loaded.detail + ").");
            check(loaded.turns == 1 && loaded.filter == ScanFilters.CLEAN,
                    "A geometria do Edit (turns, filtro) sobrevive junto com os ajustes.");
            System.out.println("  round-trip: Edit 70/60/80 salvo com chaves editBrightness etc. "
                    + "e carregado igual; geometria preservada.");
        } finally {
            deleteTree(root);
        }
    }

    /** Edit neutro 50/50/50 não grava as chaves (lote antigo continua limpo) e carrega 50/50/50. */
    private static void neutralWritesNoKeys() throws Exception {
        File root = Files.createTempDirectory("single-photo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            BatchStore.Batch batch = store.append(null, Collections.singletonList(photo(root, "foto.jpg")),
                    Collections.singletonList(new BatchStore.Edit(corners(), 0, ScanFilters.CLEAN)), null);
            String savedJson = readBatchJson(batch);
            check(!savedJson.contains("editBrightness") && !savedJson.contains("editContrast")
                            && !savedJson.contains("editDetail"),
                    "Edit neutro não grava editBrightness/editContrast/editDetail no batch.json.");
            BatchStore.Edit loaded = store.load(batch.id()).pages.get(0).edit;
            check(loaded.brightness == 50 && loaded.contrast == 50 && loaded.detail == 50,
                    "Edit antigo sem as chaves carrega 50/50/50 (saiu " + loaded.brightness + "/"
                            + loaded.contrast + "/" + loaded.detail + ").");
            System.out.println("  neutro: sem chaves no batch.json; Edit antigo carrega 50/50/50.");
        } finally {
            deleteTree(root);
        }
    }

    /** Valores fora de 0–100 no batch.json são limitados na carga (-20 vira 0, 140 vira 100). */
    private static void outOfRangeIsClampedOnLoad() throws Exception {
        File root = Files.createTempDirectory("single-photo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            BatchStore.Batch batch = store.append(null, Collections.singletonList(photo(root, "foto.jpg")),
                    Collections.singletonList(adjustedEdit(70, 60, 80)), null);
            File metadata = new File(batch.directory, "batch.json");
            String savedJson = new String(Files.readAllBytes(metadata.toPath()), StandardCharsets.UTF_8);
            savedJson = savedJson.replace("\"editBrightness\":70", "\"editBrightness\":-20")
                    .replace("\"editContrast\":60", "\"editContrast\":140");
            Files.write(metadata.toPath(), savedJson.getBytes(StandardCharsets.UTF_8));
            BatchStore.Edit loaded = store.load(batch.id()).pages.get(0).edit;
            check(loaded.brightness == 0 && loaded.contrast == 100 && loaded.detail == 80,
                    "Fora de faixa limita na carga: -20 -> 0, 140 -> 100 (saiu " + loaded.brightness + "/"
                            + loaded.contrast + "/" + loaded.detail + ").");
            System.out.println("  fora de faixa: editBrightness -20 -> 0, editContrast 140 -> 100 na carga.");
        } finally {
            deleteTree(root);
        }
    }

    /** createSingle com Edit 70/60/80: a Page do lote de 1 página nasce com 70/60/80. */
    private static void createSingleTransfersAdjustments() throws Exception {
        File root = Files.createTempDirectory("single-photo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            BatchStore.Batch batch = store.createSingle(photo(root, "foto.jpg"), adjustedEdit(70, 60, 80));
            BatchStore.Page loaded = store.load(batch.id()).pages.get(0);
            check(loaded.brightness == 70 && loaded.contrast == 60 && loaded.detail == 80,
                    "createSingle transfere 70/60/80 do Edit para a Page (saiu " + loaded.brightness + "/"
                            + loaded.contrast + "/" + loaded.detail + ").");
            check(loaded.edit != null && loaded.edit.brightness == 70,
                    "O Edit guardado na página única também mantém 70/60/80.");
            System.out.println("  createSingle: Edit 70/60/80 -> Page 70/60/80 no lote de 1 página.");
        } finally {
            deleteTree(root);
        }
    }

    /** createSingle com Edit neutro: a Page nasce 50/50/50, como antes. */
    private static void createSingleNeutralStaysNeutral() throws Exception {
        File root = Files.createTempDirectory("single-photo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            BatchStore.Batch batch = store.createSingle(photo(root, "foto.jpg"),
                    new BatchStore.Edit(corners(), 0, ScanFilters.CLEAN));
            BatchStore.Page loaded = store.load(batch.id()).pages.get(0);
            check(loaded.brightness == 50 && loaded.contrast == 50 && loaded.detail == 50,
                    "createSingle com Edit neutro dá Page 50/50/50 (saiu " + loaded.brightness + "/"
                            + loaded.contrast + "/" + loaded.detail + ").");
            System.out.println("  createSingle neutro: Page 50/50/50.");
        } finally {
            deleteTree(root);
        }
    }

    /**
     * editPage usa os ajustes DO EDIT (1.55, P1): a Page tinha 30/40/50 e o
     * Edit salvo traz 70/60/80 — a Page passa a 70/60/80. Antes, o editPage
     * preservava os da Page e o save do editor (que envolve o snapshot com
     * os valores da prévia) perdia os ajustes em silêncio quando o usuário
     * salvava sem apertar ✓. Uma única fonte por foto: o Edit guardado e a
     * Page concordam depois do editPage.
     */
    private static void editPageUsesEditAdjustments() throws Exception {
        File root = Files.createTempDirectory("single-photo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            BatchStore.Batch batch = store.append(null, Collections.singletonList(photo(root, "foto.jpg")),
                    null, null);
            batch = store.setPageAdjustments(batch, 0, 30, 40, 50);
            BatchStore.Batch edited = store.editPage(batch, 0, adjustedEdit(70, 60, 80));
            String savedJson = readBatchJson(edited);
            check(savedJson.contains("\"brightness\":70") && savedJson.contains("\"editBrightness\":70"),
                    "batch.json guarda 70/60/80 na Page e no Edit, sem colidir.");
            BatchStore.Page loaded = store.load(edited.id()).pages.get(0);
            check(loaded.brightness == 70 && loaded.contrast == 60 && loaded.detail == 80,
                    "editPage com Edit 70/60/80 sobre Page 30/40/50 guarda 70/60/80 (saiu "
                            + loaded.brightness + "/" + loaded.contrast + "/" + loaded.detail + ").");
            check(loaded.edit != null && loaded.edit.brightness == 70 && loaded.edit.contrast == 60
                            && loaded.edit.detail == 80,
                    "O Edit salvo guarda os próprios 70/60/80.");
            System.out.println("  editPage: Page 30/40/50 vira 70/60/80 com Edit 70/60/80 (P1); "
                    + "uma fonte só por foto.");
        } finally {
            deleteTree(root);
        }
    }

    /**
     * renderAdjustments é a decisão de "qual fonte vale": na Page de lote
     * vale a Page (30/40/50), mesmo com Edit 70/60/80 guardado; na
     * renderização direta de um Edit vale o Edit (70/60/80).
     */
    private static void renderAdjustmentsPicksOneSource() {
        BatchStore.Edit edit = adjustedEdit(70, 60, 80);
        BatchStore.Page page = new BatchStore.Page(new File("foto.jpg"), true, edit, false,
                ScanFilters.CLEAN, 30, 40, 50);
        int[] fromPage = BatchStore.renderAdjustments(page);
        check(fromPage[0] == 30 && fromPage[1] == 40 && fromPage[2] == 50,
                "renderAdjustments(Page) devolve 30/40/50 da Page, não 70/60/80 do Edit "
                        + "(saiu " + fromPage[0] + "/" + fromPage[1] + "/" + fromPage[2] + ").");
        int[] fromEdit = BatchStore.renderAdjustments(edit);
        check(fromEdit[0] == 70 && fromEdit[1] == 60 && fromEdit[2] == 80,
                "renderAdjustments(Edit) devolve 70/60/80 do Edit (saiu " + fromEdit[0] + "/"
                        + fromEdit[1] + "/" + fromEdit[2] + ").");
        System.out.println("  renderAdjustments: Page 30/40/50 vence o Edit 70/60/80; "
                + "Edit direto devolve 70/60/80.");
    }

    /** withAdjustments troca só os ajustes: cantos, turns, filtro, curva, formato e dobras iguais. */
    private static void withAdjustmentsKeepsGeometry() {
        float[] bends = new float[8];
        bends[0] = 0.05f;
        BatchStore.Edit base = new BatchStore.Edit(corners(), 1, ScanFilters.CLEAN,
                new BookCurve(true, 0.1f, 0.2f), 1, bends);
        BatchStore.Edit adjusted = base.withAdjustments(70, 60, 80);
        check(adjusted.brightness == 70 && adjusted.contrast == 60 && adjusted.detail == 80,
                "withAdjustments(70, 60, 80) devolve 70/60/80.");
        check(Arrays.equals(adjusted.corners, base.corners) && adjusted.turns == base.turns
                        && adjusted.filter == base.filter && adjusted.curve == base.curve
                        && adjusted.format == base.format && Arrays.equals(adjusted.edgeBends, base.edgeBends),
                "withAdjustments preserva cantos, turns, filtro, curva, formato e dobras.");
        check(base.brightness == 50 && base.contrast == 50 && base.detail == 50,
                "O Edit original não muda (permanece 50/50/50).");
        // Os construtores antigos (3, 4, 5 e 6 argumentos) continuam
        // existindo e delegam com 50/50/50.
        BatchStore.Edit three = new BatchStore.Edit(corners(), 0, ScanFilters.CLEAN);
        BatchStore.Edit four = new BatchStore.Edit(corners(), 0, ScanFilters.CLEAN, BookCurve.FLAT);
        BatchStore.Edit five = new BatchStore.Edit(corners(), 0, ScanFilters.CLEAN, BookCurve.FLAT, 0);
        BatchStore.Edit six = new BatchStore.Edit(corners(), 0, ScanFilters.CLEAN, BookCurve.FLAT, 0, null);
        for (BatchStore.Edit edit : new BatchStore.Edit[]{three, four, five, six}) {
            check(edit.brightness == 50 && edit.contrast == 50 && edit.detail == 50,
                    "Construtor antigo delega com 50/50/50.");
        }
        System.out.println("  withAdjustments: mesma geometria, só os ajustes mudam; "
                + "construtores de 3/4/5/6 args delegam com 50/50/50.");
    }

    private static BatchStore.Edit adjustedEdit(int brightness, int contrast, int detail) {
        return new BatchStore.Edit(corners(), 1, ScanFilters.CLEAN).withAdjustments(brightness, contrast, detail);
    }

    private static float[] corners() {
        return new float[]{0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f};
    }

    private static String readBatchJson(BatchStore.Batch batch) throws Exception {
        return new String(Files.readAllBytes(new File(batch.directory, "batch.json").toPath()),
                StandardCharsets.UTF_8);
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

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
