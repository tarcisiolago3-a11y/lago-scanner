package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * Colorido (1.51): papel limpo + saturação 1,5.
 *
 * O filtro reaproveita a limpeza de papel do Papel limpo (balanceamento
 * por ganhos locais + correção tonal) e, sobre o pixel já limpo, aumenta
 * a saturação em torno da luminância (fator {@link PaperCleanup#SATURATION_GAIN}).
 * O modo de cor do CamScanner é o "magic" (interno 2), mas os smali dele
 * não contêm nenhum parâmetro numérico identificável — o fator 1,5 é o
 * padrão escolhido aqui e está explícito no código para o usuário ajustar.
 *
 * A exportação em PDF/JPEG com Bitmap de verdade NÃO roda em JVM
 * (android.graphics.Bitmap no android.jar é um stub): o caminho de
 * renderização (CropView.renderEdit -> ScanFilters.applyAdaptive) e a
 * exportação ficam para o teste no aparelho — aqui a persistência e a
 * lógica por linhas são verificadas.
 */
public final class ColoridoTest {
    public static void main(String[] args) throws Exception {
        int failures = 0;
        failures += run(ColoridoTest::saturationIncreases);
        failures += run(ColoridoTest::paperLightens);
        failures += run(ColoridoTest::luminanceIsPreserved);
        failures += run(ColoridoTest::filterPersistsPerPage);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) do Colorido falharam.");
        System.out.println("Colorido: 4 cenários passaram.");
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
     * Saturação: carimbo vermelho, carimbo azul e marca-texto amarelo ficam
     * mais saturados que no Papel limpo (mesma limpeza, sem o ganho); cinza,
     * branco e preto não mudam de matiz — cinza continua com os três canais
     * iguais, branco continua 255 e preto continua 0.
     */
    private static void saturationIncreases() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        for (int y = 20; y < 100; y++) {
            for (int x = 30; x < 50; x++) page[y * width + x] = rgb(200, 60, 60);   // carimbo vermelho
            for (int x = 70; x < 90; x++) page[y * width + x] = rgb(60, 80, 200);   // carimbo azul
            for (int x = 110; x < 130; x++) page[y * width + x] = rgb(240, 200, 60); // marca-texto amarelo
            for (int x = 150; x < 170; x++) page[y * width + x] = gray(128);        // cinza
        }
        page[60 * width + 10] = gray(255); // branco
        page[60 * width + 190] = gray(0);  // preto
        int[] colorido = applyColorido(page, width, height);
        int[] clean = applyClean(page, width, height);
        int row = 60 * width;
        int redChromaColorido = chroma(colorido[row + 40]);
        int redChromaClean = chroma(clean[row + 40]);
        int blueChromaColorido = chroma(colorido[row + 80]);
        int blueChromaClean = chroma(clean[row + 80]);
        int yellowChromaColorido = chroma(colorido[row + 120]);
        int yellowChromaClean = chroma(clean[row + 120]);
        int grayPixel = colorido[row + 160];
        int whitePixel = colorido[row + 10];
        int blackPixel = colorido[row + 190];
        System.out.println("  saturação (croma Colorido / Papel limpo): vermelho " + redChromaColorido
                + " / " + redChromaClean + "; azul " + blueChromaColorido + " / " + blueChromaClean
                + "; amarelo " + yellowChromaColorido + " / " + yellowChromaClean
                + "; cinza sai (" + red(grayPixel) + "," + green(grayPixel) + "," + blue(grayPixel)
                + "); branco sai (" + red(whitePixel) + "," + green(whitePixel) + "," + blue(whitePixel)
                + "); preto sai (" + red(blackPixel) + "," + green(blackPixel) + "," + blue(blackPixel) + ").");
        check(redChromaColorido > redChromaClean + 20,
                "Colorido: o carimbo vermelho deve ganhar saturação (croma " + redChromaColorido
                        + " contra " + redChromaClean + " do Papel limpo).");
        check(blueChromaColorido > blueChromaClean + 20,
                "Colorido: o carimbo azul deve ganhar saturação (croma " + blueChromaColorido
                        + " contra " + blueChromaClean + " do Papel limpo).");
        check(yellowChromaColorido > yellowChromaClean + 20,
                "Colorido: o marca-texto amarelo deve ganhar saturação (croma " + yellowChromaColorido
                        + " contra " + yellowChromaClean + " do Papel limpo).");
        check(red(grayPixel) == green(grayPixel) && green(grayPixel) == blue(grayPixel),
                "Colorido: cinza continua cinza (canais iguais).");
        check(whitePixel == 0xffffffff, "Colorido: branco continua branco.");
        check(blackPixel == 0xff000000, "Colorido: preto continua preto.");
    }

    /**
     * Papel: papel amarelado e sombreado (gradiente 220 -> 150, com tom
     * amarelado) clareia para perto de branco, como no Papel limpo — a
     * luminância do papel depois do Colorido fica perto da do Papel limpo
     * e bem acima da de antes.
     */
    private static void paperLightens() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int level = 220 - (70 * x / width);
                page[y * width + x] = rgb(level, Math.round(level * .92f), Math.round(level * .75f));
            }
        }
        for (int y = 20; y < 100; y++) {
            page[y * width + 100] = gray(60); // tinta, para o fundo não ser só papel
        }
        int beforeLeft = PaperCleanup.luminance(page[60 * width + 10]);
        int beforeRight = PaperCleanup.luminance(page[60 * width + 190]);
        int[] colorido = applyColorido(page, width, height);
        int[] clean = applyClean(page, width, height);
        int row = 60 * width;
        int paperLeft = PaperCleanup.luminance(colorido[row + 10]);
        int paperMid = PaperCleanup.luminance(colorido[row + 60]);
        int paperRight = PaperCleanup.luminance(colorido[row + 190]);
        int cleanLeft = PaperCleanup.luminance(clean[row + 10]);
        int cleanRight = PaperCleanup.luminance(clean[row + 190]);
        int ink = PaperCleanup.luminance(colorido[row + 100]);
        System.out.println("  papel: antes esq. " + beforeLeft + ", dir. " + beforeRight
                + "; depois (Colorido) esq. " + paperLeft + ", meio " + paperMid + ", dir. " + paperRight
                + " (Papel limpo esq. " + cleanLeft + ", dir. " + cleanRight + "); tinta " + ink + ".");
        check(paperLeft >= 245 && paperMid >= 245 && paperRight >= 245,
                "Colorido: o papel amarelado/sombreado deve clarear para perto de branco.");
        check(Math.abs(paperLeft - cleanLeft) <= 6 && Math.abs(paperRight - cleanRight) <= 6,
                "Colorido: o papel deve clarear tanto quanto no Papel limpo.");
        check(ink <= 100, "Colorido: a tinta continua escura (saiu " + ink + ").");
    }

    /**
     * Luminância: o ganho de saturação, por si só, não muda a luminância —
     * a média ponderada dos canais é invariante ao ganho (luma + (canal -
     * luma) × g). A tolerância de 8 níveis cobre só o arredondamento e o
     * clamp em 0/255 quando um canal estoura (o canal que bate no teto ou
     * no piso deixa de compensar o outro); a limpeza de papel, que muda a
     * luminância, é a mesma nos dois lados da comparação (Colorido x Papel
     * limpo). A saída fica sempre entre 0 e 255.
     */
    private static void luminanceIsPreserved() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        int[][] samples = {
                {200, 60, 60}, {60, 80, 200}, {240, 200, 60}, {180, 40, 140},
                {40, 160, 90}, {230, 120, 30}, {90, 90, 180}, {255, 0, 0}, {0, 200, 200}
        };
        for (int i = 0; i < samples.length; i++) {
            int x0 = 15 + i * 20;
            for (int y = 20; y < 100; y++) {
                for (int x = x0; x < x0 + 14; x++) {
                    page[y * width + x] = rgb(samples[i][0], samples[i][1], samples[i][2]);
                }
            }
        }
        int[] colorido = applyColorido(page, width, height);
        int[] clean = applyClean(page, width, height);
        int maxDiff = 0;
        int worst = -1;
        for (int i = 0; i < samples.length; i++) {
            int x = 15 + i * 20 + 7;
            int pixel = colorido[60 * width + x];
            check(red(pixel) >= 0 && red(pixel) <= 255 && green(pixel) >= 0 && green(pixel) <= 255
                            && blue(pixel) >= 0 && blue(pixel) <= 255,
                    "Colorido: canal fora de 0–255 na amostra " + i + ".");
            int diff = Math.abs(PaperCleanup.luminance(pixel)
                    - PaperCleanup.luminance(clean[60 * width + x]));
            if (diff > maxDiff) { maxDiff = diff; worst = i; }
        }
        System.out.println("  luminância: maior diferença Colorido x Papel limpo = " + maxDiff
                + " níveis (amostra " + worst + ", RGB "
                + samples[worst][0] + "," + samples[worst][1] + "," + samples[worst][2] + "); tolerância 8.");
        check(maxDiff <= 8, "Colorido: o ganho de saturação não pode mudar a luminância em mais de "
                + "8 níveis (maior diferença " + maxDiff + ").");
    }

    /**
     * Fluxo completo em JVM: duas páginas com filtros diferentes, ordem e
     * filtro por página sobrevivem ao save/load (persistência por nome em
     * batch.json); editPage sincroniza o filtro. A exportação em PDF/JPEG
     * com Bitmap real não roda em JVM (stub) e fica para o aparelho.
     */
    private static void filterPersistsPerPage() throws Exception {
        File root = Files.createTempDirectory("colorido-test").toFile();
        try {
            BatchStore store = new BatchStore(root);
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            check(ScanFilters.COLORIDO.ordinal() == 12,
                    "Colorido deve manter a posição 12 (os filtros novos não deslocam os antigos).");
            check(ScanFilters.COLORIDO.colorFilter() == null,
                    "Colorido é adaptativo: colorFilter() deve ser nulo.");
            check(PaperCleanup.SATURATION_GAIN == 1.5f,
                    "O ganho de saturação do Colorido deve ser 1,5.");
            BatchStore.Batch batch = store.append(null, Arrays.asList(first, second), null, null,
                    Arrays.asList(ScanFilters.COLORIDO, ScanFilters.CLEAN));
            check(batch.pages.size() == 2, "Lote criado com 2 páginas.");
            check(batch.pages.get(0).filter == ScanFilters.COLORIDO,
                    "A 1ª página guarda Colorido.");
            check(batch.pages.get(1).filter == ScanFilters.CLEAN,
                    "A 2ª página guarda Papel limpo.");
            String savedJson = new String(Files.readAllBytes(
                    new File(batch.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"COLORIDO\""),
                    "batch.json persiste o filtro pelo nome COLORIDO.");
            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.pages.get(0).filter == ScanFilters.COLORIDO,
                    "Colorido da 1ª página sobrevive ao save/load.");
            check(loaded.pages.get(1).filter == ScanFilters.CLEAN,
                    "Papel limpo da 2ª página sobrevive ao save/load.");
            check(loaded.pages.get(0).source.getName().equals(batch.pages.get(0).source.getName())
                    && loaded.pages.get(1).source.getName().equals(batch.pages.get(1).source.getName()),
                    "A ordem das páginas sobrevive ao save/load.");
            float[] corners = {0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f};
            BatchStore.Batch edited = store.editPage(loaded, 1,
                    new BatchStore.Edit(corners, 0, ScanFilters.COLORIDO));
            check(store.load(edited.id()).pages.get(1).filter == ScanFilters.COLORIDO,
                    "editPage sincroniza o filtro da 2ª página para Colorido.");
            System.out.println("  fluxo: 2 páginas (Colorido + Papel limpo), ordem e filtros "
                    + "sobrevivem ao save/load; exportação PDF/JPEG só no aparelho (Bitmap é stub em JVM).");
        } finally {
            deleteTree(root);
        }
    }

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

    private static int[] applyClean(int[] page, int width, int height) {
        PaperCleanup cleanup = new PaperCleanup(Arrays.copyOf(page, page.length), width, height);
        int[] out = Arrays.copyOf(page, page.length);
        for (int y = 0; y < height; y++) {
            int[] row = Arrays.copyOfRange(out, y * width, (y + 1) * width);
            cleanup.applyRow(row, y, height);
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
        int r = red(pixel), g = green(pixel), b = blue(pixel);
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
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
