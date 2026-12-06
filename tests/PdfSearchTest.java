package br.folha.scanner;

/**
 * Testa a lógica pura da busca por palavras (PdfSearch): normalização,
 * contagem de ocorrências e o retângulo aproximado das linhas de OCR.
 *
 * O que NÃO é testável em JVM está no TESTES-RESOLUCAO.md: a extração de
 * texto embutido com retângulos (PdfSearch.searchEmbedded) usa o
 * PDFTextStripper, que em JVM esbarra no stub de android.graphics.Path do
 * android.jar; no aparelho o Path real funciona. A orquestração da busca
 * (MainActivity.searchPdf: render + OCR por página) também não roda em JVM.
 */
public final class PdfSearchTest {
    public static void main(String[] args) {
        // normalize(): minúsculas, sem acentos, sem mudar o tamanho.
        check(PdfSearch.normalize("Lago").equals("lago"), "normalize() põe em minúsculas.");
        check(PdfSearch.normalize("LÁGO").equals("lago"), "normalize() tira o acento de Á.");
        check(PdfSearch.normalize("àáâãäå").equals("aaaaaa"), "normalize() mapeia os acentos de A.");
        check(PdfSearch.normalize("çÇñÑ").equals("ccnn"), "normalize() mapeia Ç e Ñ.");
        check(PdfSearch.normalize("àéîõü").length() == 5,
                "normalize() preserva o tamanho (1 char vira 1 char).");
        check(PdfSearch.normalize(null).isEmpty(), "normalize(null) é vazio.");

        // occurrences(): ignora maiúsculas e acentos; conta todas, sem sobrepor.
        check(PdfSearch.occurrences("Lago do lago LÁGO", "lago").length == 3,
                "occurrences() acha 3 ocorrências ignorando maiúsculas e acentos.");
        check(PdfSearch.occurrences("lago lago", "lago")[0] == 0
                && PdfSearch.occurrences("lago lago", "lago")[1] == 5,
                "occurrences() devolve as posições iniciais certas.");
        check(PdfSearch.occurrences("aaaa", "aa").length == 2,
                "occurrences() não sobrepõe: 'aa' em 'aaaa' casa 2 vezes.");
        check(PdfSearch.occurrences("nada aqui", "lago").length == 0,
                "occurrences() sem ocorrência devolve vazio.");
        check(PdfSearch.occurrences("lago", "").length == 0,
                "occurrences() com busca vazia não casa com nada.");
        check(PdfSearch.occurrences("lago", "   ").length == 0,
                "occurrences() com só espaços não casa com nada.");
        check(PdfSearch.occurrences("o cão e o gato", "cão").length == 1,
                "occurrences() casa palavra acentuada no texto.");
        check(PdfSearch.occurrences("o cao e o gato", "cão").length == 1,
                "occurrences() casa 'cão' com 'cao' sem acento no texto.");
        check(PdfSearch.occurrences("LagoScanner", "lagoscanner").length == 1,
                "occurrences() casa dentro de palavra maior.");

        // ocrHit(): trecho da linha proporcional à ocorrência, normalizado.
        PdfSearch.Hit first = PdfSearch.ocrHit(2, "o lago azul", new int[]{0, 100, 1000, 200}, 1000, 1000, 2, 4);
        check(first != null && first.page == 2, "ocrHit() guarda a página.");
        // "lago" ocupa os caracteres 2..5 de uma linha de 11: 2/11 e 6/11 da largura.
        check(Math.abs(first.left - 2f / 11) < 0.01f && Math.abs(first.right - 6f / 11) < 0.01f,
                "ocrHit() aproxima o trecho proporcional à ocorrência na linha.");
        check(Math.abs(first.top - 0.1f) < 0.001f && Math.abs(first.bottom - 0.2f) < 0.001f,
                "ocrHit() usa o topo e a base da linha.");
        check(PdfSearch.ocrHit(0, "lago", new int[]{0, 0, 100, 50}, 100, 100, 0, 4) != null,
                "ocrHit() aceita ocorrência na linha inteira.");
        check(PdfSearch.ocrHit(0, "", new int[]{0, 0, 100, 50}, 100, 100, 0, 0) == null,
                "ocrHit() com linha vazia devolve nulo.");
        check(PdfSearch.ocrHit(0, "lago", null, 100, 100, 0, 4) == null,
                "ocrHit() sem retângulo devolve nulo.");

        // Hit: retângulos fora de 0..1 são limitados.
        PdfSearch.Hit clamped = new PdfSearch.Hit(0, -0.5f, 2f, 1.5f, -1f);
        check(clamped.left == 0 && clamped.top == 1 && clamped.right == 1 && clamped.bottom == 0,
                "Hit limita os retângulos a 0..1.");

        // E9 (1.55): 'İ' (I maiúsculo com ponto, turco) vira 'i' e preserva
        // o tamanho — em Locale.ROOT, 'İ'.toLowerCase() vira "i" + ponto
        // combinante (2 chars) e quebrava o alinhamento de índices.
        check(PdfSearch.normalize("İ").equals("i"), "normalize() mapeia 'İ' para 'i'.");
        check(PdfSearch.normalize("İSTANBUL").equals("istanbul"),
                "normalize() mapeia 'İ' dentro da palavra, sem mudar o tamanho.");
        check(PdfSearch.normalize("İSTANBUL").length() == 8,
                "normalize() com 'İ' preserva o tamanho.");
        check(PdfSearch.occurrences("İSTANBUL", "istanbul").length == 1,
                "occurrences() casa 'İSTANBUL' com 'istanbul'.");

        // E9 (1.55): frase com quebra de linha casa com a busca com espaço,
        // e o comprimento é o do trecho original (inclui a quebra).
        java.util.List<PdfSearch.Occurrence> hit = PdfSearch.findOccurrences("nota\nfiscal", "nota fiscal");
        check(hit.size() == 1 && hit.get(0).start == 0 && hit.get(0).length == 11,
                "findOccurrences() casa \"nota\\nfiscal\" com \"nota fiscal\" (início 0, comprimento 11).");
        java.util.List<PdfSearch.Occurrence> hit2 = PdfSearch.findOccurrences("nota\n\nfiscal", "nota fiscal");
        check(hit2.size() == 1 && hit2.get(0).start == 0 && hit2.get(0).length == 12,
                "findOccurrences() colapsa duas quebras e o comprimento é 12.");
        check(PdfSearch.findOccurrences("nota\tfiscal", "nota fiscal").size() == 1,
                "findOccurrences() colapsa tabulação como espaço.");
        check(PdfSearch.findOccurrences("nada aqui", "nota fiscal").isEmpty(),
                "findOccurrences() sem ocorrência devolve vazio.");
        check(PdfSearch.findOccurrences("nota fiscal", "nota fiscal").get(0).length == 11,
                "findOccurrences() sem quebra mantém o comprimento 11.");

        System.out.println("Todos os testes do PdfSearch passaram.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
