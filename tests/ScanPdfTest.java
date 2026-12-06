package br.folha.scanner;

import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

/**
 * Testa o posicionamento da imagem na folha (helpers puros extraídos de ScanPdf) e os
 * caminhos de write() que não precisam de Bitmap real. O write() com Bitmap de verdade
 * NÃO roda em JVM: android.graphics.Bitmap no android.jar é um stub que lança "Stub!".
 */
public final class ScanPdfTest {
    private static final float A4_W = PDRectangle.A4.getWidth();   // 595,28 pt
    private static final float A4_H = PDRectangle.A4.getHeight();  // 841,89 pt
    private static final float LETTER_W = PDRectangle.LETTER.getWidth();  // 612 pt
    private static final float LETTER_H = PDRectangle.LETTER.getHeight(); // 792 pt

    public static void main(String[] args) throws Exception {
        // Orientação da folha segue a imagem: paisagem usa a folha deitada.
        checkRect(ScanPdf.sheetSize(1000, 1400, A4_W, A4_H), A4_W, A4_H,
                "Imagem em retrato usa o A4 em pé.");
        checkRect(ScanPdf.sheetSize(1400, 1000, A4_W, A4_H), A4_H, A4_W,
                "Imagem em paisagem usa o A4 deitado.");
        checkRect(ScanPdf.sheetSize(1000, 1000, A4_W, A4_H), A4_W, A4_H,
                "Imagem quadrada usa o A4 em pé (não é paisagem).");
        checkRect(ScanPdf.sheetSize(1000, 1400, LETTER_W, LETTER_H), LETTER_W, LETTER_H,
                "Imagem em retrato usa a Carta em pé.");
        checkRect(ScanPdf.sheetSize(1400, 1000, LETTER_W, LETTER_H), LETTER_H, LETTER_W,
                "Imagem em paisagem usa a Carta deitada.");

        // A4, modo "Preencher folha": a imagem cobre a folha inteira, sem
        // faixas brancas e sem deformar (a proporção é a da imagem; o lado que
        // sobra sai da folha e é recortado pelo PDF).
        float[] fillPortrait = ScanPdf.placeImage(1000, 1400, A4_W, A4_H, ScanPdf.FIT_FILL);
        checkClose(fillPortrait[3], A4_H, "A4 preencher retrato: altura cobre a folha.");
        check(fillPortrait[2] > A4_W, "A4 preencher retrato: largura passa da folha (recorte lateral).");
        checkClose(fillPortrait[1], 0, "A4 preencher retrato: sem faixa em cima/embaixo.");
        check(fillPortrait[0] < 0, "A4 preencher retrato: recorte centralizado nas laterais.");
        checkClose(fillPortrait[0] + fillPortrait[2] / 2, A4_W / 2,
                "A4 preencher retrato: recorte centralizado.");
        checkRatio(fillPortrait, 1000f / 1400f, "A4 preencher retrato: proporção da imagem preservada.");
        checkCovers(fillPortrait, A4_W, A4_H, "A4 preencher retrato: cobre a folha inteira.");

        float[] fillLandscape = ScanPdf.placeImage(1400, 1000, A4_H, A4_W, ScanPdf.FIT_FILL);
        checkClose(fillLandscape[2], A4_H, "A4 preencher paisagem: largura cobre a folha deitada.");
        check(fillLandscape[3] > A4_W, "A4 preencher paisagem: altura passa da folha (recorte em cima/embaixo).");
        checkClose(fillLandscape[0], 0, "A4 preencher paisagem: sem faixa nas laterais.");
        check(fillLandscape[1] < 0, "A4 preencher paisagem: recorte centralizado em cima/embaixo.");
        checkRatio(fillLandscape, 1400f / 1000f, "A4 preencher paisagem: proporção da imagem preservada.");
        checkCovers(fillLandscape, A4_H, A4_W, "A4 preencher paisagem: cobre a folha inteira.");

        float[] fillSquare = ScanPdf.placeImage(1000, 1000, A4_W, A4_H, ScanPdf.FIT_FILL);
        checkClose(fillSquare[3], A4_H, "A4 preencher quadrado: altura cobre a folha.");
        check(fillSquare[2] > A4_W, "A4 preencher quadrado: largura passa da folha.");
        checkRatio(fillSquare, 1f, "A4 preencher quadrado: proporção 1:1 preservada.");
        checkCovers(fillSquare, A4_W, A4_H, "A4 preencher quadrado: cobre a folha inteira.");

        // A4, modo "Manter imagem inteira": a imagem inteira cabe na folha,
        // centralizada com 16 pt de margem no lado limitante.
        float[] keepPortrait = ScanPdf.placeImage(1000, 1400, A4_W, A4_H, ScanPdf.FIT_CONTAIN);
        checkClose(keepPortrait[2], A4_W - 32f, "A4 manter retrato: largura colocada (folha menos 32 pt).");
        checkClose(keepPortrait[3], 1400f * (A4_W - 32f) / 1000f, "A4 manter retrato: altura segue a proporção.");
        checkClose(keepPortrait[0], 16f, "A4 manter retrato: margem de 16 pt nas laterais.");
        checkClose(keepPortrait[1], (A4_H - keepPortrait[3]) / 2, "A4 manter retrato: centralizada na vertical.");
        checkRatio(keepPortrait, 1000f / 1400f, "A4 manter retrato: proporção da imagem preservada.");
        checkInside(keepPortrait, A4_W, A4_H, "A4 manter retrato: imagem inteira dentro da folha.");

        float[] keepLandscape = ScanPdf.placeImage(1400, 1000, A4_H, A4_W, ScanPdf.FIT_CONTAIN);
        checkClose(keepLandscape[3], A4_W - 32f, "A4 manter paisagem: altura colocada (folha menos 32 pt).");
        checkClose(keepLandscape[2], 1400f * (A4_W - 32f) / 1000f, "A4 manter paisagem: largura segue a proporção.");
        checkClose(keepLandscape[1], 16f, "A4 manter paisagem: margem de 16 pt em cima/embaixo.");
        checkClose(keepLandscape[0], (A4_H - keepLandscape[2]) / 2, "A4 manter paisagem: centralizada na horizontal.");
        checkRatio(keepLandscape, 1400f / 1000f, "A4 manter paisagem: proporção da imagem preservada.");
        checkInside(keepLandscape, A4_H, A4_W, "A4 manter paisagem: imagem inteira dentro da folha.");

        // A sobrecarga antiga (boolean a4) mapeia para os modos novos, sem deformar.
        checkRect(ScanPdf.placeImage(1000, 1400, A4_W, A4_H, true), fillPortrait[0], fillPortrait[1],
                fillPortrait[2], fillPortrait[3], "placeImage(a4=true) vira Preencher folha.");
        checkRect(ScanPdf.placeImage(1000, 1400, A4_W, A4_H, false), keepPortrait[0], keepPortrait[1],
                keepPortrait[2], keepPortrait[3], "placeImage(a4=false) vira Manter imagem inteira.");

        // Carta centraliza com 16 pt de margem no lado limitante e preserva a proporção.
        float[] portrait = ScanPdf.placeImage(1000, 1400, LETTER_W, LETTER_H, false);
        checkClose(portrait[2], 542.86f, "Carta retrato: largura colocada.");
        checkClose(portrait[3], 760f, "Carta retrato: altura colocada (limite da folha menos 32 pt).");
        checkClose(portrait[0], 34.57f, "Carta retrato: centralizada na horizontal.");
        checkClose(portrait[1], 16f, "Carta retrato: margem de 16 pt em cima e embaixo.");
        checkRatio(portrait, 1000f / 1400f, "Carta retrato: proporção da imagem preservada.");

        float[] landscape = ScanPdf.placeImage(1400, 1000, LETTER_H, LETTER_W, false);
        checkClose(landscape[2], 760f, "Carta paisagem: largura colocada (limite da folha menos 32 pt).");
        checkClose(landscape[3], 542.86f, "Carta paisagem: altura colocada.");
        checkClose(landscape[0], 16f, "Carta paisagem: margem de 16 pt nas laterais.");
        checkClose(landscape[1], 34.57f, "Carta paisagem: centralizada na vertical.");
        checkRatio(landscape, 1400f / 1000f, "Carta paisagem: proporção da imagem preservada.");

        float[] square = ScanPdf.placeImage(1000, 1000, LETTER_W, LETTER_H, false);
        checkClose(square[2], 580f, "Carta quadrado: largura colocada (folha menos 32 pt).");
        checkClose(square[3], 580f, "Carta quadrado: altura colocada.");
        checkClose(square[0], 16f, "Carta quadrado: margem de 16 pt nas laterais.");
        checkClose(square[1], 106f, "Carta quadrado: centralizada na vertical.");

        float[] panorama = ScanPdf.placeImage(2000, 500, LETTER_W, LETTER_H, false);
        checkClose(panorama[2], 580f, "Carta panorâmica: largura limitada pela folha.");
        checkClose(panorama[3], 145f, "Carta panorâmica: altura segue a proporção.");
        checkClose(panorama[0], 16f, "Carta panorâmica: margem de 16 pt nas laterais.");
        checkClose(panorama[1], 323.5f, "Carta panorâmica: centralizada na vertical.");
        checkRatio(panorama, 2000f / 500f, "Carta panorâmica: proporção da imagem preservada.");

        // Nenhum retângulo sai da sua folha (paisagem usa a folha deitada, 792 x 612).
        float[][] placedRects = {portrait, landscape, square, panorama};
        float[][] sheets = {{LETTER_W, LETTER_H}, {LETTER_H, LETTER_W}, {LETTER_W, LETTER_H}, {LETTER_W, LETTER_H}};
        for (int i = 0; i < placedRects.length; i++) {
            float[] placed = placedRects[i];
            check(placed[0] >= 0 && placed[1] >= 0, "Retângulo dentro da folha (origem).");
            check(placed[0] + placed[2] <= sheets[i][0] + 0.01f
                    && placed[1] + placed[3] <= sheets[i][1] + 0.01f,
                    "Retângulo dentro da folha (fim).");
        }

        // Nome do cache e folha padrão das Options (sem tocar em Settings de verdade).
        ScanPdf.Options options = new ScanPdf.Options();
        check(options.a4, "Options padrão usa A4.");
        check(options.imageFit == ScanPdf.FIT_FILL, "Options padrão usa Preencher folha.");
        checkClose(options.sheet.getWidth(), A4_W, "Options padrão: largura da folha A4.");
        check(options.cacheName(7).equals("scan-v4-7-a4-3600-98-CLEAN-fill-size-a4.pdf"),
                "Nome do cache inclui versão, folha, limite, qualidade, filtro, ajuste e tamanho.");
        check(new ScanPdf.Options(DocumentFormat.A4, ScanPdf.FIT_CONTAIN).cacheName(7)
                        .equals("scan-v4-7-a4-3600-98-CLEAN-contain-size-a4.pdf"),
                "Nome do cache muda com o ajuste: o PDF do outro modo não é reaproveitado.");
        check(new ScanPdf.Options(DocumentFormat.CARTA, ScanPdf.FIT_FILL).cacheName(7)
                        .contains("-letter-") && new ScanPdf.Options(DocumentFormat.CARTA, ScanPdf.FIT_FILL)
                        .cacheName(7).endsWith("-fill-size-a4.pdf"),
                "Nome do cache da Carta inclui o modelo, o ajuste e o tamanho.");

        // write() com 0 páginas gera um PDF válido e vazio; com bitmap nulo falha com IOException.
        File temp = File.createTempFile("scanpdf-test", ".pdf");
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ScanPdf.write(output, temp.getParentFile(), options, 0, index -> null);
            java.nio.file.Files.write(temp.toPath(), output.toByteArray());
            try (PDDocument document = PDDocument.load(temp)) {
                check(document.getNumberOfPages() == 0, "write() com 0 páginas gera PDF vazio válido.");
            }
            try {
                ScanPdf.write(new ByteArrayOutputStream(), temp.getParentFile(), options, 1, index -> null);
                throw new AssertionError("write() com bitmap nulo deveria falhar.");
            } catch (IOException expected) {
                check(expected.getMessage().contains("Página inválida"),
                        "write() com bitmap nulo lança IOException de página inválida.");
            }
        } finally {
            temp.delete();
        }

