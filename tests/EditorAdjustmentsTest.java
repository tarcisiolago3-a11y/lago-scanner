package br.folha.scanner;

import java.io.File;
import java.util.Arrays;

/**
 * Ajustes do editor na foto única e na importada (1.54, Frente 2):
 * o painel de ajuste (Brilho / Contraste / Detalhe) existe no editor sem
 * página de lote, e o save grava os ajustes da prévia no Edit — uma única
 * fonte por caminho, sem aplicar o ajuste duas vezes.
 *
 * Fonte única por caminho (a resolução vive em
 * {@link BatchStore#renderAdjustments}):
 * <ul>
 *   <li>lote ({@code readBatchPage}): o triple da Page — o Edit
 *       reconstruído ali não contribui com ajustes;</li>
 *   <li>foto única (save do editor + createSingle): o triple do Edit;</li>
 *   <li>importada ({@code applyImportedPage}): o triple do Edit.</li>
 * </ul>
 *
 * Como nos testes de render da 1.52/1.53, a renderização com Bitmap de
 * verdade NÃO roda em JVM (android.graphics.Bitmap no android.jar é um
 * stub): aqui a resolução é verificada sobre os valores e a lógica por
 * linhas é verificada com os mesmos métodos de PaperCleanup de produção
 * (o loop de {@link #applyFilterAndAdjust} espelha o de ScanFilters e o
 * de {@link #applyAdvancedFused} é o passo único da 1.52). O caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho.
 */
