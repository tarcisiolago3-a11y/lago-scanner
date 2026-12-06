package br.folha.scanner;

import java.util.Arrays;

public final class PaperCleanupTest {
    public static void main(String[] args) {
        preservesFaintInkAtThePageEdgeAndInShadow();
        preservesDarkBlueInk();
        preservesBrightColoredInk();
        removesWarmCastWithoutLosingInk();
        removesCoolCastFromPaper();
        handlesTheSmallestPage();
        respectsTheLimitAfterCropping();
        blackWhiteRemovesShadowAndKeepsInkCrisp();
        System.out.println("Papel limpo e dimensões após recorte: 7 cenários passaram.");
    }

    private static void preservesFaintInkAtThePageEdgeAndInShadow() {
        int width = 144, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        for (int y = 36; y < 96; y++) {
            Arrays.fill(page, y * width + 45, y * width + 110, gray(150));
        }
        for (int y = 52; y < 69; y++) {
            page[y * width + 2] = gray(231);
            page[y * width + 70] = gray(140);
        }
        PaperCleanup cleanup = new PaperCleanup(page, width, height);
        int[] row = apply(cleanup, page, width, height, 60);
        check(row[12] == gray(255), "O fundo claro deve ficar branco.");
        check(row[67] == gray(255), "O fundo sob a sombra deve ficar branco.");
        check(PaperCleanup.luminance(row[2]) <= 234, "O traço claro perto da margem deve aparecer.");
        check(PaperCleanup.luminance(row[70]) <= 231, "O traço sob a sombra deve aparecer.");
    }

    private static void preservesDarkBlueInk() {
        int width = 120, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(242));
        page[60 * width + 50] = 0xff1438ac;
        page[60 * width + 51] = gray(35);
        PaperCleanup cleanup = new PaperCleanup(page, width, height);
        int[] row = apply(cleanup, page, width, height, 60);
        int red = (row[50] >>> 16) & 255, blue = row[50] & 255;
        check(blue - red > 70, "A tinta azul escura deve conservar a cor.");
        check(row[51] == gray(0), "A tinta neutra escura deve ficar preta.");
    }

    private static void preservesBrightColoredInk() {
        int width = 120, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        page[60 * width + 50] = 0xffffff76;
        PaperCleanup cleanup = new PaperCleanup(page, width, height);
        int[] row = apply(cleanup, page, width, height, 60);
        int red = (row[50] >>> 16) & 255, blue = row[50] & 255;
        check(red - blue > 60 && PaperCleanup.luminance(row[50]) >= 224,
                "Um marca-texto claro deve continuar vivo e luminoso.");
        check(row[49] == gray(255), "O papel neutro próximo deve ficar branco.");
    }

    private static void removesWarmCastWithoutLosingInk() {
        int width = 144, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, 0xfff1cf9c);
        for (int y = 36; y < 96; y++) {
            Arrays.fill(page, y * width + 45, y * width + 110, 0xffb99f77);
        }
        int middle = 60 * width;
        page[middle + 10] = 0xffce2f25; // Carimbo vermelho
        page[middle + 12] = 0xff163884; // Caneta azul
        page[middle + 14] = 0xfff1d34b; // Marca-texto amarelo
        int[] row = apply(new PaperCleanup(page, width, height), page, width, height, 60);
        check(row[20] == gray(255), "A iluminação amarela deve sair do fundo.");
        check(row[80] == gray(255), "O mesmo vale para a região de sombra.");
        check(((row[10] >>> 16) & 255) - ((row[10] >>> 8) & 255) > 100,
                "O carimbo deve manter o vermelho forte.");
        check((row[12] & 255) - ((row[12] >>> 16) & 255) > 110,
                "A tinta azul deve manter sua cor.");
        int yellowRed = (row[14] >>> 16) & 255, yellowGreen = (row[14] >>> 8) & 255;
        check(yellowRed > 195 && yellowGreen > 195 && yellowGreen - (row[14] & 255) > 70,
                "O amarelo deve manter brilho e saturação.");
    }

    private static void removesCoolCastFromPaper() {
        int width = 120, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, 0xff9ebadf);
        int[] row = apply(new PaperCleanup(page, width, height), page, width, height, 60);
        check(row[60] == gray(255), "O papel sob luz fria deve ficar branco.");
    }

    private static void handlesTheSmallestPage() {
        int[] page = {gray(250)};
        new PaperCleanup(page, 1, 1).applyRow(page, 0, 1);
        check(page[0] == gray(255), "O filtro deve aceitar uma página de um pixel.");
    }

    private static void respectsTheLimitAfterCropping() {
        float[] crop = {500, 500, 3500, 500, 3500, 2500, 500, 2500};
        check(Arrays.equals(new int[] {2600, 1733}, PageGeometry.outputSize(crop, 4000, 3000, 0, 2600)),
                "O limite deve ser aplicado ao recorte de 3000 × 2000.");
        check(Arrays.equals(new int[] {3000, 2000}, PageGeometry.outputSize(crop, 4000, 3000, 0, 4800)),
                "O recorte não deve ser ampliado para alcançar o limite.");
        check(Arrays.equals(new int[] {1838, 2600}, PageGeometry.outputSize(crop, 4000, 3000, 1, 2600)),
                "O formato A4 deve manter a proporção solicitada.");
    }

    private static void blackWhiteRemovesShadowAndKeepsInkCrisp() {
        int width = 144, height = 120;
        int[] page = new int[width * height];
        Arrays.fill(page, gray(240));
        for (int y = 36; y < 96; y++) {
            Arrays.fill(page, y * width + 45, y * width + 110, gray(150));
        }
        page[60 * width + 20] = gray(40);
        page[60 * width + 70] = gray(75);
        PaperCleanup cleanup = new PaperCleanup(page, width, height);
        int[] row = Arrays.copyOfRange(page, 60 * width, 61 * width);
        cleanup.applyBlackWhiteRow(row, 60, height);
        check(row[12] == gray(255), "PB: papel claro deve ficar branco.");
        check(row[67] == gray(255), "PB: papel na sombra deve ficar branco.");
        check(row[20] == gray(0), "PB: tinta escura deve ficar preta.");
        check(row[70] == gray(0), "PB: tinta sob sombra deve ficar preta.");
    }

    private static int[] apply(PaperCleanup cleanup, int[] page, int width, int height, int y) {
        int[] row = Arrays.copyOfRange(page, y * width, (y + 1) * width);
        cleanup.applyRow(row, y, height);
        return row;
    }

    private static int gray(int value) {
        return 0xff000000 | value * 0x010101;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
