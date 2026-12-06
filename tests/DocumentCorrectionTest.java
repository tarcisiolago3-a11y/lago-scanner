package br.folha.scanner;

import java.util.Arrays;

public final class DocumentCorrectionTest {
    public static void main(String[] args) {
        findsAnOffCenterSlantedFold();
        leavesFlatPagesFlatAndEstimatesBowedText();
        distinguishesSupportedAndUnsupportedEdges();
        liftsShadowsWhileKeepingFaintAndColoredInk();
        System.out.println("Dobra, curvatura, confiança do recorte e Sombras suaves passaram.");
    }

    private static void findsAnOffCenterSlantedFold() {
        int width = 220, height = 170;
        int[] image = new int[width * height];
        Arrays.fill(image, gray(225));
        check(BookAnalysis.fold(image, width, height) == null, "Uma página uniforme não deve gerar dobra.");
        for (int y = 0; y < height; y++) {
            int fold = Math.round(width * (.38f + .12f * y / height));
            for (int x = fold - 4; x <= fold + 4; x++) image[y * width + x] = gray(110);
            for (int x = 24; x < width - 20; x++) {
                if (Math.abs(x - fold) > 13 && y % 13 < 2 && x % 11 < 7) image[y * width + x] = gray(42);
            }
        }
        float[] found = BookAnalysis.fold(image, width, height);
        check(found != null && Math.abs(found[0] - .38f) < .035f && Math.abs(found[1] - .50f) < .035f,
                "A dobra inclinada e fora do centro deve ser sugerida.");
    }

    private static void leavesFlatPagesFlatAndEstimatesBowedText() {
        int width = 180, height = 240;
        for (float amplitude : new float[]{0, .054f, -.054f}) {
            int[] page = new int[width * height];
            Arrays.fill(page, gray(242));
            for (int y = 33; y < height - 30; y += 15) {
                for (int x = 20; x < width - 20; x++) {
                    if (x % 13 > 8) continue;
                    float position = x / (float)(width - 1);
                    int shift = Math.round(4 * position * (1 - position) * height * amplitude);
                    page[(y + shift) * width + x] = gray(45);
                    page[(y + shift + 1) * width + x] = gray(45);
                }
            }
            BookCurve curve = BookAnalysis.curve(page, width, height);
            check(Math.abs(curve.start - amplitude) < .02f, "O arco sugerido deve acompanhar as linhas.");
        }
    }

    private static void distinguishesSupportedAndUnsupportedEdges() {
        int size = 120;
        float[] corners = {.2f, .2f, .8f, .2f, .8f, .8f, .2f, .8f};
        DocumentEdges.PhotoContour contour = new DocumentEdges.PhotoContour(corners, false);
        int[] samples = new int[size * size];
        Arrays.fill(samples, gray(90));
        for (int y = 24; y <= 95; y++) Arrays.fill(samples, y * size + 24, y * size + 96, gray(225));
        check(DocumentEdges.supportedCrop(samples, size, size, contour), "Bordas nítidas devem ser aceitas.");
        for (int y = 0; y < 26; y++) Arrays.fill(samples, y * size + 24, y * size + 96, gray(225));
        check(!DocumentEdges.supportedCrop(samples, size, size, contour), "Contorno sem borda superior precisa de revisão.");
    }

    private static void liftsShadowsWhileKeepingFaintAndColoredInk() {
        int width = 160, height = 120;
        int[] sample = new int[width * height];
        Arrays.fill(sample, gray(238));
        for (int y = 0; y < height; y++) Arrays.fill(sample, y * width + 80, (y + 1) * width, gray(150));
        PaperCleanup cleanup = new PaperCleanup(sample, width, height);
        int[] row = Arrays.copyOf(sample, width);
        row[115] = gray(110);
        row[125] = 0xff4e3691;
        cleanup.applyRow(row, 60, height, true);
        int paper = PaperCleanup.luminance(row[105]);
        check(paper >= 233, "O papel sombreado deve clarear.");
        check(paper - PaperCleanup.luminance(row[115]) >= 35, "O traço claro deve continuar legível.");
        check((row[125] & 255) - ((row[125] >> 16) & 255) >= 50, "A tinta colorida deve conservar a cor.");
    }

    private static int gray(int value) { return 0xff000000 | value * 0x10101; }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