        System.out.println("Todos os testes do ScanPdf passaram.");
    }

    private static void checkRect(float[] actual, float width, float height, String description) {
        check(actual.length == 2, description + " (tamanho do retorno)");
        checkClose(actual[0], width, description + " (largura)");
        checkClose(actual[1], height, description + " (altura)");
    }

    private static void checkRect(float[] actual, float x, float y, float width, float height, String description) {
        check(actual.length == 4, description + " (tamanho do retorno)");
        checkClose(actual[0], x, description + " (x)");
        checkClose(actual[1], y, description + " (y)");
        checkClose(actual[2], width, description + " (largura)");
        checkClose(actual[3], height, description + " (altura)");
    }

    private static void checkRatio(float[] placed, float ratio, String description) {
        checkClose(placed[2] / placed[3], ratio, description);
    }

    /** O retângulo cobre a folha inteira (pode passar das bordas: é o recorte). */
    private static void checkCovers(float[] placed, float width, float height, String description) {
        check(placed[0] <= 0.01f && placed[1] <= 0.01f, description + " (começa antes ou na borda)");
        check(placed[0] + placed[2] >= width - 0.01f && placed[1] + placed[3] >= height - 0.01f,
                description + " (termina depois ou na borda)");
    }

    /** O retângulo inteiro cabe dentro da folha. */
    private static void checkInside(float[] placed, float width, float height, String description) {
        check(placed[0] >= -0.01f && placed[1] >= -0.01f, description + " (origem dentro da folha)");
        check(placed[0] + placed[2] <= width + 0.01f && placed[1] + placed[3] <= height + 0.01f,
                description + " (fim dentro da folha)");
    }

    private static void checkClose(float actual, float expected, String description) {
        if (Math.abs(actual - expected) > 0.01f) {
            throw new AssertionError(description + " Esperado " + expected + ", obtido " + actual + ".");
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
