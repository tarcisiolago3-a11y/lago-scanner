package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Colorido Adaptativo (1.56): correção adaptativa de iluminação
 * (flat-field local: fundo estimado por downscale + box blur, referência
 * 240, piso 60) seguida do pipeline do Colorido existente (limpeza de
 * papel + saturação 1,5). Implementação própria, inspirada no padrão de
 * iluminação adaptativa da análise do CamScanner — a matemática do
 * enhance_color NÃO foi recuperada, então isto não é cópia dele.
 *
 * A exportação em PDF/JPEG com Bitmap de verdade NÃO roda em JVM
 * (android.graphics.Bitmap no android.jar é um stub): o caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho — aqui a matemática pura e
 * a persistência são verificadas.
 */
public final class ColoridoAdaptativoTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(ColoridoAdaptativoTest::flatFieldCorrectIsExact);
        failures += run(ColoridoAdaptativoTest::gradientPaperIsUniform);
        failures += run(ColoridoAdaptativoTest::saturationIsPreserved);
        failures += run(ColoridoAdaptativoTest::filterPersistsPerPage);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) do Colorido Adaptativo falharam.");
        System.out.println("Colorido Adaptativo: 4 cenários passaram.");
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

    /** A correção flat-field é a especificada: referência 240, piso 60, clamp 255. */
    private static void flatFieldCorrectIsExact() {
        check(PaperCleanup.flatFieldCorrect(240, 240) == 240, "flat-field: 240 sobre fundo 240 -> 240.");
        check(PaperCleanup.flatFieldCorrect(120, 120) == 240, "flat-field: 120 sobre fundo 120 -> 240.");
        check(PaperCleanup.flatFieldCorrect(40, 150) == 64, "flat-field: 40 sobre fundo 150 -> 64 (saiu "
                + PaperCleanup.flatFieldCorrect(40, 150) + ").");
        check(PaperCleanup.flatFieldCorrect(200, 50) == 255,
                "flat-field: fundo 50 usa o piso 60, 200×4 = 800 -> clamp 255 (saiu "
                        + PaperCleanup.flatFieldCorrect(200, 50) + ").");
        check(PaperCleanup.flatFieldCorrect(0, 100) == 0, "flat-field: 0 continua 0.");
        check(PaperCleanup.flatFieldCorrect(255, 255) == 240, "flat-field: 255 sobre fundo 255 -> 240.");
        check(PaperCleanup.flatFieldRadius(480) == 30, "raio: minDim 480 -> 30.");
        check(PaperCleanup.flatFieldRadius(3000) == 187, "raio: minDim 3000 -> 187.");
        check(PaperCleanup.flatFieldRadius(100) == 15, "raio: minDim 100 -> 15 (mínimo).");
        System.out.println("  correção: 240/240->240, 120/120->240, 40/150->64, 200/50->255 (piso 60), "
                + "0->0; raio: 480->30, 3000->187, 100->15.");
    }

    /**
     * Iluminação desigual: papel amarelado com gradiente 220 -> 150 e
     * tinta escura dos dois lados. Depois do Colorido Adaptativo, o papel
     * fica perto de branco nos dois lados (variação de poucos níveis,
     * contra 70 antes) e a tinta continua escura nos dois lados.
     * Tolerância de 8 níveis na variação do papel: a correção deixa o
     * papel em ~240 e o Colorido leva a ~255; o que sobra é arredondamento
     * e a amostragem bilinear do fundo.
     */
    private static void gradientPaperIsUniform() {
        int width = 200, height = 120;
        int[] page = gradientPage(width, height);
        int beforeLeft = PaperCleanup.luminance(page[60 * width + 10]);
        int beforeRight = PaperCleanup.luminance(page[60 * width + 190]);
        int[] out = applyAdaptiveColorido(page, width, height);
        int paperLeft = PaperCleanup.luminance(out[60 * width + 10]);
        int paperMid = PaperCleanup.luminance(out[60 * width + 100]);
        int paperRight = PaperCleanup.luminance(out[60 * width + 190]);
        int inkLeft = PaperCleanup.luminance(out[60 * width + 30]);
        int inkRight = PaperCleanup.luminance(out[60 * width + 170]);
        int spread = Math.max(paperLeft, Math.max(paperMid, paperRight))
                - Math.min(paperLeft, Math.min(paperMid, paperRight));
        System.out.println("  papel: antes esq. " + beforeLeft + ", dir. " + beforeRight + " (variação "
                + (beforeLeft - beforeRight) + "); depois esq. " + paperLeft + ", meio " + paperMid
                + ", dir. " + paperRight + " (variação " + spread + "); tinta esq. " + inkLeft
                + ", tinta dir. " + inkRight + ".");
        check(paperLeft >= 245 && paperMid >= 245 && paperRight >= 245,
                "Colorido Adaptativo: o papel deve ficar perto de branco nos dois lados.");
        check(spread <= 8, "Colorido Adaptativo: o papel deve ficar uniforme (variação " + spread
                + ", tolerância 8).");
        check(inkLeft <= 30 && inkRight <= 30,
                "Colorido Adaptativo: a tinta continua escura (esq. " + inkLeft + ", dir. " + inkRight + ").");
    }

    /**
     * Saturação: carimbo vermelho, carimbo azul e marca-texto amarelo,
     * dos dois lados do gradiente. O Colorido Adaptativo preserva ou
     * amplia o croma em relação ao Colorido simples (mesma limpeza +
     * saturação 1,5, sem a correção de iluminação) — a tolerância de 5
     * níveis cobre só o arredondamento e o clamp em 0/255 quando um canal
     * estoura na correção. E o croma sai maior que o da mancha original.
     */
    private static void saturationIsPreserved() {
        int width = 200, height = 120;
        int[] page = gradientPage(width, height);
        int[] adapted = applyAdaptiveColorido(page, width, height);
        int[] plain = applyColorido(page, width, height);
        int row = 60 * width;
        int[] xs = {40, 80, 120, 160};
        String[] names = {"vermelho claro", "vermelho escuro", "azul claro", "azul escuro"};
        for (int i = 0; i < xs.length; i++) {
            int x = xs[i];
            int chromaAdapted = chroma(adapted[row + x]);
            int chromaPlain = chroma(plain[row + x]);
            int chromaRaw = chroma(page[row + x]);
            System.out.println("  saturação " + names[i] + " (x=" + x + "): adaptativo " + chromaAdapted
                    + ", Colorido simples " + chromaPlain + ", original " + chromaRaw + ".");
            check(chromaAdapted >= chromaPlain - 5,
                    "Colorido Adaptativo: o " + names[i] + " deve preservar a saturação do Colorido simples "
                            + "(adaptativo " + chromaAdapted + ", simples " + chromaPlain + ").");
            check(chromaAdapted > chromaRaw,
                    "Colorido Adaptativo: o " + names[i] + " deve ganhar saturação em relação ao original "
                            + "(adaptativo " + chromaAdapted + ", original " + chromaRaw + ").");
        }
    }

    /**
     * Fluxo completo em JVM: lote com Colorido Adaptativo, ordem e filtro
     * por página sobrevivem ao save/load (persistência por nome em
     * batch.json). A exportação em PDF/JPEG com Bitmap real não roda em
     * JVM (stub) e fica para o aparelho.
     */
    private static void filterPersistsPerPage() throws Exception {
        File root = Files.createTempDirectory("colorido-adaptativo-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            check(ScanFilters.COLORIDO_ADAPTATIVO.ordinal() == 16,
                    "Colorido Adaptativo deve manter a posição 16 (os antigos não se deslocam).");
            check(ScanFilters.COLORIDO_ADAPTATIVO.colorFilter() == null,
                    "Colorido Adaptativo é adaptativo: colorFilter() deve ser nulo.");
            check(ScanFilters.COLORIDO_ADAPTATIVO.title.equals("Colorido Adaptativo"),
                    "O título do Colorido Adaptativo na tira é 'Colorido Adaptativo'.");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.COLORIDO_ADAPTATIVO, ScanFilters.CLEAN));
            check(batch.pages.size() == 2, "Lote criado com 2 páginas.");
            check(batch.pages.get(0).filter == ScanFilters.COLORIDO_ADAPTATIVO,
                    "A 1ª página guarda Colorido Adaptativo.");
            check(batch.pages.get(1).filter == ScanFilters.CLEAN,
                    "A 2ª página guarda Papel limpo.");
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"COLORIDO_ADAPTATIVO\""),
                    "batch.json persiste o filtro pelo nome COLORIDO_ADAPTATIVO.");
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.pages.get(0).filter == ScanFilters.COLORIDO_ADAPTATIVO,
                    "Colorido Adaptativo da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.CLEAN,
                    "Papel limpo da 2ª página sobrevive ao save/load.");
            System.out.println("  fluxo: 2 páginas (Colorido Adaptativo + Papel limpo), ordem e filtros "
                    + "sobrevivem ao save/load; exportação PDF/JPEG só no aparelho (Bitmap é stub em JVM).");
        } finally {
            deleteTree(root);
        }
    }

    /** Página sintética: papel amarelado em gradiente + tinta + manchas dos dois lados. */
    private static int[] gradientPage(int width, int height) {
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int level = 220 - (70 * x / width);
                page[y * width + x] = rgb(level, Math.round(level * .92f), Math.round(level * .75f));
            }
        }
        for (int y = 20; y < 100; y++) {
            for (int x = 30; x < 32; x++) page[y * width + x] = gray(40);   // tinta, lado claro
            for (int x = 170; x < 172; x++) page[y * width + x] = gray(40); // tinta, lado escuro
            for (int x = 35; x < 46; x++) page[y * width + x] = rgb(200, 60, 60);   // carimbo vermelho claro
            for (int x = 75; x < 86; x++) page[y * width + x] = rgb(180, 50, 50);   // carimbo vermelho escuro
            for (int x = 115; x < 126; x++) page[y * width + x] = rgb(60, 80, 200); // carimbo azul claro
            for (int x = 155; x < 166; x++) page[y * width + x] = rgb(50, 70, 180); // carimbo azul escuro
        }
        return page;
    }

    /** Colorido Adaptativo sobre int[]: flat-field (downscale + máximo + blur + correção) + Colorido. */
    private static int[] applyAdaptiveColorido(int[] page, int width, int height) {
        int minDim = Math.min(width, height);
        int radius = PaperCleanup.flatFieldRadius(minDim);
        float scale = radius / 2f;
        int sw = Math.max(1, Math.round(width / scale));
        int sh = Math.max(1, Math.round(height / scale));
        int[] small = PaperCleanup.downscaleAverage(page, width, height, sw, sh);
        int[] blurred = PaperCleanup.boxBlurSmall(
                PaperCleanup.maxFilterSmall(small, sw, sh), sw, sh);
        int[] corrected = Arrays.copyOf(page, page.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(corrected, y * width, (y + 1) * width);
            PaperCleanup.applyFlatFieldRow(row, y, width, height, blurred, sw, sh);
            System.arraycopy(row, 0, corrected, y * width, width);
        }
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(corrected, corrected.length), width, height);
        int[] out = Arrays.copyOf(corrected, corrected.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            cleanup.applyColorRow(row, y, height);
            System.arraycopy(row, 0, out, y * width, width);
        }
        return out;
    }

    /** Colorido simples sobre int[] (para comparar a saturação). */
    private static int[] applyColorido(int[] page, int width, int height) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            cleanup.applyColorRow(row, y, height);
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

    private static int chroma(int pixel) {
        int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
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
