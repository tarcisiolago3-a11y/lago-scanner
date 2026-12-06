package br.folha.scanner;

import java.util.Arrays;

/**
 * Revisão do filtro Preto e branco (1.48): reproduz os defeitos em imagens
 * sintéticas e mede antes/depois. Cada cenário imprime a medição e verifica
 * um limite; um limite estourado é um defeito confirmado.
 *
 * Medições na 1.47 (antes da correção), papel 240:
 * - lápis 215 (queda 25) -> saída 246 (some); lápis 205 (queda 35) -> 200 (fraco)
 * - marca-texto amarelo 0xfff1d34b -> saída 196 (quase some)
 * - carimbo verde-claro 0xffa8e0a8 -> saída 174 (desbotado)
 * - pontos escuros isolados (cinza 30) -> pretos (defeito medido, sem correção:
 *   um ponto isolado é indistinguível do traço de 1 px que o teste anterior
 *   exige preservar; ver o cenário de ruído)
 */
public final class BlackWhiteReviewTest {
    public static void main(String[] args) {
        int failures = 0;
        failures += run(BlackWhiteReviewTest::faintPencilSurvives);
        failures += run(BlackWhiteReviewTest::coloredStampSurvives);
        failures += run(BlackWhiteReviewTest::gradientShadowKeepsPaperWhiteAndInkBlack);
        failures += run(BlackWhiteReviewTest::warmPaperStaysWhite);
        failures += run(BlackWhiteReviewTest::noiseIsMeasured);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) da revisão do Preto e branco falharam.");
        System.out.println("Revisão do Preto e branco: 5 cenários passaram.");
    }

    private static int run(Runnable scenario) {
        try {
            scenario.run();
            return 0;
        } catch (AssertionError e) {
            System.out.println("  FALHOU: " + e.getMessage());
            return 1;
        }
    }

    /** Texto fraco (lápis/caneta clara) não pode sumir. */
    private static void faintPencilSurvives() {
        int width = 144, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        // Traços de lápis de 2 px de largura, em cinza 205 e 215.
        for (int y = 20; y < 100; y++) {
            page[y * width + 40] = gray(205);
            page[y * width + 41] = gray(205);
            page[y * width + 80] = gray(215);
            page[y * width + 81] = gray(215);
        }
        int[] out = applyBw(page, width, height);
        int pencil205 = PaperCleanup.luminance(out[60 * width + 40]);
        int pencil215 = PaperCleanup.luminance(out[60 * width + 80]);
        int paper = PaperCleanup.luminance(out[60 * width + 10]);
        System.out.println("  lápis 205 -> " + pencil205 + "; lápis 215 -> " + pencil215
                + "; papel -> " + paper);
        check(paper == 255, "PB revisão: o papel deve ficar branco.");
        check(pencil205 <= 160, "PB revisão: o lápis 205 deve ficar bem visível (saiu " + pencil205 + ").");
        check(pencil215 <= 200, "PB revisão: o lápis 215 não pode sumir (saiu " + pencil215 + ").");
    }

    /** Carimbo/assinatura colorida de luminância alta não pode sumir. */
    private static void coloredStampSurvives() {
        int width = 120, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        int middle = 60 * width;
        page[middle + 20] = 0xfff1d34b; // Marca-texto amarelo
        page[middle + 40] = 0xffa8e0a8; // Carimbo verde-claro
        page[middle + 60] = 0xfff8e060; // Amarelo pálido, croma alto
        page[middle + 80] = 0xffce2f25; // Carimbo vermelho escuro (controle)
        int[] out = applyBw(page, width, height);
        int yellow = PaperCleanup.luminance(out[middle + 20]);
        int greenStamp = PaperCleanup.luminance(out[middle + 40]);
        int paleYellow = PaperCleanup.luminance(out[middle + 60]);
        int redStamp = PaperCleanup.luminance(out[middle + 80]);
        System.out.println("  marca-texto amarelo -> " + yellow + "; carimbo verde-claro -> " + greenStamp
                + "; amarelo pálido -> " + paleYellow + "; carimbo vermelho -> " + redStamp);
        check(yellow <= 128, "PB revisão: o marca-texto amarelo não pode sumir (saiu " + yellow + ").");
        check(greenStamp <= 128, "PB revisão: o carimbo verde-claro não pode sumir (saiu " + greenStamp + ").");
        check(paleYellow <= 128, "PB revisão: o amarelo pálido de croma alto não pode sumir (saiu " + paleYellow + ").");
        check(redStamp == 0, "PB revisão: o carimbo vermelho escuro deve ficar preto.");
    }

    /** Sombra em gradiente: o papel acompanha a luz e a tinta continua preta. */
    private static void gradientShadowKeepsPaperWhiteAndInkBlack() {
        int width = 200, height = 120;
        int[] page = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                page[y * width + x] = gray(240 - (90 * x / width));
            }
        }
        for (int y = 20; y < 100; y++) {
            page[y * width + 30] = gray(40);
            page[y * width + 170] = gray(40);
        }
        int[] out = applyBw(page, width, height);
        int paperLeft = PaperCleanup.luminance(out[60 * width + 10]);
        int paperRight = PaperCleanup.luminance(out[60 * width + 190]);
        int inkLeft = PaperCleanup.luminance(out[60 * width + 30]);
        int inkRight = PaperCleanup.luminance(out[60 * width + 170]);
        System.out.println("  sombra em gradiente: papel esq. -> " + paperLeft + ", papel dir. -> " + paperRight
                + "; tinta esq. -> " + inkLeft + ", tinta dir. -> " + inkRight);
        check(paperLeft == 255 && paperRight == 255, "PB revisão: o papel no gradiente deve ficar branco.");
        check(inkLeft == 0 && inkRight == 0, "PB revisão: a tinta no gradiente deve ficar preta.");
    }

    /** Fundo amarelado continua branco e a tinta preta. */
    private static void warmPaperStaysWhite() {
        int width = 120, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, 0xfff1cf9c);
        page[60 * width + 50] = gray(40);
        int[] out = applyBw(page, width, height);
        int paper = PaperCleanup.luminance(out[60 * width + 20]);
        int ink = PaperCleanup.luminance(out[60 * width + 50]);
        System.out.println("  papel amarelado -> " + paper + "; tinta -> " + ink);
        check(paper == 255, "PB revisão: o papel amarelado deve ficar branco.");
        check(ink == 0, "PB revisão: a tinta sobre papel amarelado deve ficar preta.");
    }

    /**
     * Ruído/sujeira: pontos escuros isolados viram pontos pretos. Medido, mas
     * SEM correção nesta versão: um ponto isolado é idêntico ao traço de 1 px
     * que blackWhiteRemovesShadowAndKeepsInkCrisp exige preservar, então
     * qualquer remoção por vizinhança quebraria a suíte anterior. O cenário
     * só documenta a contagem, sem impor limite.
     */
    private static void noiseIsMeasured() {
        int width = 144, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        int specks = 0;
        for (int i = 0; i < 12; i++) {
            int x = 10 + i * 10, y = 10 + (i % 5) * 20;
            page[y * width + x] = gray(30);
            specks++;
        }
        int[] out = applyBw(page, width, height);
        int black = 0;
        for (int value : out) if (value == gray(0)) black++;
        System.out.println("  ruído: " + specks + " pontos isolados -> " + black + " pixels pretos (sem correção na 1.48).");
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

    private static int gray(int value) {
        return 0xff000000 | value * 0x010101;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