public final class EditorAdjustmentsTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(EditorAdjustmentsTest::pageWinsOverEdit);
        failures += run(EditorAdjustmentsTest::editResolvesToItsOwn);
        failures += run(EditorAdjustmentsTest::neutralSinglePhotoReproduces153);
        failures += run(EditorAdjustmentsTest::snapshotWrapKeepsGeometry);
        failures += run(EditorAdjustmentsTest::resolutionIsIdempotent);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) dos ajustes do editor falharam.");
        System.out.println("Ajustes do editor (foto única/importada): 5 cenários passaram.");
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

    /**
     * Sem dupla aplicação (lote): Page com Edit 70/60/80 e Page 30/40/50
     * resolve para 30/40/50 — os ajustes do Edit NÃO se somam aos da Page.
     * Em pixels: renderizar com o triple da Page uma só vez é o resultado
     * certo; aplicar o triple do Edit e depois o da Page (o bug que a
     * única fonte evita) dá outro resultado.
     */
    private static void pageWinsOverEdit() {
        float[] corners = {0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f};
        BatchStore.Edit edit = new BatchStore.Edit(corners, 0, ScanFilters.CLEAN)
                .withAdjustments(70, 60, 80);
        BatchStore.Page page = new BatchStore.Page(new File("foto.jpg"), true, edit,
                false, ScanFilters.CLEAN, 30, 40, 50);
        int[] fromPage = BatchStore.renderAdjustments(page);
        check(Arrays.equals(fromPage, new int[]{30, 40, 50}),
                "Page com Edit 70/60/80 e Page 30/40/50 resolve para 30/40/50 (saiu "
                        + Arrays.toString(fromPage) + ").");
        int[] fromEdit = BatchStore.renderAdjustments(edit);
        check(Arrays.equals(fromEdit, new int[]{70, 60, 80}),
                "O Edit 70/60/80 resolve para 70/60/80 (saiu " + Arrays.toString(fromEdit) + ").");
        // Em pixels (Original, sem filtro para isolar a etapa de ajuste):
        // uma só aplicação do triple da Page...
        int width = 200, height = 120;
        int[] pixels = mixedPage(width, height);
        int[] once = applyAdjustOnly(pixels, width, height, 30, 40, 50);
        int[] rendered = applyFilterAndAdjust(pixels, width, height, ScanFilters.ORIGINAL, 30, 40, 50);
        check(maxDeviation(once, rendered) == 0,
                "Renderizar com o triple da Page (30/40/50) é uma só aplicação da etapa de ajuste.");
        // ...contra a dupla aplicação (Edit 70/60/80 e depois Page 30/40/50):
        // o resultado tem que diferir — senão o teste não provaria nada.
        int[] twice = applyAdjustOnly(
                applyAdjustOnly(pixels, width, height, 70, 60, 80), width, height, 30, 40, 50);
        int deviation = maxDeviation(once, twice);
        System.out.println("  lote: Page 30/40/50 vence o Edit 70/60/80; aplicar os dois "
                + "em sequência desvia " + deviation + " nível(is) do certo.");
        check(deviation > 0,
                "Aplicar Edit 70/60/80 e depois Page 30/40/50 deve diferir de aplicar só a Page.");
    }

    /**
     * Foto única / importada: o Edit 70/60/80 resolve para 70/60/80.
     * {@code withAdjustments} troca SÓ os ajustes — cantos, giros, filtro,
     * curva, formato e dobras ficam iguais — e limita os valores a 0–100,
     * como a Page.
     */
    private static void editResolvesToItsOwn() {
        float[] corners = {0.1f, 0.2f, 0.8f, 0.1f, 0.9f, 0.9f, 0.2f, 0.8f};
        float[] bends = new float[8];
        bends[0] = 0.05f;
        BatchStore.Edit base = new BatchStore.Edit(corners, 1, ScanFilters.PB_DOCUMENT,
                new BookCurve(true, 0.1f, 0.2f), 2, bends);
        int[] neutral = BatchStore.renderAdjustments(base);
        check(Arrays.equals(neutral, new int[]{50, 50, 50}),
                "Edit novo resolve para 50/50/50 (saiu " + Arrays.toString(neutral) + ").");
        BatchStore.Edit adjusted = base.withAdjustments(70, 60, 80);
        int[] resolved = BatchStore.renderAdjustments(adjusted);
        check(Arrays.equals(resolved, new int[]{70, 60, 80}),
                "Edit 70/60/80 resolve para 70/60/80 (saiu " + Arrays.toString(resolved) + ").");
        check(Arrays.equals(adjusted.corners, corners) && adjusted.turns == 1
                        && adjusted.filter == ScanFilters.PB_DOCUMENT
                        && adjusted.curve.vertical && adjusted.format == 2
                        && Arrays.equals(adjusted.edgeBends, bends),
                "withAdjustments preserva a geometria (cantos, giros, filtro, curva, formato, dobras).");
        check(Arrays.equals(BatchStore.renderAdjustments(base), new int[]{50, 50, 50}),
                "withAdjustments não muda o Edit original (50/50/50).");
        BatchStore.Edit clamped = base.withAdjustments(150, -20, 50);
        check(Arrays.equals(BatchStore.renderAdjustments(clamped), new int[]{100, 0, 50}),
                "withAdjustments limita a 0–100 (150/-20/50 -> 100/0/50, saiu "
                        + Arrays.toString(BatchStore.renderAdjustments(clamped)) + ").");
        System.out.println("  Edit: 70/60/80 resolve para 70/60/80; geometria preservada; "
                + "original intacto; 150/-20/50 limitado a 100/0/50.");
    }

    /**
     * 50/50/50 na foto única reproduz a saída da 1.53: o Edit com ajustes
     * neutros, resolvido via renderAdjustments, renderiza byte a byte igual
     * ao caminho só-com-filtro, em todos os filtros adaptativos e no Original.
     */
    private static void neutralSinglePhotoReproduces153() {
        int width = 200, height = 120;
        int[] page = mixedPage(width, height);
        ScanFilters[] filters = {ScanFilters.CLEAN, ScanFilters.BLACK_WHITE, ScanFilters.SHADOW,
                ScanFilters.PB_DOCUMENT, ScanFilters.COLORIDO, ScanFilters.ORIGINAL,
                ScanFilters.REALCE_AVANCADO};
        float[] corners = {0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f};
        for (ScanFilters filter : filters) {
            BatchStore.Edit edit = new BatchStore.Edit(corners, 0, filter).withAdjustments(50, 50, 50);
            int[] values = BatchStore.renderAdjustments(edit);
            int[] neutral = applyFilterAndAdjust(page, width, height, filter,
                    values[0], values[1], values[2]);
            int[] reference = applyFilterOnly(page, width, height, filter);
            int maxDeviation = maxDeviation(neutral, reference);
            System.out.println("  neutro " + filter + " (via Edit): desvio máximo contra o caminho "
                    + "de 1 arg = " + maxDeviation + " nível(is).");
            check(maxDeviation == 0, "50/50/50 no " + filter + " via Edit deve reproduzir a 1.53 "
                    + "byte a byte (desvio " + maxDeviation + ").");
        }
    }

    /**
     * O wrap do save do editor (snapshot + withAdjustments com os valores
     * da prévia): troca só os ajustes, preserva a geometria — o mesmo Edit
     * que o lote, a foto única e a importada salvam — e com 50/50/50 é o
     * snapshot da 1.53 (sem ajuste nenhum).
     */
    private static void snapshotWrapKeepsGeometry() {
        float[] corners = {0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f};
        float[] bends = new float[8];
        bends[3] = -0.04f;
        BatchStore.Edit snapshot = new BatchStore.Edit(corners, 2, ScanFilters.COLORIDO,
                new BookCurve(false, 0f, 0f), 1, bends);
        // O save envolve o snapshot com os ajustes atuais da prévia.
        BatchStore.Edit wrapped = snapshot.withAdjustments(70, 60, 80);
        check(Arrays.equals(wrapped.corners, corners) && wrapped.turns == 2
                        && wrapped.filter == ScanFilters.COLORIDO && wrapped.format == 1
                        && Arrays.equals(wrapped.edgeBends, bends),
                "O wrap do save preserva a geometria do snapshot.");
        check(Arrays.equals(BatchStore.renderAdjustments(wrapped), new int[]{70, 60, 80}),
                "O wrap do save carrega os ajustes da prévia (70/60/80).");
        // Com a prévia neutra, o wrap é o snapshot da 1.53.
        BatchStore.Edit neutralWrap = snapshot.withAdjustments(50, 50, 50);
        check(Arrays.equals(BatchStore.renderAdjustments(neutralWrap), new int[]{50, 50, 50}),
                "Com 50/50/50 o wrap é o snapshot da 1.53.");
        int width = 200, height = 120;
        int[] pixels = mixedPage(width, height);
        int[] wrappedRender = applyFilterAndAdjust(pixels, width, height, ScanFilters.COLORIDO, 70, 60, 80);
        int[] directRender = applyFilterAndAdjust(pixels, width, height, ScanFilters.COLORIDO,
                BatchStore.renderAdjustments(wrapped)[0],
                BatchStore.renderAdjustments(wrapped)[1],
                BatchStore.renderAdjustments(wrapped)[2]);
        check(maxDeviation(wrappedRender, directRender) == 0,
                "Renderizar com o triple do Edit embrulhado é o mesmo que com 70/60/80 direto.");
        System.out.println("  save: snapshot + withAdjustments(70/60/80) preserva a geometria e "
                + "carrega os ajustes; com 50/50/50 é o snapshot da 1.53.");
    }

    /**
     * Resolver duas vezes dá o mesmo triple, e reconstruir a Page com os
     * valores resolvidos resolve igual — a decisão é estável e não acumula.
     */
    private static void resolutionIsIdempotent() {
        float[] corners = {0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f};
        BatchStore.Edit edit = new BatchStore.Edit(corners, 0, ScanFilters.CLEAN)
                .withAdjustments(70, 60, 80);
        BatchStore.Page page = new BatchStore.Page(new File("foto.jpg"), true, edit,
                false, ScanFilters.CLEAN, 30, 40, 50);
        int[] first = BatchStore.renderAdjustments(page);
        int[] second = BatchStore.renderAdjustments(page);
        check(Arrays.equals(first, second), "Resolver a Page duas vezes dá o mesmo triple.");
        BatchStore.Page rebuilt = BatchStore.Page.withAdjustments(page, first[0], first[1], first[2]);
        check(Arrays.equals(BatchStore.renderAdjustments(rebuilt), new int[]{30, 40, 50}),
                "Page reconstruída com os valores resolvidos resolve igual (30/40/50).");
        BatchStore.Edit rewrapped = edit.withAdjustments(first[0], first[1], first[2]);
        check(Arrays.equals(BatchStore.renderAdjustments(rewrapped), new int[]{30, 40, 50}),
                "Edit re-embrulhado com os valores da Page resolve 30/40/50.");
        System.out.println("  resolução: estável — resolver duas vezes e reconstruir com os "
                + "valores resolvidos não acumula nada.");
    }

    // ---- helpers de aplicação (espelham ScanFilters.applyAdaptive) ----

    /**
     * Filtro + etapa de ajuste, como ScanFilters.applyAdaptive de 4
     * argumentos: o filtro processa primeiro e os ajustes rodam depois,
     * sobre o resultado. O Realce avançado usa o passo único da 1.52.
     */
    private static int[] applyFilterAndAdjust(int[] page, int width, int height, ScanFilters filter,
                                              int brightness, int contrast, int detail) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        if (filter == ScanFilters.REALCE_AVANCADO) {
            return applyAdvancedFused(out, cleanup, width, height, brightness, contrast, detail);
        }
        applyFilterStep(cleanup, out, width, height, filter);
        if (brightness == 50 && contrast == 50 && detail == 50) return out;
        return applyAdjustStage(out, cleanup, width, height, brightness, contrast, detail);
    }

    /** Só o filtro, como ScanFilters.applyAdaptive de 1 argumento. */
    private static int[] applyFilterOnly(int[] page, int width, int height, ScanFilters filter) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        if (filter == ScanFilters.REALCE_AVANCADO) {
            return applyAdvancedFused(out, cleanup, width, height, 50, 50, 50);
        }
        applyFilterStep(cleanup, out, width, height, filter);
        return out;
    }

    /** Só a etapa de ajuste, sobre pixels já filtrados (ou sem filtro). */
    private static int[] applyAdjustOnly(int[] page, int width, int height,
                                         int brightness, int contrast, int detail) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        if (brightness == 50 && contrast == 50 && detail == 50) return out;
        return applyAdjustStage(out, cleanup, width, height, brightness, contrast, detail);
    }

    private static void applyFilterStep(PaperCleanup cleanup, int[] out, int width, int height,
                                        ScanFilters filter) {
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            if (filter == ScanFilters.BLACK_WHITE) cleanup.applyBlackWhiteRow(row, y, height);
            else if (filter == ScanFilters.PB_DOCUMENT) cleanup.applyPbDocumentRow(row, y, height);
            else if (filter == ScanFilters.COLORIDO) cleanup.applyColorRow(row, y, height);
            else if (filter == ScanFilters.SHADOW) cleanup.applyRow(row, y, height, true);
            else if (filter == ScanFilters.CLEAN) cleanup.applyRow(row, y, height);
            System.arraycopy(row, 0, out, y * width, width);
        }
    }

    /** Etapa de ajuste com ring buffer de 3 linhas (o loop de ScanFilters.processWithSharpen). */
    private static int[] applyAdjustStage(int[] out, PaperCleanup cleanup, int width, int height,
                                          int brightness, int contrast, int detail) {
        int radius = PaperCleanup.advancedSharpenRadius(Math.max(width, height));
        int[] prevPixels = null, curPixels = new int[width];
        int[] lumaPrevPrev = null, lumaPrev = null, lumaCur = new int[width];
        for (int y = 0; y < height; y++) {
            System.arraycopy(out, y * width, curPixels, 0, width);
            cleanup.applyAdjustRow(curPixels, y, height, brightness, contrast);
            for (int x = 0; x < width; x++) lumaCur[x] = PaperCleanup.luminance(curPixels[x]);
            if (prevPixels != null) {
                int[] lumaBefore = lumaPrevPrev == null ? lumaPrev : lumaPrevPrev;
                cleanup.applySharpen(prevPixels, lumaBefore, lumaPrev, lumaCur,
                        PaperCleanup.adjustSharpenStrength(detail, 0f), radius);
                System.arraycopy(prevPixels, 0, out, (y - 1) * width, width);
            }
            int[] swapPixels = prevPixels;
            prevPixels = curPixels;
            curPixels = swapPixels == null ? new int[width] : swapPixels;
            int[] swapLuma = lumaPrevPrev;
            lumaPrevPrev = lumaPrev;
            lumaPrev = lumaCur;
            lumaCur = swapLuma == null ? new int[width] : swapLuma;
        }
        if (prevPixels != null) {
            int[] lumaBefore = lumaPrevPrev == null ? lumaPrev : lumaPrevPrev;
            cleanup.applySharpen(prevPixels, lumaBefore, lumaPrev, lumaPrev,
                    PaperCleanup.adjustSharpenStrength(detail, 0f), radius);
            System.arraycopy(prevPixels, 0, out, (height - 1) * width, width);
        }
        return out;
    }

    /** Realce avançado, passo único da 1.52 (o loop de ScanFilters.advancedPaper). */
    private static int[] applyAdvancedFused(int[] out, PaperCleanup cleanup, int width, int height,
                                            int brightness, int contrast, int detail) {
        int radius = PaperCleanup.advancedSharpenRadius(Math.max(width, height));
        int[] prevPixels = null, curPixels = new int[width];
        int[] lumaPrevPrev = null, lumaPrev = null, lumaCur = new int[width];
        for (int y = 0; y < height; y++) {
            System.arraycopy(out, y * width, curPixels, 0, width);
            cleanup.applyAdvancedRow(curPixels, y, height, brightness, contrast);
            for (int x = 0; x < width; x++) lumaCur[x] = PaperCleanup.luminance(curPixels[x]);
            if (prevPixels != null) {
                int[] lumaBefore = lumaPrevPrev == null ? lumaPrev : lumaPrevPrev;
                cleanup.applyAdvancedSharpen(prevPixels, lumaBefore, lumaPrev, lumaCur, detail, radius);
                System.arraycopy(prevPixels, 0, out, (y - 1) * width, width);
            }
            int[] swapPixels = prevPixels;
            prevPixels = curPixels;
            curPixels = swapPixels == null ? new int[width] : swapPixels;
            int[] swapLuma = lumaPrevPrev;
            lumaPrevPrev = lumaPrev;
            lumaPrev = lumaCur;
            lumaCur = swapLuma == null ? new int[width] : swapLuma;
        }
        if (prevPixels != null) {
            int[] lumaBefore = lumaPrevPrev == null ? lumaPrev : lumaPrevPrev;
            cleanup.applyAdvancedSharpen(prevPixels, lumaBefore, lumaPrev, lumaPrev, detail, radius);
            System.arraycopy(prevPixels, 0, out, (height - 1) * width, width);
        }
        return out;
    }

    /** Página mista: fundo em gradiente, tinta, rampa suave e carimbo azul. */
    private static int[] mixedPage(int width, int height) {
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int level = 220 - (70 * x / width);
                page[y * width + x] = gray(level);
            }
        }
        for (int y = 20; y < 100; y++) {
            for (int x = 38; x < 44; x++) page[y * width + x] = gray(60);
            for (int x = 185; x < 191; x++) page[y * width + x] = gray(60);
            for (int x = 90; x < 110; x++) page[y * width + x] = rgb(60, 80, 200);
            for (int x = 140; x <= 180; x++) {
                int ramp = 60 + (240 - 60) * (x - 140) / 40;
                page[y * width + x] = gray(ramp);
            }
        }
        return page;
    }

    private static int maxDeviation(int[] first, int[] second) {
        int max = 0;
        for (int i = 0; i < first.length; i++) {
            max = Math.max(max, Math.abs(PaperCleanup.luminance(first[i]) - PaperCleanup.luminance(second[i])));
        }
        return max;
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
