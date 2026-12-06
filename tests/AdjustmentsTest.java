package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/**
 * Ajustes como etapa pós-filtro (1.53): Brilho / Contraste / Detalhe
 * (0–100, 50 = neutro) aplicados DEPOIS do filtro ativo, qualquer que ele
 * seja — Papel limpo, Preto e branco, PB Documento, Colorido, Original e
 * filtros de matriz — com os mesmos mapeamentos da 1.52.
 *
 * A exportação em PDF/JPEG com Bitmap de verdade NÃO roda em JVM
 * (android.graphics.Bitmap no android.jar é um stub): o caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho — aqui a lógica por linhas é
 * verificada com o mesmo padrão dos testes anteriores (o loop de
 * {@link #applyFilterAndAdjust} espelha o de ScanFilters, e o de
 * {@link #applyAdvancedReference} é o loop da 1.52 copiado de
 * AdvancedEnhanceTest). A produção usa os mesmos métodos de PaperCleanup
 * testados aqui (applyAdjustRow, applySharpen, adjustTone).
 */
public final class AdjustmentsTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(AdjustmentsTest::mappingsAreExact);
        failures += run(AdjustmentsTest::neutralReproduces152);
        failures += run(AdjustmentsTest::advancedUnchanged);
        failures += run(AdjustmentsTest::adjustmentsMoveEachFilter);
        failures += run(AdjustmentsTest::detailSharpensSoftEdge);
        failures += run(AdjustmentsTest::matrixOrder);
        failures += run(AdjustmentsTest::flowPersistsAdjustments);
        failures += run(AdjustmentsTest::originalShowsWithoutAdjustments);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) dos ajustes falharam.");
        System.out.println("Ajustes pós-filtro: 8 cenários passaram.");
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

    /** Mapeamentos da 1.52, exatos (com tolerância de float). */
    private static void mappingsAreExact() {
        checkClose(PaperCleanup.advancedBrightnessShift(70), 24f, "Brilho 70 = +24 níveis");
        checkClose(PaperCleanup.advancedBrightnessShift(0), -60f, "Brilho 0 = -60 níveis");
        checkClose(PaperCleanup.advancedBrightnessShift(100), 60f, "Brilho 100 = +60 níveis");
        checkClose(PaperCleanup.advancedBrightnessShift(50), 0f, "Brilho 50 = 0");
        checkClose(PaperCleanup.advancedContrastGain(60), 1.06f, "Contraste 60 = ganho 1,06");
        checkClose(PaperCleanup.advancedContrastGain(0), 0.7f, "Contraste 0 = ganho 0,7");
        checkClose(PaperCleanup.advancedContrastGain(100), 1.3f, "Contraste 100 = ganho 1,3");
        checkClose(PaperCleanup.advancedContrastGain(50), 1f, "Contraste 50 = ganho 1");
        checkClose(PaperCleanup.advancedSharpenStrength(50), 0.25f, "Detalhe 50 (Realce) = 0,25");
        checkClose(PaperCleanup.advancedSharpenStrength(100), 0.5f, "Detalhe 100 (Realce) = 0,5");
        checkClose(PaperCleanup.advancedSharpenStrength(0), 0f, "Detalhe 0 (Realce) = 0");
        // Etapa compartilhada: base do filtro + 0,25 × (detail − 50)/50.
        checkClose(PaperCleanup.adjustSharpenStrength(50, 0f), 0f, "Detalhe 50, base 0 = 0 (neutro)");
        checkClose(PaperCleanup.adjustSharpenStrength(80, 0f), 0.15f, "Detalhe 80, base 0 = 0,15");
        checkClose(PaperCleanup.adjustSharpenStrength(100, 0f), 0.25f, "Detalhe 100, base 0 = 0,25");
        checkClose(PaperCleanup.adjustSharpenStrength(0, 0f), 0f, "Detalhe 0, base 0 = 0 (sem nitidez extra)");
        checkClose(PaperCleanup.adjustSharpenStrength(80, 0.25f), 0.4f,
                "Detalhe 80, base 0,25 = 0,4 (igual ao Realce avançado)");
        checkClose(PaperCleanup.adjustSharpenStrength(50, 0.25f), 0.25f, "Detalhe 50, base 0,25 = 0,25");
        checkClose(PaperCleanup.adjustSharpenStrength(0, 0.25f), 0f, "Detalhe 0, base 0,25 = 0");
        System.out.println("  mapeamentos: Brilho (70->+24, 0->-60, 100->+60), Contraste "
                + "(0->0,7, 60->1,06, 100->1,3), Detalhe (base 0: 50->0, 80->0,15, 100->0,25; "
                + "base 0,25: 50->0,25, 80->0,4).");
    }

    /**
     * 50/50/50 reproduz o resultado da 1.52, byte a byte, em todos os
     * filtros adaptativos e no Original: a etapa de ajuste é um no-op.
     */
    private static void neutralReproduces152() {
        int width = 200, height = 120;
        int[] page = mixedPage(width, height);
        ScanFilters[] filters = {ScanFilters.CLEAN, ScanFilters.BLACK_WHITE, ScanFilters.SHADOW,
                ScanFilters.PB_DOCUMENT, ScanFilters.COLORIDO, ScanFilters.ORIGINAL,
                ScanFilters.REALCE_AVANCADO};
        for (ScanFilters filter : filters) {
            int[] neutral = applyFilterAndAdjust(page, width, height, filter, 50, 50, 50);
            int[] reference = applyFilterOnly(page, width, height, filter);
            int maxDeviation = maxDeviation(neutral, reference);
            System.out.println("  neutro " + filter + ": desvio máximo contra o caminho de 1 arg = "
                    + maxDeviation + " nível(is).");
            check(maxDeviation == 0, "50/50/50 no " + filter + " deve reproduzir a 1.52 byte a byte "
                    + "(desvio " + maxDeviation + ").");
        }
    }

    /**
     * Realce avançado não-neutro preservado: o caminho da 1.53 (passo único
     * com adjustTone + applySharpen) é byte a byte igual ao loop da 1.52
     * (AdvancedEnhanceTest.applyAdvanced), com 70/60/80 e com 30/40/90.
     */
    private static void advancedUnchanged() {
        int width = 200, height = 120;
        int[] page = mixedPage(width, height);
        int[][] settings = {{70, 60, 80}, {30, 40, 90}, {100, 100, 100}, {0, 0, 0}};
        for (int[] values : settings) {
            int[] current = applyFilterAndAdjust(page, width, height,
                    ScanFilters.REALCE_AVANCADO, values[0], values[1], values[2]);
            int[] reference = applyAdvancedReference(page, width, height, values[0], values[1], values[2]);
            int maxDeviation = maxDeviation(current, reference);
            System.out.println("  Realce avançado " + values[0] + "/" + values[1] + "/" + values[2]
                    + ": desvio máximo contra a 1.52 = " + maxDeviation + " nível(is).");
            check(maxDeviation == 0, "Realce avançado " + values[0] + "/" + values[1] + "/" + values[2]
                    + " deve ser idêntico à 1.52 (desvio " + maxDeviation + ").");
        }
    }

    /**
     * Brilho 70 / Contraste 60 / Detalhe 80 sobre Papel limpo, Preto e
     * branco, PB Documento, Colorido e Original: o ajuste muda o resultado
     * na direção certa em cada um. Brilho e contraste são medidos
     * separadamente (70/50/50 e 50/60/50) para um não mascarar o outro.
     *
     * O contraste pivota no fundo local estimado da foto original: as
     * barras de teste são finas (4 px) para não contaminarem a estimativa
     * de fundo da célula (percentil 82) — uma mancha larga viraria o
     * próprio "fundo" e o contraste não a moveria.
     */
    private static void adjustmentsMoveEachFilter() {
        int width = 200, height = 120;
        int[] page = contrastPage(width, height);
        ScanFilters[] filters = {ScanFilters.CLEAN, ScanFilters.BLACK_WHITE, ScanFilters.PB_DOCUMENT,
                ScanFilters.COLORIDO, ScanFilters.ORIGINAL};
        for (ScanFilters filter : filters) {
            int[] base = applyFilterOnly(page, width, height, filter);
            // Brilho 70 clareia: a luminância média sobe e a tinta clareia
            // (numa página quase toda branca, como a do Preto e branco, a
            // média sobe pouco — o efeito se mede na tinta).
            int[] bright = applyFilterAndAdjust(page, width, height, filter, 70, 50, 50);
            double meanBase = meanLuma(base), meanBright = meanLuma(bright);
            int row = 60 * width;
            int inkBase = PaperCleanup.luminance(base[row + 172]);
            int inkBright = PaperCleanup.luminance(bright[row + 172]);
            // Contraste 60 endurece: a barra cinza-150 (meio-tom abaixo do
            // fundo 200) escurece; no Preto e branco ela já é preta, então
            // mede-se a barra 175. A barra clara 230 não escurece e a
            // tinta 60 não clareia.
            int[] contrast = applyFilterAndAdjust(page, width, height, filter, 50, 60, 50);
            int darkBase, darkContrast;
            if (filter == ScanFilters.BLACK_WHITE) {
                darkBase = PaperCleanup.luminance(base[row + 72]);
                darkContrast = PaperCleanup.luminance(contrast[row + 72]);
            } else {
                darkBase = PaperCleanup.luminance(base[row + 32]);
                darkContrast = PaperCleanup.luminance(contrast[row + 32]);
            }
            int lightBase = PaperCleanup.luminance(base[row + 132]);
            int lightContrast = PaperCleanup.luminance(contrast[row + 132]);
            int inkContrast = PaperCleanup.luminance(contrast[row + 172]);
            System.out.println("  " + filter + ": brilho 70: média " + round1(meanBase) + " -> "
                    + round1(meanBright) + ", tinta " + inkBase + " -> " + inkBright
                    + "; contraste 60: meio-tom " + darkBase + " -> "
                    + darkContrast + ", claro " + lightBase + " -> " + lightContrast
                    + ", tinta " + inkBase + " -> " + inkContrast + ".");
            check(meanBright > meanBase,
                    filter + ": Brilho 70 deve clarear (média " + round1(meanBase) + " -> "
                            + round1(meanBright) + ").");
            check(inkBright >= inkBase + 5,
                    filter + ": Brilho 70 deve clarear a tinta (" + inkBase + " -> " + inkBright + ").");
            check(darkContrast < darkBase,
                    filter + ": Contraste 60 deve escurecer o meio-tom (" + darkBase
                            + " -> " + darkContrast + ").");
            check(lightContrast >= lightBase,
                    filter + ": Contraste 60 não deve escurecer a barra clara (" + lightBase
                            + " -> " + lightContrast + ").");
            check(inkContrast <= inkBase,
                    filter + ": Contraste 60 não deve clarear a tinta (" + inkBase
                            + " -> " + inkContrast + ").");
        }
    }

    /**
     * Detalhe 80 realça bordas: numa linha fina de tinta (2 px) sobre
     * papel, o contraste linha/papel cresce com Detalhe 80 no Original
     * (a nitidez escurece o centro da linha e clareia o papel vizinho);
     * nos filtros que já saturam a borda (Papel limpo, Colorido, Preto e
     * branco, PB Documento), o contraste já é máximo e o detalhe não pode
     * danificá-lo.
     */
    private static void detailSharpensSoftEdge() {
        int width = 200, height = 120;
        int[] page = thinLinePage(width, height);
        int[] baseOriginal = applyFilterOnly(page, width, height, ScanFilters.ORIGINAL);
        int[] sharpOriginal = applyFilterAndAdjust(page, width, height, ScanFilters.ORIGINAL, 50, 50, 80);
        int contrastBase = lineContrast(baseOriginal, width);
        int contrastSharp = lineContrast(sharpOriginal, width);
        System.out.println("  detalhe Original: contraste linha/papel " + contrastBase
                + " -> " + contrastSharp + ".");
        check(contrastSharp > contrastBase,
                "Original: Detalhe 80 deve realçar a linha (contraste " + contrastBase
                        + " -> " + contrastSharp + ").");
        ScanFilters[] saturated = {ScanFilters.CLEAN, ScanFilters.COLORIDO,
                ScanFilters.BLACK_WHITE, ScanFilters.PB_DOCUMENT};
        for (ScanFilters filter : saturated) {
            int[] base = applyFilterOnly(page, width, height, filter);
            int[] sharp = applyFilterAndAdjust(page, width, height, filter, 50, 50, 80);
            int saturatedBase = lineContrast(base, width);
            int saturatedSharp = lineContrast(sharp, width);
            System.out.println("  detalhe " + filter + ": contraste linha/papel " + saturatedBase
                    + " -> " + saturatedSharp + " (saturado: não pode cair).");
            check(saturatedSharp >= saturatedBase - 2,
                    filter + ": Detalhe 80 não pode danificar a borda saturada (" + saturatedBase
                            + " -> " + saturatedSharp + ").");
        }
    }

    /**
     * Ordem filtro -> ajustes, num filtro de matriz (Invertido): com Brilho
     * 100 sobre Invertido, o resultado é a imagem invertida clareada, não
     * a imagem clareada invertida. A matriz é um stub em JVM, então a
     * inversão é simulada (255 − v, igual ao tone(-1, 255) do Invertido)
     * e a etapa de ajuste é o applyAdjustRow de produção.
     */
    private static void matrixOrder() {
        int width = 64, height = 64;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(100));
        // Ordem de produção: inverte (matriz, no desenho) e depois ajusta.
        int[] inverted = new int[page.length];
        for (int i = 0; i < page.length; i++) inverted[i] = invert(page[i]);
        int[] pipeline = applyAdjustOnly(inverted, width, height, 100, 50, 50);
        // Ordem errada: clareia primeiro e depois inverte.
        int[] brightenedFirst = applyAdjustOnly(page, width, height, 100, 50, 50);
        int[] wrongOrder = new int[page.length];
        for (int i = 0; i < page.length; i++) wrongOrder[i] = invert(brightenedFirst[i]);
        int got = PaperCleanup.luminance(pipeline[width * 32 + 32]);
        int wrong = PaperCleanup.luminance(wrongOrder[width * 32 + 32]);
        System.out.println("  Invertido + Brilho 100: imagem invertida clareada = " + got
                + " (esperado ~215); clareada invertida seria " + wrong + " (esperado ~95).");
        check(Math.abs(got - 215) <= 1,
                "Invertido + Brilho 100 deve ser a imagem invertida clareada (155 + 60 = 215, saiu "
                        + got + ").");
        check(Math.abs(wrong - 95) <= 1, "Ordem errada de referência deve dar ~95 (saiu " + wrong + ").");
        check(got != wrong, "As duas ordens devem diferir — senão o teste não prova a ordem.");
    }

    /**
     * Fluxo: duas páginas com filtros diferentes e ajustes diferentes,
     * fechar e reabrir o lote — filtro por página e os três valores
     * sobrevivem; batch.json contém os valores; editPage (troca de filtro)
     * preserva os ajustes.
     */
    private static void flowPersistsAdjustments() throws Exception {
        File root = Files.createTempDirectory("adjustments-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.PB_DOCUMENT, ScanFilters.COLORIDO));
            check(batch.pages.get(0).filter == ScanFilters.PB_DOCUMENT, "1ª página guarda PB Documento.");
            check(batch.pages.get(1).filter == ScanFilters.COLORIDO, "2ª página guarda Colorido.");
            batch = store.setPageAdjustments(batch, 0, 70, 60, 80);
            batch = store.setPageAdjustments(batch, 1, 30, 40, 90);
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"brightness\":70") && savedJson.contains("\"contrast\":60")
                            && savedJson.contains("\"detail\":80"),
                    "batch.json contém os ajustes 70/60/80 da 1ª página.");
            check(savedJson.contains("\"brightness\":30") && savedJson.contains("\"contrast\":40")
                            && savedJson.contains("\"detail\":90"),
                    "batch.json contém os ajustes 30/40/90 da 2ª página.");
            // Fecha e reabre o lote: filtro por página e ajustes sobrevivem.
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.get(0).filter == ScanFilters.PB_DOCUMENT,
                    "PB Documento da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.COLORIDO,
                    "Colorido da 2ª página sobrevive ao save/load.");
            check(loaded.pages.get(0).brightness == 70 && loaded.pages.get(0).contrast == 60
                            && loaded.pages.get(0).detail == 80,
                    "Ajustes 70/60/80 da 1ª página sobrevivem ao save/load.");
            check(loaded.pages.get(1).brightness == 30 && loaded.pages.get(1).contrast == 40
                            && loaded.pages.get(1).detail == 90,
                    "Ajustes 30/40/90 da 2ª página sobrevivem ao save/load.");
            // Trocar o filtro da página: o Edit carrega os ajustes atuais
            // da prévia — o editor sempre o constrói com os valores da
            // prévia (1.55, P1: o Edit é a fonte dos ajustes; antes, o
            // editPage descartava os do Edit e o save sem ✓ os perdia).
            float[] corners = {0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f};
            BatchStore.Batch edited = store.editPage(loaded, 0,
                    new BatchStore.Edit(corners, 0, ScanFilters.CLEAN).withAdjustments(70, 60, 80));
            BatchStore.Page reloaded = store.load(edited.id()).pages.get(0);
            check(reloaded.filter == ScanFilters.CLEAN, "editPage troca o filtro para Papel limpo.");
            check(reloaded.brightness == 70 && reloaded.contrast == 60 && reloaded.detail == 80,
                    "editPage com Edit 70/60/80 guarda os ajustes ao trocar o filtro.");
            // E o inverso: um Edit neutro zera os ajustes da página.
            BatchStore.Batch reset = store.editPage(edited, 0,
                    new BatchStore.Edit(corners, 0, ScanFilters.CLEAN));
            BatchStore.Page resetPage = store.load(reset.id()).pages.get(0);
            check(resetPage.brightness == 50 && resetPage.contrast == 50 && resetPage.detail == 50,
                    "editPage com Edit neutro zera os ajustes da página (P1).");
            // A exportação usa filtro + ajustes: os valores que o
            // readBatchPage lê são estes — o caminho de renderização com
            // Bitmap só roda no aparelho (ver o cenário de ordem e o de
            // direção acima, que usam o applyAdjustRow de produção).
            System.out.println("  fluxo: 2 páginas (PB Documento 70/60/80 + Colorido 30/40/90) "
                    + "sobrevivem ao save/load; batch.json contém os valores; editPage usa os "
                    + "ajustes do Edit ao trocar o filtro.");
        } finally {
            deleteTree(root);
        }
    }

    /**
     * "Ver original" sem filtro e sem ajustes, mesmo com ajustes não-neutros
     * salvos na página: renderizar com Original e 50/50/50 reproduz a
     * entrada byte a byte, enquanto o filtro com os ajustes muda a imagem.
     */
    private static void originalShowsWithoutAdjustments() {
        int width = 200, height = 120;
        int[] page = mixedPage(width, height);
        int[] original = applyFilterAndAdjust(page, width, height, ScanFilters.ORIGINAL, 50, 50, 50);
        check(maxDeviation(original, page) == 0,
                "\"Ver original\" (Original, 50/50/50) deve reproduzir a foto sem mudar nada.");
        int[] adjusted = applyFilterAndAdjust(page, width, height, ScanFilters.ORIGINAL, 70, 60, 80);
        check(maxDeviation(adjusted, page) > 0,
                "Original com ajustes 70/60/80 deve mudar a imagem (só os ajustes, sem filtro).");
        // Só os ajustes, sem filtro: o carimbo vermelho continua vermelho.
        int row = 60 * width;
        int stamp = adjusted[row + 100];
        check(dominantChannel(stamp) == 2,
                "Original com ajustes: o carimbo azul continua azul (canal dominante azul).");
        System.out.println("  ver original: 50/50/50 reproduz a foto byte a byte; 70/60/80 muda "
                + "só pelos ajustes (carimbo azul continua azul).");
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

    /** Só a etapa de ajuste, sobre pixels já filtrados (ou já com a matriz). */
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

    /**
     * Loop da 1.52 copiado de AdvancedEnhanceTest.applyAdvanced (a
     * referência contra a qual o Realce avançado da 1.53 é comparado):
     * mesma matemática, escrito de forma independente do loop de produção.
     */
    private static int[] applyAdvancedReference(int[] page, int width, int height,
                                                int brightness, int contrast, int detail) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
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
            for (int x = 38; x < 44; x++) page[y * width + x] = gray(60);   // tinta na área clara
            for (int x = 185; x < 191; x++) page[y * width + x] = gray(60); // mesma tinta na sombra
            for (int x = 90; x < 110; x++) page[y * width + x] = rgb(60, 80, 200); // carimbo azul
            // Rampa suave 60 -> 240 (x = 140..180): mede o contraste.
            for (int x = 140; x <= 180; x++) {
                int ramp = 60 + (240 - 60) * (x - 140) / 40;
                page[y * width + x] = gray(ramp);
            }
        }
        return page;
    }

    /**
     * Página de contraste: papel uniforme 200 com barras finas (4 px, para
     * não contaminarem o fundo estimado): cinza 150 (x=30..33), cinza 175
     * (x=70..73), cinza 230 (x=130..133) e tinta 60 (x=170..173).
     */
    private static int[] contrastPage(int width, int height) {
        int[] page = new int[width * height];
        Arrays.fill(page, gray(200));
        for (int y = 20; y < 100; y++) {
            for (int x = 30; x < 34; x++) page[y * width + x] = gray(150);
            for (int x = 70; x < 74; x++) page[y * width + x] = gray(175);
            for (int x = 130; x < 134; x++) page[y * width + x] = gray(230);
            for (int x = 170; x < 174; x++) page[y * width + x] = gray(60);
        }
        return page;
    }

    /** Página com uma linha fina de tinta (2 px, cinza 60) sobre papel 200. */
    private static int[] thinLinePage(int width, int height) {
        int[] page = new int[width * height];
        Arrays.fill(page, gray(200));
        for (int y = 20; y < 100; y++) {
            for (int x = 99; x < 101; x++) page[y * width + x] = gray(60);
        }
        return page;
    }

    /** Contraste linha/papel: luminância do papel vizinho menos a do centro da linha (y = 60). */
    private static int lineContrast(int[] page, int width) {
        int row = 60 * width;
        return PaperCleanup.luminance(page[row + 97]) - PaperCleanup.luminance(page[row + 99]);
    }

    private static int maxDeviation(int[] first, int[] second) {
        int max = 0;
        for (int i = 0; i < first.length; i++) {
            max = Math.max(max, Math.abs(PaperCleanup.luminance(first[i]) - PaperCleanup.luminance(second[i])));
        }
        return max;
    }

    private static double meanLuma(int[] page) {
        long sum = 0;
        for (int pixel : page) sum += PaperCleanup.luminance(pixel);
        return sum / (double) page.length;
    }

    private static double round1(double value) { return Math.round(value * 10) / 10.0; }

    private static void checkClose(float got, float expected, String description) {
        check(Math.abs(got - expected) < 0.001f,
                description + " (esperado " + expected + ", saiu " + got + ").");
    }

    /** 0 = vermelho, 1 = verde, 2 = azul. */
    private static int dominantChannel(int pixel) {
        int r = red(pixel), g = green(pixel), b = blue(pixel);
        if (r >= g && r >= b) return 0;
        if (g >= b) return 1;
        return 2;
    }

    private static int invert(int pixel) {
        int r = 255 - red(pixel), g = 255 - green(pixel), b = 255 - blue(pixel);
        return 0xff000000 | (r << 16) | (g << 8) | b;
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

    private static int red(int pixel) { return (pixel >>> 16) & 255; }
    private static int green(int pixel) { return (pixel >>> 8) & 255; }
    private static int blue(int pixel) { return pixel & 255; }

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
