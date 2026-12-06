package br.folha.scanner;

import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;

/** Testa os modelos de documentos: dimensões, proporções, códigos de formato e a integração com PageGeometry e ScanPdf. */
public final class DocumentFormatTest {
    public static void main(String[] args) {
        // Dimensões em milímetros e proporção largura/altura em retrato.
        checkClose(DocumentFormat.A4.aspectPortrait(), 210d / 297, "A4: proporção em retrato.");
        check(DocumentFormat.A4.widthMm() == 210 && DocumentFormat.A4.heightMm() == 297, "A4: 210×297 mm.");
        checkClose(DocumentFormat.CARTA.aspectPortrait(), 216d / 279, "Carta: proporção em retrato.");
        checkClose(DocumentFormat.OFICIO.aspectPortrait(), 216d / 330, "Ofício: proporção em retrato.");
        checkClose(DocumentFormat.A5.aspectPortrait(), 148d / 210, "A5: proporção em retrato.");
        checkClose(DocumentFormat.A6.aspectPortrait(), 105d / 148, "A6: proporção em retrato.");
        check(DocumentFormat.RG_CNH.widthMm() == 54 && DocumentFormat.RG_CNH.heightMm() == 86,
                "RG/CNH: 54×86 mm em retrato (86×54 mm na horizontal).");
        checkClose(DocumentFormat.RG_CNH.aspectPortrait(), 54d / 86, "RG/CNH: proporção em retrato.");
        checkClose(DocumentFormat.RG_CNH.aspect(true), 86d / 54, "RG/CNH: proporção em paisagem.");
        checkClose(DocumentFormat.FOTO_3X4.aspectPortrait(), 30d / 40, "Foto 3×4: proporção em retrato.");
        checkClose(DocumentFormat.FOTO_3X4.aspect(true), 40d / 30, "Foto 3×4: proporção em paisagem.");
        checkClose(DocumentFormat.QUADRADO.aspectPortrait(), 1, "Quadrado: proporção 1:1.");

        // Tamanho da folha em pontos (1 mm = 72/25,4 pt).
        checkRect(DocumentFormat.A4, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight(),
                "A4: folha em pontos igual ao A4 do PDFBox.");
        checkRect(DocumentFormat.CARTA, 612.28f, 790.87f, "Carta: folha em pontos (216×279 mm).");
        checkRect(DocumentFormat.OFICIO, 612.28f, 935.43f, "Ofício: folha em pontos.");
        checkRect(DocumentFormat.A5, 419.53f, 595.28f, "A5: folha em pontos.");
        checkRect(DocumentFormat.A6, 297.64f, 419.53f, "A6: folha em pontos.");
        checkRect(DocumentFormat.RG_CNH, 153.07f, 243.78f, "RG/CNH: folha em pontos.");
        checkRect(DocumentFormat.FOTO_3X4, 85.04f, 113.39f, "Foto 3×4: folha em pontos.");
        checkRect(DocumentFormat.QUADRADO, 595.28f, 595.28f, "Quadrado: folha quadrada em pontos.");

        // Códigos de formato de recorte: 0–4 mantêm o significado antigo.
        check(DocumentFormat.forCropFormat(0) == null, "Código 0 é Automático, sem modelo.");
        check(DocumentFormat.forCropFormat(1) == DocumentFormat.A4, "Código 1 continua A4.");
        check(DocumentFormat.forCropFormat(2) == DocumentFormat.A4, "Código 2 continua A4.");
        check(DocumentFormat.forCropFormat(3) == DocumentFormat.CARTA, "Código 3 continua Carta.");
        check(DocumentFormat.forCropFormat(4) == DocumentFormat.CARTA, "Código 4 continua Carta.");
        check(DocumentFormat.forCropFormat(5) == DocumentFormat.OFICIO, "Código 5 é Ofício.");
        check(DocumentFormat.forCropFormat(7) == DocumentFormat.A5, "Código 7 é A5.");
        check(DocumentFormat.forCropFormat(9) == DocumentFormat.A6, "Código 9 é A6.");
        check(DocumentFormat.forCropFormat(11) == DocumentFormat.RG_CNH, "Código 11 é RG/CNH.");
        check(DocumentFormat.forCropFormat(13) == DocumentFormat.FOTO_3X4, "Código 13 é Foto 3×4.");
        check(DocumentFormat.forCropFormat(15) == DocumentFormat.QUADRADO, "Código 15 é Quadrado.");
        check(DocumentFormat.forCropFormat(16) == null, "Código 16 é inválido.");
        check(DocumentFormat.forCropFormat(-1) == null, "Código -1 é inválido.");
        check(DocumentFormat.forCropFormat(99) == null, "Código 99 é inválido.");

        // Proporção fixada pelo código de recorte.
        checkClose(DocumentFormat.aspectForCropFormat(1), 210d / 297, "Código 1 fixa a proporção do A4 retrato.");
        checkClose(DocumentFormat.aspectForCropFormat(2), 297d / 210, "Código 2 fixa a proporção do A4 paisagem.");
        checkClose(DocumentFormat.aspectForCropFormat(3), 216d / 279, "Código 3 fixa a proporção da Carta retrato.");
        checkClose(DocumentFormat.aspectForCropFormat(5), 216d / 330, "Código 5 fixa a proporção do Ofício retrato.");
        checkClose(DocumentFormat.aspectForCropFormat(6), 330d / 216, "Código 6 fixa a proporção do Ofício paisagem.");
        checkClose(DocumentFormat.aspectForCropFormat(12), 86d / 54, "Código 12 fixa a proporção do RG/CNH paisagem.");
        checkClose(DocumentFormat.aspectForCropFormat(14), 40d / 30, "Código 14 fixa a proporção da Foto 3×4 paisagem.");
        checkClose(DocumentFormat.aspectForCropFormat(15), 1, "Código 15 fixa a proporção 1:1.");
        check(Double.isNaN(DocumentFormat.aspectForCropFormat(0)), "Código 0 não fixa proporção.");
        check(Double.isNaN(DocumentFormat.aspectForCropFormat(99)), "Código inválido não fixa proporção.");

        // Modelo + orientação voltam ao mesmo código, e vice-versa.
        for (DocumentFormat format : DocumentFormat.values()) {
            for (boolean landscape : new boolean[] {false, true}) {
                int code = DocumentFormat.cropFormat(format, landscape);
                check(DocumentFormat.forCropFormat(code) == format,
                        "cropFormat volta ao modelo " + format.name + " (paisagem=" + landscape + ").");
                checkClose(DocumentFormat.aspectForCropFormat(code), format.aspect(landscape),
                        "Código " + code + " fixa a proporção do modelo " + format.name + ".");
            }
        }
        check(DocumentFormat.cropFormat(null, false) == 0, "Modelo nulo vira Automático.");

        // Girar troca retrato/paisagem no par; Automático, Quadrado e inválidos não mudam.
        check(DocumentFormat.flippedCropFormat(1) == 2, "Girar: A4 retrato vira paisagem.");
        check(DocumentFormat.flippedCropFormat(2) == 1, "Girar: A4 paisagem vira retrato.");
        check(DocumentFormat.flippedCropFormat(5) == 6, "Girar: Ofício retrato vira paisagem.");
        check(DocumentFormat.flippedCropFormat(14) == 13, "Girar: Foto 3×4 paisagem vira retrato.");
        check(DocumentFormat.flippedCropFormat(0) == 0, "Girar: Automático não muda.");
        check(DocumentFormat.flippedCropFormat(15) == 15, "Girar: Quadrado não muda.");
        check(DocumentFormat.flippedCropFormat(99) == 99, "Girar: código inválido não muda.");

        // Escolha de formato da página (Settings.pageIndex()) vira código de
        // recorte na orientação da foto; é o que a câmera grava por foto.
        check(DocumentFormat.cropFormatForPageIndex(-1, false) == 0,
                "Sem escolha da câmera, o recorte é Automático.");
        check(DocumentFormat.cropFormatForPageIndex(-1, true) == 0,
                "Sem escolha da câmera, o recorte é Automático em paisagem.");
        check(DocumentFormat.cropFormatForPageIndex(0, false) == 1, "A4 em retrato é o código 1.");
        check(DocumentFormat.cropFormatForPageIndex(0, true) == 2, "A4 em paisagem é o código 2.");
        check(DocumentFormat.cropFormatForPageIndex(1, false) == 3, "Carta em retrato é o código 3.");
        check(DocumentFormat.cropFormatForPageIndex(2, true) == 6, "Ofício em paisagem é o código 6.");
        check(DocumentFormat.cropFormatForPageIndex(3, false) == 7, "A5 em retrato é o código 7.");
        check(DocumentFormat.cropFormatForPageIndex(4, true) == 10, "A6 em paisagem é o código 10.");
        check(DocumentFormat.cropFormatForPageIndex(5, false) == 11, "RG/CNH em retrato é o código 11.");
        check(DocumentFormat.cropFormatForPageIndex(5, true) == 12, "RG/CNH em paisagem é o código 12.");
        check(DocumentFormat.cropFormatForPageIndex(6, false) == 13, "Foto 3×4 em retrato é o código 13.");
        check(DocumentFormat.cropFormatForPageIndex(6, true) == 14, "Foto 3×4 em paisagem é o código 14.");
        check(DocumentFormat.cropFormatForPageIndex(7, false) == 15, "Quadrado em retrato é o código 15.");
        check(DocumentFormat.cropFormatForPageIndex(7, true) == 15, "Quadrado ignora a orientação.");
        check(DocumentFormat.cropFormatForPageIndex(99, false) == 1,
                "Índice fora do intervalo vira A4 em retrato.");
        check(DocumentFormat.cropFormatForPageIndex(99, true) == 2,
                "Índice fora do intervalo vira A4 em paisagem.");

        // Rótulos de proporção no formato do diálogo.
        check(DocumentFormat.ratioLabel(210d / 297).equals("1:1,41"), "Rótulo do A4 retrato.");
        check(DocumentFormat.ratioLabel(297d / 210).equals("1,41:1"), "Rótulo do A4 paisagem.");
        check(DocumentFormat.ratioLabel(86d / 54).equals("1,59:1"), "Rótulo do RG/CNH paisagem.");
        check(DocumentFormat.ratioLabel(30d / 40).equals("1:1,33"), "Rótulo da Foto 3×4 retrato.");
        check(DocumentFormat.ratioLabel(1).equals("1:1"), "Rótulo do Quadrado.");
        check(DocumentFormat.ratioLabel(0).equals(""), "Proporção inválida não tem rótulo.");

        // Opções do diálogo "Formato do papel": Automático + todos os modelos.
        String[] labels = DocumentFormat.cropOptionLabels();
        int[] codes = DocumentFormat.cropOptionCodes();
        check(labels.length == 16 && codes.length == 16, "Diálogo lista 16 opções.");
        check(labels[0].equals("Automático"), "Primeira opção do diálogo é Automático.");
        check(labels[DocumentFormat.A5_PORTRAIT].equals("A5 · Retrato — 1:1,42"),
                "Diálogo lista A5 retrato com proporção.");
        check(labels[DocumentFormat.RG_CNH_LANDSCAPE].equals("RG/CNH · Paisagem — 1,59:1"),
                "Diálogo lista RG/CNH paisagem com proporção.");
        check(labels[DocumentFormat.SQUARE].equals("Quadrado — 1:1"), "Diálogo lista Quadrado sem orientação.");
        for (int i = 0; i < codes.length; i++) {
            check(codes[i] == i, "Código da opção " + i + " é o próprio índice.");
            check(DocumentFormat.cropOptionIndex(codes[i]) == i, "Índice da opção " + i + " volta ao código.");
        }
        check(DocumentFormat.cropOptionIndex(99) == 0, "Código inválido abre o diálogo em Automático.");
        check(DocumentFormat.cropOptionLabel(99).equals("Automático"), "Código inválido vira Automático no rótulo.");

        // Escolhas de tamanho da folha do PDF: A4 e Carta continuam nas posições 0 e 1.
        check(Settings.PAGE.length == 8, "Ajustes listam 8 tamanhos de folha do PDF.");
        check(Settings.PAGE[0].equals("A4") && Settings.PAGE[1].equals("Carta"),
                "A4 e Carta continuam nas posições 0 e 1 das configurações.");
        check(Settings.PAGE[Settings.PAGE_A4].equals("A4"), "PAGE_A4 continua apontando para o A4.");
        check(Settings.PAGE[7].equals("Quadrado"), "Último tamanho de folha é o Quadrado.");
        check(DocumentFormat.forPageIndex(0) == DocumentFormat.A4, "Índice 0 de folha é A4.");
        check(DocumentFormat.forPageIndex(1) == DocumentFormat.CARTA, "Índice 1 de folha é Carta.");
        check(DocumentFormat.forPageIndex(2) == DocumentFormat.OFICIO, "Índice 2 de folha é Ofício.");
        check(DocumentFormat.forPageIndex(99) == DocumentFormat.A4, "Índice inválido de folha volta ao A4.");

        // Integração com PageGeometry.aspect: o formato fixa a proporção do recorte.
        float[] fullFrame = {0, 0, 1, 0, 1, 1, 0, 1};
        checkClose(PageGeometry.aspect(fullFrame, 1000, 1400, 0), 1,
                "Automático usa a proporção medida da foto.");
        checkClose(PageGeometry.aspect(fullFrame, 1000, 1400, 1), 210d / 297,
                "A4 retrato fixa a proporção no recorte.");
        checkClose(PageGeometry.aspect(fullFrame, 1000, 1400, 5), 216d / 330,
                "Ofício retrato fixa a proporção no recorte.");
        checkClose(PageGeometry.aspect(fullFrame, 1000, 1400, 8), 210d / 148,
                "A5 paisagem fixa a proporção no recorte.");
        checkClose(PageGeometry.aspect(fullFrame, 1000, 1400, 15), 1,
                "Quadrado fixa a proporção 1:1 no recorte.");
        checkClose(PageGeometry.aspect(fullFrame, 1000, 1400, 99), 1,
                "Código inválido usa a proporção medida da foto.");

        // Integração com ScanPdf: folha global, nome do cache e folha por página.
        ScanPdf.Options a4 = new ScanPdf.Options(DocumentFormat.A4);
        check(a4.a4, "Options A4 usa a folha A4.");
        check(a4.cacheName(7).equals("scan-v4-7-a4-3600-98-CLEAN-fill-size-a4.pdf"),
                "Nome do cache do A4 inclui o ajuste (Preencher folha, o padrão) e o tamanho.");
        ScanPdf.Options a5 = new ScanPdf.Options(DocumentFormat.A5);
        check(!a5.a4, "Options A5 não usa a folha A4.");
        checkClose(a5.sheet.getWidth(), 419.53f, "Options A5: largura da folha.");
        checkClose(a5.sheet.getHeight(), 595.28f, "Options A5: altura da folha.");
        check(a5.cacheName(7).equals("scan-v4-7-a5-3600-98-CLEAN-fill-size-a4.pdf"),
                "Nome do cache inclui o modelo A5, o ajuste e o tamanho (A4, o padrão).");
        check(new ScanPdf.Options(DocumentFormat.OFICIO).cacheName(7).contains("-oficio-"),
                "Nome do cache inclui o modelo Ofício.");
        check(new ScanPdf.Options(DocumentFormat.RG_CNH).cacheName(7).contains("-rg-cnh-"),
                "Nome do cache inclui o modelo RG/CNH.");
        check(new ScanPdf.Options(null).sheetFormat == DocumentFormat.A4,
                "Options com modelo nulo usa A4.");

        check(ScanPdf.pageSheetFormat(a4, 0) == DocumentFormat.A4,
                "Página Automática usa a folha global.");
        check(ScanPdf.pageSheetFormat(a4, 7) == DocumentFormat.A5,
                "Página A5 usa a folha A5, não a global.");
        check(ScanPdf.pageSheetFormat(a4, 15) == DocumentFormat.QUADRADO,
                "Página Quadrado usa a folha quadrada.");
        check(ScanPdf.pageSheetFormat(a4, 99) == DocumentFormat.A4,
                "Página com código inválido usa a folha global.");
        check(ScanPdf.pageSheetFormat(a5, 1) == DocumentFormat.A4,
                "Página A4 usa a folha A4 mesmo com global A5.");

        // Folha A5 orientada conforme a imagem, como o A4 e a Carta.
        float a5Width = DocumentFormat.A5.sheetWidthPt(), a5Height = DocumentFormat.A5.sheetHeightPt();
        checkRect(ScanPdf.sheetSize(1000, 1400, a5Width, a5Height), a5Width, a5Height,
                "Imagem em retrato usa o A5 em pé.");
        checkRect(ScanPdf.sheetSize(1400, 1000, a5Width, a5Height), a5Height, a5Width,
                "Imagem em paisagem usa o A5 deitado.");
        float[] placed = ScanPdf.placeImage(1000, 1400, a5Width, a5Height, false);
        checkClose(placed[2] / placed[3], 1000f / 1400f, "A5: proporção da imagem preservada na folha.");
        check(placed[0] >= 0 && placed[1] >= 0 && placed[0] + placed[2] <= a5Width + 0.01f
                && placed[1] + placed[3] <= a5Height + 0.01f, "A5: imagem dentro da folha.");

        System.out.println("Todos os testes de DocumentFormat passaram.");
    }

    private static void checkRect(DocumentFormat format, float width, float height, String description) {
        checkClose(format.sheetWidthPt(), width, description + " (largura)");
        checkClose(format.sheetHeightPt(), height, description + " (altura)");
    }

    private static void checkRect(float[] actual, float width, float height, String description) {
        check(actual.length == 2, description + " (tamanho do retorno)");
        checkClose(actual[0], width, description + " (largura)");
        checkClose(actual[1], height, description + " (altura)");
    }

    private static void checkClose(double actual, double expected, String description) {
        if (Math.abs(actual - expected) > 0.001) {
            throw new AssertionError(description + " Esperado " + expected + ", obtido " + actual + ".");
        }
    }

    private static void checkClose(float actual, float expected, String description) {
        if (Math.abs(actual - expected) > 0.05f) {
            throw new AssertionError(description + " Esperado " + expected + ", obtido " + actual + ".");
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
