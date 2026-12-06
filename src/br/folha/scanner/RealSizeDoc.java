package br.folha.scanner;

import java.util.Locale;

/**
 * Tipos de documento do modo "Tamanho real" (1.57): cada tipo tem as
 * dimensões reais em milímetros, com as quais o PDF coloca a imagem na
 * folha no tamanho do documento, centralizada, sem ampliar nem cortar.
 *
 * As medidas são tamanhos padrão OFICIAIS, pesquisados na internet — não
 * valores internos do CamScanner (esses não foram recuperados do APK):
 * CIN Nacional cartão e papel, Decreto 10.977/2022 (Anexo II: cartão em
 * policarbonato 85,6 × 53,98 mm; Anexo I: papel 170 × 60 mm aberto,
 * 85 × 60 mm fechado); CNH cartão 86,6 × 53,98 mm (especificação
 * brasileira — 86,6, não 85,6); cartão de crédito/débito e passaporte,
 * ISO/IEC 7810 (ID-1 85,60 × 53,98 mm; ID-3 125 × 88 mm).
 *
 * Classe pura, sem dependência do Android: dá para testar em JVM.
 */
enum RealSizeDoc {
    CIN_CARTAO("CIN Nacional — cartão", 85.6, 53.98, "cin-cartao"),
    CIN_PAPEL_FECHADO("CIN Nacional — papel fechado", 85, 60, "cin-papel-fechado"),
    CIN_PAPEL_ABERTO("CIN Nacional — papel aberto", 170, 60, "cin-papel-aberto"),
    CNH_CARTAO("CNH — cartão", 86.6, 53.98, "cnh-cartao"),
    CNH_PAPEL_DOBRADA("CNH — papel dobrada", 85, 60, "cnh-papel-dobrada"),
    CNH_PAPEL_ABERTA("CNH — papel aberta", 85, 120, "cnh-papel-aberta"),
    CARTAO("Cartão (crédito/débito)", 85.6, 53.98, "cartao"),
    PASSAPORTE("Passaporte", 125, 88, "passaporte"),
    MANUAL("Medidas próprias…", 0, 0, "manual");

    /** 1 mm em pontos do PDF (72 pt por polegada, 25,4 mm por polegada). */
    static final double MM_TO_PT = 72d / 25.4;
    /** Espaço entre frente e verso na mesma folha, em milímetros (1.57). */
    static final double PAIR_GAP_MM = 10;
    /** Tamanho mínimo/máximo aceito nas medidas próprias, em milímetros. */
    static final double MIN_MANUAL_MM = 10, MAX_MANUAL_MM = 500;

    final String name;
    private final double widthMm;
    private final double heightMm;
    private final String cacheTag;

    RealSizeDoc(String name, double widthMm, double heightMm, String cacheTag) {
        this.name = name;
        this.widthMm = widthMm;
        this.heightMm = heightMm;
        this.cacheTag = cacheTag;
    }

    /** Largura do documento, em milímetros (0 no Manual: vale a medida digitada). */
    double widthMm() { return widthMm; }

    /** Altura do documento, em milímetros (0 no Manual: vale a medida digitada). */
    double heightMm() { return heightMm; }

    /** Milímetros em pontos do PDF. */
    static double mmToPt(double mm) { return mm * MM_TO_PT; }

    /** Tipo do índice guardado; fora do intervalo, CIN Nacional — cartão (o padrão). */
    static RealSizeDoc forIndex(int index) {
        RealSizeDoc[] docs = values();
        return index >= 0 && index < docs.length ? docs[index] : CIN_CARTAO;
    }

    /**
     * Dimensões em milímetros do tipo: as do tipo, ou as medidas próprias
     * quando o tipo é Manual. Medidas próprias inválidas (fora de
     * 10–500 mm) voltam para a CIN Nacional — cartão, para o PDF nunca
     * ficar sem tamanho.
     */
    static double[] sizeMm(RealSizeDoc doc, double manualWidthMm, double manualHeightMm) {
        if (doc == MANUAL && validManual(manualWidthMm) && validManual(manualHeightMm)) {
            return new double[] { manualWidthMm, manualHeightMm };
        }
        if (doc == null || doc == MANUAL) return new double[] { CIN_CARTAO.widthMm, CIN_CARTAO.heightMm };
        return new double[] { doc.widthMm, doc.heightMm };
    }

    /** Verdadeiro quando a medida própria está na faixa aceita. */
    static boolean validManual(double mm) {
        return mm >= MIN_MANUAL_MM && mm <= MAX_MANUAL_MM;
    }

    /**
     * Lê uma medida digitada ("85,6" ou "85.6"); inválida ou fora da faixa
     * volta o valor de reserva, sem lançar exceção.
     */
    static double parseMm(String text, double fallback) {
        if (text == null) return fallback;
        try {
            double value = Double.parseDouble(text.trim().replace(',', '.'));
            return validManual(value) ? value : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Rótulo com as medidas, ex.: "CIN Nacional — cartão · 85,6 × 53,98 mm". */
    String label() {
        if (this == MANUAL) return name;
        return name + " · " + mmLabel(widthMm) + " × " + mmLabel(heightMm) + " mm";
    }

    /** Rótulo com as medidas efetivas (no Manual, as digitadas). */
    String labelWithSize(double manualWidthMm, double manualHeightMm) {
        double[] size = sizeMm(this, manualWidthMm, manualHeightMm);
        return name + " · " + mmLabel(size[0]) + " × " + mmLabel(size[1]) + " mm";
    }

    /** Medidas para a linha do seletor de formato, ex.: "85,6 × 53,98 mm". */
    String dimsLabel() {
        if (this == MANUAL) return "largura × altura em mm";
        return mmLabel(widthMm) + " × " + mmLabel(heightMm) + " mm";
    }

    /** Rótulos de todos os tipos, na ordem do seletor. */
    static String[] labels() {
        RealSizeDoc[] docs = values();
        String[] labels = new String[docs.length];
        for (int i = 0; i < docs.length; i++) labels[i] = docs[i].label();
        return labels;
    }

    /** Identificador curto para o nome do PDF em cache (ex.: "cin-cartao"). */
    String cacheTag() { return cacheTag; }

    /** Tag do cache com as medidas próprias, ex.: "manual-100x50". */
    static String manualCacheTag(double widthMm, double heightMm) {
        return "manual-" + cacheNumber(widthMm) + "x" + cacheNumber(heightMm);
    }

    /** Uma casa decimal, com vírgula, sem zeros à toa: 85,6 · 53,98 · 125. */
    static String mmLabel(double mm) {
        long hundredths = Math.round(mm * 100);
        if (hundredths % 100 == 0) return String.valueOf(hundredths / 100);
        if (hundredths % 10 == 0) {
            return String.format(Locale.US, "%d,%d", hundredths / 100, (hundredths % 100) / 10);
        }
        return String.format(Locale.US, "%d,%02d", hundredths / 100, hundredths % 100);
    }

    /** Número para o nome do arquivo: com ponto (85.6, 53.98, 100). */
    private static String cacheNumber(double mm) {
        long hundredths = Math.round(mm * 100);
        if (hundredths % 100 == 0) return String.valueOf(hundredths / 100);
        if (hundredths % 10 == 0) {
            return String.format(Locale.US, "%d.%d", hundredths / 100, (hundredths % 100) / 10);
        }
        return String.format(Locale.US, "%d.%02d", hundredths / 100, hundredths % 100);
    }
}
