package br.folha.scanner;

import java.util.Locale;

/**
 * Modelos de documentos do Lago Scanner.
 *
 * Cada modelo tem um nome, as dimensões da folha em milímetros (em retrato,
 * lado menor primeiro) e o tamanho da folha em pontos para o PDF
 * (1 mm = 72/25,4 pt). O mesmo modelo serve para duas coisas:
 *
 * <ul>
 *   <li>o formato de recorte de uma página, guardado como inteiro em
 *       {@code BatchStore.Edit.format} (0 = Automático) e usado por
 *       {@link PageGeometry#aspect} para fixar a proporção do recorte;</li>
 *   <li>o tamanho da folha do PDF gerado, escolhido em Ajustes
 *       ({@code Settings.PAGE}) e usado por {@link ScanPdf.Options}.</li>
 * </ul>
 *
 * Códigos de formato de recorte (os valores 0–4 já existiam e mantêm o
 * significado; os novos começam em 5, em pares retrato/paisagem):
 * 0 Automático, 1 A4 retrato, 2 A4 paisagem, 3 Carta retrato, 4 Carta
 * paisagem, 5 Ofício retrato, 6 Ofício paisagem, 7 A5 retrato, 8 A5
 * paisagem, 9 A6 retrato, 10 A6 paisagem, 11 RG/CNH retrato, 12 RG/CNH
 * paisagem, 13 Foto 3×4 retrato, 14 Foto 3×4 paisagem, 15 Quadrado.
 * O Quadrado é 1:1 e não tem retrato/paisagem: um só código.
 *
 * Classe pura, sem dependência do Android: dá para testar em JVM.
 */
enum DocumentFormat {
    A4("A4", 210, 297, "a4"),
    CARTA("Carta", 216, 279, "letter"),
    OFICIO("Ofício", 216, 330, "oficio"),
    A5("A5", 148, 210, "a5"),
    A6("A6", 105, 148, "a6"),
    /** Cartão de identidade ou habilitação: 86×54 mm na horizontal. */
    RG_CNH("RG/CNH", 54, 86, "rg-cnh"),
    FOTO_3X4("Foto 3×4", 30, 40, "foto-3x4"),
    /** 1:1, sem retrato/paisagem. A folha do PDF usa a largura do A4 (210 mm). */
    QUADRADO("Quadrado", 210, 210, "quadrado");

    static final int AUTO = 0;
    static final int A4_PORTRAIT = 1;
    static final int A4_LANDSCAPE = 2;
    static final int CARTA_PORTRAIT = 3;
    static final int CARTA_LANDSCAPE = 4;
    static final int OFICIO_PORTRAIT = 5;
    static final int OFICIO_LANDSCAPE = 6;
    static final int A5_PORTRAIT = 7;
    static final int A5_LANDSCAPE = 8;
    static final int A6_PORTRAIT = 9;
    static final int A6_LANDSCAPE = 10;
    static final int RG_CNH_PORTRAIT = 11;
    static final int RG_CNH_LANDSCAPE = 12;
    static final int FOTO_3X4_PORTRAIT = 13;
    static final int FOTO_3X4_LANDSCAPE = 14;
    static final int SQUARE = 15;

    /** Modelo de cada código de recorte 1–15, na ordem dos códigos. */
    private static final DocumentFormat[] CROP_MODELS = {
        A4, A4, CARTA, CARTA, OFICIO, OFICIO, A5, A5, A6, A6,
        RG_CNH, RG_CNH, FOTO_3X4, FOTO_3X4, QUADRADO
    };

    private static final double MM_TO_PT = 72d / 25.4;

    final String name;
    private final int widthMm;
    private final int heightMm;
    private final String cacheTag;

    DocumentFormat(String name, int widthMm, int heightMm, String cacheTag) {
        this.name = name;
        this.widthMm = widthMm;
        this.heightMm = heightMm;
        this.cacheTag = cacheTag;
    }

    /** Largura da folha em retrato, em milímetros. */
    int widthMm() { return widthMm; }

    /** Altura da folha em retrato, em milímetros. */
    int heightMm() { return heightMm; }

    /** Proporção largura/altura da folha em retrato (sempre &le; 1). */
    double aspectPortrait() { return widthMm / (double) heightMm; }

    /** Proporção largura/altura: retrato ou paisagem conforme o parâmetro. */
    double aspect(boolean landscape) {
        return landscape ? 1 / aspectPortrait() : aspectPortrait();
    }

    /** Largura da folha em retrato, em pontos. */
    float sheetWidthPt() { return (float) (widthMm * MM_TO_PT); }

    /** Altura da folha em retrato, em pontos. */
    float sheetHeightPt() { return (float) (heightMm * MM_TO_PT); }

    /** Identificador curto usado no nome do PDF em cache (ex.: "a4", "oficio"). */
    String cacheTag() { return cacheTag; }

