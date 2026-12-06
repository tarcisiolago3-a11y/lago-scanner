package br.folha.scanner;

import java.util.Arrays;

public final class PageOrderTest {
    public static void main(String[] args) {
        check(Arrays.equals(PageOrder.parse("1", 5), new int[]{0}), "Página única.");
        check(Arrays.equals(PageOrder.parse("1, 3, 5", 5), new int[]{0, 2, 4}), "Páginas avulsas com espaços.");
        check(Arrays.equals(PageOrder.parse("2-4", 5), new int[]{1, 2, 3}), "Intervalo crescente.");
        check(Arrays.equals(PageOrder.parse("4-2", 5), new int[]{3, 2, 1}), "Intervalo decrescente.");
        check(Arrays.equals(PageOrder.parse("1, 5-3, 2", 5), new int[]{0, 4, 3, 2, 1}), "Combinação mista.");

        expectInvalid("", 5, "Texto vazio deve falhar.");
        expectInvalid("0", 5, "Página zero deve falhar.");
        expectInvalid("6", 5, "Página acima do limite deve falhar.");
        expectInvalid("1-2-3", 5, "Intervalo malformado deve falhar.");
        expectInvalid("abc", 5, "Texto não numérico deve falhar.");

        // E10 (1.55): páginas repetidas — devolvidas uma só vez, na ordem
        // da primeira repetição (o diálogo de confirmação vive na MainActivity).
        check(PageOrder.duplicates(new int[]{0, 0, 1}).equals(java.util.Arrays.asList(1)),
                "\"1, 1, 2\" repete só a página 1.");
        check(PageOrder.duplicates(new int[]{0, 1, 2}).isEmpty(),
                "Sem repetição não há duplicadas.");
        check(PageOrder.duplicates(new int[]{0, 1, 2, 1, 0}).equals(java.util.Arrays.asList(2, 1)),
                "\"1-3, 2, 1\" repete 2 e depois 1.");
        check(PageOrder.duplicates(new int[]{0, 0, 0}).equals(java.util.Arrays.asList(1)),
                "Três vezes a mesma página é uma só duplicada.");

        System.out.println("Todos os testes de ordem de páginas passaram.");
    }

    private static void expectInvalid(String text, int count, String description) {
        try {
            PageOrder.parse(text, count);
            throw new AssertionError(description);
        } catch (IllegalArgumentException expected) {
            // Comportamento esperado (inclui NumberFormatException).
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
