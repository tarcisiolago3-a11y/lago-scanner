package br.folha.scanner;

import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Busca por palavras num PDF aberto, cobrindo o texto embutido e o texto
 * capturado por OCR.
 *
 * <p>O texto embutido é extraído com o PDFBox e cada ocorrência ganha o
 * retângulo exato dos glifos: {@link TextPosition#getX()} e
 * {@link TextPosition#getY()} já vêm com origem no canto superior esquerdo
 * da página (em pontos da crop box), o mesmo sistema do bitmap renderizado
 * pelo {@link PdfPreview}. Para o texto de OCR, que só tem o retângulo da
 * linha inteira ({@link LocalOcr.Line}), o destaque é aproximado: o trecho
 * da linha proporcional à ocorrência.
 *
 * <p>A comparação ignora maiúsculas e acentos. A normalização preserva o
 * tamanho da string (um caractere vira um caractere); a busca colapsa
 * sequências de espaços e quebras de linha para um só espaço, com um mapa
 * de índices alinhados, então as ocorrências valem no texto original.
 *
 * <p>Só usa PDFBox e Java puro: a lógica de contagem é testável em JVM
 * (ver PdfSearchTest). A parte que depende de Android (renderizar a página
 * e rodar o OCR) fica em MainActivity.
 */
final class PdfSearch {
    private PdfSearch() {}

    /** Uma ocorrência: página (0-based) e retângulo normalizado (0..1, origem no canto superior esquerdo). */
    static final class Hit {
        final int page;
        final float left, top, right, bottom;

        Hit(int page, float left, float top, float right, float bottom) {
            this.page = page;
            this.left = clamp(left);
            this.top = clamp(top);
            this.right = clamp(right);
            this.bottom = clamp(bottom);
        }

        private static float clamp(float value) { return Math.max(0, Math.min(1, value)); }
    }

    /** Texto embutido de uma página e as ocorrências da busca nele. */
    static final class PageResult {
        final String text;
        final List<Hit> hits;

        PageResult(String text, List<Hit> hits) { this.text = text; this.hits = hits; }
    }

    /**
     * Minúsculas sem acentos, sem mudar o tamanho da string. Só cobre os
     * acentos do português (e vizinhos latinos); qualquer outro caractere
     * passa intacto. O 'İ' (I maiúsculo com ponto, turco) é mapeado antes
     * de minúsculas (1.55, E9): em Locale.ROOT ele vira "i" + ponto
     * combinante — dois caracteres — e quebrava o alinhamento de índices
     * (a normalização precisa preservar o tamanho).
     */
    static String normalize(String text) {
        if (text == null) return "";
        char[] chars = text.replace('İ', 'i').toLowerCase(java.util.Locale.ROOT).toCharArray();
        for (int i = 0; i < chars.length; i++) chars[i] = unaccented(chars[i]);
        return new String(chars);
    }

    private static char unaccented(char c) {
        switch (c) {
            case 'à': case 'á': case 'â': case 'ã': case 'ä': case 'å': return 'a';
            case 'è': case 'é': case 'ê': case 'ë': return 'e';
            case 'ì': case 'í': case 'î': case 'ï': return 'i';
            case 'ò': case 'ó': case 'ô': case 'õ': case 'ö': return 'o';
            case 'ù': case 'ú': case 'û': case 'ü': return 'u';
            case 'ç': return 'c';
            case 'ñ': return 'n';
            case 'ý': case 'ÿ': return 'y';
            default: return c;
        }
    }

    /** Uma ocorrência em coordenadas do texto original: início e tamanho. */
    static final class Occurrence {
        final int start, length;
        Occurrence(int start, int length) { this.start = start; this.length = length; }
    }

    /**
     * Ocorrências não sobrepostas de {@code query} em {@code text},
     * comparando sem maiúsculas nem acentos. Busca vazia não casa com nada.
     * O texto é normalizado com os índices alinhados (1.55, E9): sequências
     * de espaços e quebras de linha colapsam para um só espaço, então
     * "nota fiscal" casa com "nota\nfiscal" — e cada posição devolvida vale
     * no texto ORIGINAL (o comprimento é o trecho original correspondente,
     * incluindo as quebras colapsadas), para os retângulos continuarem exatos.
     */
    static List<Occurrence> findOccurrences(String text, String query) {
        String wanted = collapse(normalize(query).trim());
        List<Occurrence> found = new ArrayList<>();
        if (wanted.isEmpty()) return found;
        Collapsed haystack = collapseWithMap(normalize(text));
        int from = 0;
        while (true) {
            int at = haystack.text.indexOf(wanted, from);
            if (at < 0) break;
            int start = haystack.map[at];
            int end = haystack.map[at + wanted.length() - 1] + 1;
            found.add(new Occurrence(start, end - start));
            from = at + wanted.length();
        }
        return found;
    }

    /**
     * Posições iniciais das ocorrências não sobrepostas de {@code query} em
     * {@code text}, comparando sem maiúsculas nem acentos. Busca vazia não
     * casa com nada. As posições valem para o texto original (ver
     * {@link #findOccurrences}).
     */
    static int[] occurrences(String text, String query) {
        List<Occurrence> found = findOccurrences(text, query);
        int[] result = new int[found.size()];
        for (int i = 0; i < result.length; i++) result[i] = found.get(i).start;
        return result;
    }

    /** Texto colapsado + o índice original de cada caractere dele. */
    private static final class Collapsed {
        final String text;
        final int[] map;
        Collapsed(String text, int[] map) { this.text = text; this.map = map; }
    }

    /** Colapsa cada sequência de espaços/quebras para um só espaço. */
    private static String collapse(String text) {
        return collapseWithMap(text).text;
    }

    private static Collapsed collapseWithMap(String text) {
        StringBuilder out = new StringBuilder(text.length());
        List<Integer> map = new ArrayList<>();
        boolean lastWasSpace = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isSpace(c)) {
                if (lastWasSpace) continue;
                out.append(' ');
                map.add(i);
                lastWasSpace = true;
            } else {
                out.append(c);
                map.add(i);
                lastWasSpace = false;
            }
        }
        int[] indexes = new int[map.size()];
        for (int i = 0; i < indexes.length; i++) indexes[i] = map.get(i);
        return new Collapsed(out.toString(), indexes);
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u00a0';
    }

    /**
     * Extrai o texto embutido da página {@code pageIndex} (0-based) e as
     * ocorrências de {@code query}, com o retângulo exato de cada uma.
     * Quando a página não tem camada de texto, {@code text} vem vazio e
     * {@code hits} também — é o sinal para o chamador tentar o OCR.
     */
    static PageResult searchEmbedded(PDDocument document, int pageIndex, String query) throws IOException {
        PDPage page = document.getPage(pageIndex);
        PDRectangle box = page.getCropBox();
        int rotation = page.getRotation();
        boolean swapped = rotation == 90 || rotation == 270;
        float displayWidth = swapped ? box.getHeight() : box.getWidth();
        float displayHeight = swapped ? box.getWidth() : box.getHeight();
        Positioned stripper = new Positioned();
        stripper.setStartPage(pageIndex + 1);
        stripper.setEndPage(pageIndex + 1);
        stripper.getText(document);
        String text = stripper.text.toString();
        List<Hit> hits = new ArrayList<>();
        for (Occurrence occurrence : findOccurrences(text, query)) {
            Hit hit = hitFromPositions(stripper.positions, occurrence.start,
                    occurrence.length, pageIndex, displayWidth, displayHeight);
            if (hit != null) hits.add(hit);
        }
        return new PageResult(text, hits);
    }

    /**
     * Ocorrência numa linha de OCR: o retângulo é o trecho da linha
     * proporcional à ocorrência (aproximado — o OCR só devolve o retângulo
     * da linha inteira). {@code lineBounds} são os pixels [esquerda, topo,
     * direita, base] no bitmap de {@code bitmapWidth} x {@code bitmapHeight}.
     */
    static Hit ocrHit(int page, String line, int[] lineBounds,
                      int bitmapWidth, int bitmapHeight, int start, int length) {
        if (lineBounds == null || lineBounds.length < 4 || bitmapWidth <= 0 || bitmapHeight <= 0
                || line == null || line.isEmpty() || length <= 0) return null;
        float lineLeft = lineBounds[0] / (float) bitmapWidth;
        float lineRight = lineBounds[2] / (float) bitmapWidth;
        float fractionStart = Math.max(0, Math.min(1, start / (float) line.length()));
        float fractionEnd = Math.max(0, Math.min(1, (start + length) / (float) line.length()));
        return new Hit(page,
                lineLeft + fractionStart * (lineRight - lineLeft),
                lineBounds[1] / (float) bitmapHeight,
                lineLeft + fractionEnd * (lineRight - lineLeft),
                lineBounds[3] / (float) bitmapHeight);
    }

    private static Hit hitFromPositions(List<TextPosition> positions, int start, int length,
                                        int page, float displayWidth, float displayHeight) {
        float left = Float.MAX_VALUE, top = Float.MAX_VALUE;
        float right = -Float.MAX_VALUE, bottom = -Float.MAX_VALUE;
        boolean any = false;
        for (int i = start; i < start + length && i < positions.size(); i++) {
            TextPosition position = positions.get(i);
            if (position == null) continue;
            // getY() é a linha de base medida a partir do topo; o glifo ocupa
            // a altura da fonte acima dela.
            float x = position.getX();
            float y = position.getY();
            float w = position.getWidth();
            float h = position.getHeight();
            left = Math.min(left, x / displayWidth);
            top = Math.min(top, (y - h) / displayHeight);
            right = Math.max(right, (x + w) / displayWidth);
            bottom = Math.max(bottom, y / displayHeight);
            any = true;
        }
        if (!any) return null;
        return new Hit(page, left, top, right, bottom);
    }

    /**
     * Stripper que guarda o texto da página junto com a posição de cada
     * caractere. Não escreve nada no Writer do base: só acumula.
     * Uma posição pode cobrir mais de um caractere (ligadura): por isso o
     * alinhamento consome o tamanho do unicode de cada posição, em vez de
     * supor uma posição por caractere.
     */
    private static final class Positioned extends PDFTextStripper {
        private final StringBuilder text = new StringBuilder();
        private final List<TextPosition> positions = new ArrayList<>();

        Positioned() throws IOException { super(); }

        @Override protected void writeString(String chunk, List<TextPosition> chunkPositions) {
            for (TextPosition position : chunkPositions) {
                String unicode = position.getUnicode();
                if (unicode == null) unicode = "";
                for (int i = 0; i < unicode.length(); i++) positions.add(position);
            }
            text.append(chunk);
            // Se o texto tiver mais caracteres que as posições (não deveria),
            // completa com nulos para os índices não desalinharem.
            while (positions.size() < text.length()) positions.add(null);
        }

        @Override protected void writeWordSeparator() {
            text.append(' ');
            positions.add(null);
        }

        @Override protected void writeLineSeparator() {
            text.append('\n');
            positions.add(null);
        }

        @Override protected void writeParagraphSeparator() {
            text.append('\n');
            positions.add(null);
        }
    }
}