    /** Modelo do código de recorte; null para Automático (0) ou código inválido. */
    static DocumentFormat forCropFormat(int code) {
        return code >= 1 && code <= CROP_MODELS.length ? CROP_MODELS[code - 1] : null;
    }

    /** Modelo da escolha de tamanho da folha do PDF; fora do intervalo, A4. */
    static DocumentFormat forPageIndex(int index) {
        DocumentFormat[] formats = values();
        return index >= 0 && index < formats.length ? formats[index] : A4;
    }

    /** Nomes dos modelos, na ordem das escolhas de tamanho da folha do PDF. */
    static String[] pageNames() {
        DocumentFormat[] formats = values();
        String[] names = new String[formats.length];
        for (int i = 0; i < formats.length; i++) names[i] = formats[i].name;
        return names;
    }

    /** Código de recorte do modelo na orientação pedida (Quadrado ignora a orientação). */
    static int cropFormat(DocumentFormat format, boolean landscape) {
        if (format == null) return AUTO;
        if (format == QUADRADO) return SQUARE;
        return format.ordinal() * 2 + (landscape ? 2 : 1);
    }

    /**
     * Código de recorte da escolha de formato da página (o índice de
     * {@link Settings#pageIndex()}, mesma chave do seletor de Ajustes),
     * na orientação da foto; -1 (sem escolha da câmera) vira Automático
     * (0). Índice fora do intervalo vira A4 ({@link #forPageIndex}).
     * Usado na entrada do lote e na foto única para que o formato
     * escolhido na câmera já valha no recorte da captura.
     */
    static int cropFormatForPageIndex(int pageIndex, boolean landscape) {
        if (pageIndex < 0) return AUTO;
        return cropFormat(forPageIndex(pageIndex), landscape);
    }

    /**
     * Proporção largura/altura fixada pelo código de recorte; NaN para
     * Automático (0) ou código inválido, quando a proporção medida vale.
     */
    static double aspectForCropFormat(int code) {
        DocumentFormat format = forCropFormat(code);
        if (format == null) return Double.NaN;
        if (format == QUADRADO) return 1;
        return format.aspect(code % 2 == 0);
    }

    /** Verdadeiro quando o código tem par retrato/paisagem (1–14). */
    static boolean hasOrientation(int code) { return code >= 1 && code <= FOTO_3X4_LANDSCAPE; }

    /**
     * Código com a orientação trocada (retrato vira paisagem e vice-versa).
     * Automático, Quadrado e códigos inválidos voltam iguais.
     */
    static int flippedCropFormat(int code) {
        if (!hasOrientation(code)) return code;
        return code % 2 == 0 ? code - 1 : code + 1;
    }

    /** Proporção formatada para o diálogo, ex.: "1:1,41", "1,59:1" ou "1:1". */
    static String ratioLabel(double aspect) {
        if (!(aspect > 0) || Double.isNaN(aspect) || Double.isInfinite(aspect)) return "";
        if (Math.abs(aspect - 1) < 0.005) return "1:1";
        if (aspect < 1) return "1:" + decimal(1 / aspect);
        return decimal(aspect) + ":1";
    }

    /** Duas casas decimais com vírgula, ex.: 1,41. */
    private static String decimal(double value) {
        long hundredths = Math.round(value * 100);
        return String.format(Locale.US, "%d,%02d", hundredths / 100, hundredths % 100);
    }

    /** Rótulo de uma opção do diálogo "Formato do papel", ex.: "A5 · Retrato — 1:1,41". */
    String cropLabel(boolean landscape) {
        if (this == QUADRADO) return name + " — " + ratioLabel(1);
        return name + (landscape ? " · Paisagem — " : " · Retrato — ") + ratioLabel(aspect(landscape));
    }

    /** Rótulo do código de recorte no diálogo; código inválido vira "Automático". */
    static String cropOptionLabel(int code) {
        if (code == AUTO) return "Automático";
        DocumentFormat format = forCropFormat(code);
        return format == null ? "Automático" : format.cropLabel(code % 2 == 0);
    }

    /** Códigos das opções do diálogo "Formato do papel", na ordem exibida. */
    static int[] cropOptionCodes() {
        int[] codes = new int[CROP_MODELS.length + 1];
        for (int i = 0; i < codes.length; i++) codes[i] = i;
        return codes;
    }

    /** Rótulos das opções do diálogo "Formato do papel", na ordem exibida. */
    static String[] cropOptionLabels() {
        int[] codes = cropOptionCodes();
        String[] labels = new String[codes.length];
        for (int i = 0; i < codes.length; i++) labels[i] = cropOptionLabel(codes[i]);
        return labels;
    }

    /** Posição do código de recorte entre as opções do diálogo; inválido vira Automático (0). */
    static int cropOptionIndex(int code) {
        return code >= 0 && code < CROP_MODELS.length + 1 ? code : AUTO;
    }
}
